package com.box.bridge.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.box.bridge.BuildConfig
import com.box.bridge.service.BridgeState
import com.box.bridge.shell.ShellEngine
import com.box.bridge.shell.ShellStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.InflaterInputStream

@Serializable
data class UpdateManifest(
    val versionName: String,
    val versionCode: Int,
    val tag: String = "",
    val apkUrl: String,
    val apkSha256: String = "",
    val apkSize: Long = 0L,
    val deltaUrl: String = "",
    val deltaSha256: String = "",
    val deltaSize: Long = 0L,
    val baseSha256: String = "",
    val releaseNotes: String = "",
)

data class UpdateUiState(
    val checking: Boolean = false,
    val installing: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val available: UpdateManifest? = null,
    val canUseDelta: Boolean = false,
    val upToDate: Boolean = false,
    val error: String? = null,
)

object BridgeUpdater {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/kernel-tester-x/Box-Bridge/releases/latest"
    private const val MAGIC = "BBDELTA1"
    private const val OP_END = 0
    private const val OP_COPY = 1
    private const val OP_INSERT = 2

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    suspend fun checkForUpdates(context: Context, silent: Boolean = false) = withContext(Dispatchers.IO) {
        if (_state.value.checking || _state.value.installing) return@withContext
        _state.value = _state.value.copy(
            checking = true,
            error = null,
            upToDate = false,
            statusText = if (silent) _state.value.statusText else "Checking GitHub Releases...",
        )
        try {
            val req = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "BoxBridge/${BuildConfig.VERSION_NAME}")
                .build()
            val body = http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
                resp.body?.string() ?: error("Empty release response")
            }
            val releaseObj = json.parseToJsonElement(body).jsonObject
            val assets = releaseObj["assets"]?.jsonArray ?: emptyList()

            val manifestUrl = assets
                .map { it.jsonObject }
                .firstOrNull { it["name"]?.jsonPrimitive?.content == "update-manifest.json" }
                ?.get("browser_download_url")?.jsonPrimitive?.content

            val manifest = if (manifestUrl != null) {
                val mReq = Request.Builder()
                    .url(manifestUrl)
                    .header("User-Agent", "BoxBridge/${BuildConfig.VERSION_NAME}")
                    .build()
                val mText = http.newCall(mReq).execute().use { r ->
                    if (!r.isSuccessful) error("Manifest HTTP ${r.code}")
                    r.body?.string() ?: error("Empty manifest")
                }
                json.decodeFromString(UpdateManifest.serializer(), mText)
            } else {
                parseFallbackRelease(releaseObj)
            }

