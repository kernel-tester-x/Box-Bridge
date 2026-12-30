package com.box.bridge.shell

import androidx.annotation.Keep
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

@Keep
class ShizukuShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String?, timeoutSeconds: Int): String {
        val cmd = command?.trim().orEmpty()
        if (cmd.isEmpty()) {
            return JSONObject()
                .put("exitCode", -1)
                .put("stdout", "")
                .put("stderr", "Empty command")
                .toString()
        }
        val safeTimeout = timeoutSeconds.coerceIn(2, 120).toLong()
        return try {
            val process = ProcessBuilder("sh", "-c", cmd)
                .redirectErrorStream(false)
                .start()
            val stdout = StringBuilder()
            val stderr = StringBuilder()
            val outThread = Thread {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stdout.length < 250_000) {
                            stdout.append(line).append('\n')
                        }
                    }
                }
            }
            val errThread = Thread {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stderr.length < 64_000) {
                            stderr.append(line).append('\n')
                        }
                    }
                }
            }
            outThread.start()
            errThread.start()
            val finished = process.waitFor(safeTimeout, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            outThread.join(1500)
            errThread.join(1500)
            val exitCode = if (finished) process.exitValue() else 124
            JSONObject()
                .put("exitCode", exitCode)
                .put("stdout", stdout.toString())
                .put("stderr", if (finished) stderr.toString() else (stderr.toString() + "\nCommand timed out after ${safeTimeout}s"))
                .toString()
        } catch (e: Throwable) {
            JSONObject()
                .put("exitCode", -2)
                .put("stdout", "")
                .put("stderr", e.message ?: e.javaClass.simpleName)
                .toString()
        }
    }
}
