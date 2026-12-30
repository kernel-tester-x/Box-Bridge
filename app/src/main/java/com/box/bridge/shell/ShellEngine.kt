package com.box.bridge.shell

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.box.bridge.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val engine: String,
)

enum class ShellStatus(val label: String) {
    SHIZUKU_READY("Shizuku UID 2000"),
    ROOT_READY("Root (su)"),
    NEEDS_PERMISSION("Tap to Allow Shizuku"),
    SHIZUKU_STOPPED("Start Shizuku First"),
}

object ShellEngine {
    private const val REQ_CODE_SHIZUKU = 8765

    private val _status = MutableStateFlow(ShellStatus.SHIZUKU_STOPPED)
    val status: StateFlow<ShellStatus> = _status.asStateFlow()

    @Volatile
    private var boundService: IShellService? = null

    @Volatile
    private var hasRoot: Boolean = false

    private var appContext: Context? = null
    private var initialized = false

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) {
                boundService = IShellService.Stub.asInterface(service)
                _status.value = ShellStatus.SHIZUKU_READY
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
        if (isShizukuGranted()) bindShizukuService()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        boundService = null
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == REQ_CODE_SHIZUKU && grantResult == PackageManager.PERMISSION_GRANTED) {
            bindShizukuService()
        }
        refreshStatus()
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (initialized) {
            refreshStatus()
            return
        }
        initialized = true
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        hasRoot = probeRoot()
        refreshStatus()
        if (isShizukuGranted()) {
            bindShizukuService()
        }
    }

    fun refreshStatus() {
        val ping = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        _status.value = when {
            boundService != null && ping -> ShellStatus.SHIZUKU_READY
            ping && isShizukuGranted() -> {
                bindShizukuService()
                ShellStatus.SHIZUKU_READY
            }
            ping -> ShellStatus.NEEDS_PERMISSION
            hasRoot -> ShellStatus.ROOT_READY
            else -> ShellStatus.SHIZUKU_STOPPED
        }
    }

    fun isShizukuGranted(): Boolean {
        return runCatching {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestShizukuPermission() {
        runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    bindShizukuService()
                } else {
                    Shizuku.requestPermission(REQ_CODE_SHIZUKU)
                }
            }
        }
        refreshStatus()
    }

    fun bindShizukuService() {
        val ctx = appContext ?: return
        if (boundService != null) return
        runCatching {
            val args = Shizuku.UserServiceArgs(
                ComponentName(ctx.packageName, ShizukuShellService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
            Shizuku.bindUserService(args, userServiceConnection)
        }
    }

    suspend fun exec(command: String, timeoutSeconds: Int = 30): ShellResult = withContext(Dispatchers.IO) {
        val svc = boundService
        if (svc != null) {
            try {
                val raw = svc.exec(command, timeoutSeconds)
                val obj = JSONObject(raw)
                return@withContext ShellResult(
                    exitCode = obj.optInt("exitCode", -1),
                    stdout = obj.optString("stdout", ""),
                    stderr = obj.optString("stderr", ""),
                    engine = "shizuku",
                )
            } catch (e: Throwable) {
                boundService = null
                refreshStatus()
            }
        }

        if (hasRoot) {
            return@withContext execLocal(listOf("su", "-c", command), timeoutSeconds, "root")
        }

        execLocal(listOf("sh", "-c", command), timeoutSeconds, "app-sandbox")
    }

    private fun execLocal(args: List<String>, timeoutSeconds: Int, engine: String): ShellResult {
        return try {
            val proc = ProcessBuilder(args).start()
            val out = StringBuilder()
            val err = StringBuilder()
            val t1 = Thread {
                BufferedReader(InputStreamReader(proc.inputStream)).use { r ->
                    r.lineSequence().forEach { if (out.length < 200_000) out.append(it).append('\n') }
                }
            }
            val t2 = Thread {
                BufferedReader(InputStreamReader(proc.errorStream)).use { r ->
                    r.lineSequence().forEach { if (err.length < 64_000) err.append(it).append('\n') }
                }
            }
            t1.start(); t2.start()
            val ok = proc.waitFor(timeoutSeconds.coerceIn(2, 120).toLong(), TimeUnit.SECONDS)
            if (!ok) proc.destroyForcibly()
            t1.join(1000); t2.join(1000)
            ShellResult(
                exitCode = if (ok) proc.exitValue() else 124,
                stdout = out.toString(),
                stderr = if (ok) err.toString() else err.toString() + "\nTimed out after ${timeoutSeconds}s",
                engine = engine,
            )
        } catch (e: Throwable) {
            ShellResult(-1, "", e.message ?: e.javaClass.simpleName, engine)
        }
    }

    private fun probeRoot(): Boolean {
        return runCatching {
            val p = ProcessBuilder("su", "-c", "id").start()
            val ok = p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
            if (!ok) p.destroyForcibly()
            ok
        }.getOrDefault(false)
    }
}