            if (manifest != null && manifest.versionCode > BuildConfig.VERSION_CODE) {
                val installedSha = runCatching {
                    sha256File(File(context.applicationInfo.sourceDir))
                }.getOrDefault("")
                val deltaOk = manifest.deltaUrl.isNotBlank() &&
                    manifest.baseSha256.isNotBlank() &&
                    installedSha.equals(manifest.baseSha256, ignoreCase = true)

                _state.value = UpdateUiState(
                    checking = false,
                    available = manifest,
                    canUseDelta = deltaOk,
                    statusText = if (deltaOk) {
                        "Smart Delta Patch ready (${formatMb(manifest.deltaSize)} vs ${formatMb(manifest.apkSize)} full)"
                    } else {
                        "Update v${manifest.versionName} (build ${manifest.versionCode}) ready"
                    },
                )
            } else {
                _state.value = UpdateUiState(
                    checking = false,
                    upToDate = true,
                    statusText = if (silent) "" else "Up to date (v${BuildConfig.VERSION_NAME} b${BuildConfig.VERSION_CODE})",
                )
            }
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                checking = false,
                error = if (silent) null else (e.message ?: "Update check failed"),
                statusText = "",
            )
        }
    }

    fun downloadAndInstall(context: Context) {
        val appCtx = context.applicationContext
        if (_state.value.available == null || _state.value.installing) return
        updateScope.launch {
            performDownloadAndInstall(appCtx)
        }
    }

    private suspend fun performDownloadAndInstall(context: Context) = withContext(Dispatchers.IO) {
        val manifest = _state.value.available ?: return@withContext
        if (_state.value.installing) return@withContext

        _state.value = _state.value.copy(
            installing = true,
            progress = 0.02f,
            error = null,
            statusText = "Preparing update...",
        )

        val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetApk = File(updateDir, "Box-Bridge-${manifest.versionCode}.apk")
        targetApk.delete()

        try {
            var apkReady = false
            val baseApk = File(context.applicationInfo.sourceDir)

            if (_state.value.canUseDelta && manifest.deltaUrl.isNotBlank() && baseApk.canRead()) {
                val patchFile = File(updateDir, "delta-${manifest.versionCode}.bbd")
                try {
                    _state.value = _state.value.copy(statusText = "Downloading Smart Delta (${formatMb(manifest.deltaSize)})...")
                    downloadFile(manifest.deltaUrl, patchFile) { p ->
                        _state.value = _state.value.copy(progress = p * 0.65f)
                    }
                    if (manifest.deltaSha256.isNotBlank()) {
                        val got = sha256File(patchFile)
                        if (!got.equals(manifest.deltaSha256, ignoreCase = true)) {
                            error("Delta SHA-256 mismatch")
                        }
                    }
                    _state.value = _state.value.copy(progress = 0.72f, statusText = "Applying Smart Delta Patch...")
                    applyDeltaPatch(baseApk, patchFile, targetApk)

                    _state.value = _state.value.copy(progress = 0.90f, statusText = "Verifying APK SHA-256...")
                    if (manifest.apkSha256.isNotBlank()) {
                        val rebuiltSha = sha256File(targetApk)
                        if (!rebuiltSha.equals(manifest.apkSha256, ignoreCase = true)) {
                            error("Rebuilt APK SHA-256 mismatch")
                        }
                    }
                    apkReady = true
                } catch (deltaErr: Exception) {
                    BridgeState.log("WARN", "Delta patch fallback to full APK: ${deltaErr.message}")
                    targetApk.delete()
                } finally {
                    patchFile.delete()
                }
            }

            if (!apkReady) {
                _state.value = _state.value.copy(
                    progress = 0.05f,
                    statusText = "Downloading full APK (${formatMb(manifest.apkSize)})...",
                )
                downloadFile(manifest.apkUrl, targetApk) { p ->
                    _state.value = _state.value.copy(progress = 0.05f + p * 0.80f)
                }
                _state.value = _state.value.copy(progress = 0.90f, statusText = "Verifying SHA-256...")
                if (manifest.apkSha256.isNotBlank()) {
                    val got = sha256File(targetApk)
                    if (!got.equals(manifest.apkSha256, ignoreCase = true)) {
                        error("APK SHA-256 mismatch")
                    }
                }
            }

            _state.value = _state.value.copy(progress = 0.96f, statusText = "Installing in-place...")
            val shellStatus = ShellEngine.status.value
            val privileged = shellStatus == ShellStatus.SHIZUKU_READY || shellStatus == ShellStatus.ROOT_READY

            if (privileged) {
                val staged = "/data/local/tmp/box_bridge_update.apk"
                val logPath = "/data/local/tmp/bb_upd.log"
                val copyRes = ShellEngine.exec("cp '${targetApk.absolutePath}' '$staged' && chmod 644 '$staged'", 15)
                if (copyRes.exitCode == 0) {
                    BridgeState.log("INFO", "Triggering detached in-place update to v${manifest.versionName} (b${manifest.versionCode})")
                    _state.value = _state.value.copy(
                        progress = 0.98f,
                        statusText = "Installing silently via Shizuku...",
                    )
                    val installCmd = "setsid sh -c 'sleep 1; pm install -r -g \"$staged\" > \"$logPath\" 2>&1 && rm -f \"$staged\" && am start -n ${context.packageName}/.MainActivity' </dev/null >/dev/null 2>&1 &"
                    ShellEngine.exec(installCmd, 8)
                    delay(4_500L)
                    val logOut = runCatching { ShellEngine.exec("cat '$logPath' 2>/dev/null", 5).stdout.trim() }.getOrDefault("")
                    BridgeState.log("WARN", "Silent Shizuku install did not restart app (${logOut.ifBlank { "no output" }}); opening System Installer")
                } else {
                    BridgeState.log("WARN", "Shizuku staging failed (exit=${copyRes.exitCode}); opening System Installer")
                }
            }

            val opened = withContext(Dispatchers.Main) {
                launchSystemInstaller(context, targetApk)
            }
            _state.value = _state.value.copy(
                installing = false,
                progress = if (opened) 1f else 0f,
                statusText = if (opened) {
                    "System installer opened — tap Update to finish."
                } else {
                    "Enable 'Allow from this source' for Box Bridge, then tap Update again."
                },
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                installing = false,
                error = e.message ?: "Update failed",
                statusText = "",
            )
        }
    }

    private fun launchSystemInstaller(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        return true
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Float) -> Unit) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "BoxBridge/${BuildConfig.VERSION_NAME}")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
            val body = resp.body ?: error("Empty download body")
            val total = body.contentLength().coerceAtLeast(1L)
            var downloaded = 0L
            val buf = ByteArray(65536)
            body.byteStream().use { input ->
                BufferedOutputStream(FileOutputStream(dest), 65536).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
        }
    }

    private fun applyDeltaPatch(baseApk: File, patchFile: File, outApk: File) {
        RandomAccessFile(baseApk, "r").use { oldRaf ->
            DataInputStream(BufferedInputStream(InflaterInputStream(FileInputStream(patchFile)), 65536)).use { dis ->
                val magic = ByteArray(8)
                dis.readFully(magic)
                if (String(magic, Charsets.US_ASCII) != MAGIC) {
                    error("Invalid delta patch header")
                }
                BufferedOutputStream(FileOutputStream(outApk), 131072).use { out ->
                    val buf = ByteArray(131072)
                    while (true) {
                        val op = dis.read()
                        if (op == -1 || op == OP_END) break
                        when (op) {
                            OP_COPY -> {
                                val offset = dis.readLong()
                                var remaining = dis.readInt()
                                oldRaf.seek(offset)
                                while (remaining > 0) {
                                    val toRead = minOf(remaining, buf.size)
                                    val n = oldRaf.read(buf, 0, toRead)
                                    if (n <= 0) error("Unexpected EOF reading base APK")
                                    out.write(buf, 0, n)
                                    remaining -= n
                                }
                            }
                            OP_INSERT -> {
                                var remaining = dis.readInt()
                                while (remaining > 0) {
                                    val toRead = minOf(remaining, buf.size)
                                    dis.readFully(buf, 0, toRead)
                                    out.write(buf, 0, toRead)
                                    remaining -= toRead
                                }
                            }
                            else -> error("Unknown delta opcode: $op")
                        }
                    }
                }
            }
        }
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(131072)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun parseFallbackRelease(releaseObj: JsonObject): UpdateManifest? {
        val tag = releaseObj["tag_name"]?.jsonPrimitive?.content ?: return null
        val assets = releaseObj["assets"]?.jsonArray ?: return null
        val apkAsset = assets.map { it.jsonObject }.firstOrNull {
            it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true
        } ?: return null
        val buildNum = Regex("(?:-b|-)(\\d+)$").find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return UpdateManifest(
            versionName = tag.removePrefix("v").substringBefore("-"),
            versionCode = 10 + buildNum,
            tag = tag,
            apkUrl = apkAsset["browser_download_url"]?.jsonPrimitive?.content ?: return null,
            apkSize = apkAsset["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
        )
    }

    private fun formatMb(bytes: Long): String {
        if (bytes <= 0L) return "?"
        return "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }
}
