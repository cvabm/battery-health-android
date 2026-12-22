package com.cvabm.batteryhealth

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

data class ShellResult(
    val code: Int,
    val stdout: String,
    val stderr: String,
) {
    val ok: Boolean get() = code == 0
    val text: String get() = (stdout + "\n" + stderr).trim()
}

object ShizukuShell {
    const val REQUEST_CODE = 1001

    fun isAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        if (Shizuku.isPreV11()) return
        Shizuku.requestPermission(REQUEST_CODE)
    }

    fun exec(
        command: String,
        timeoutMs: Long = 20_000,
        onStdoutLine: ((String) -> Unit)? = null,
    ): ShellResult {
        val process = newProcess(arrayOf("sh", "-c", command))
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outThread = Thread {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                reader.lineSequence().forEach { line ->
                    stdout.append(line).append('\n')
                    onStdoutLine?.invoke(line)
                }
            }
        }
        val errThread = Thread {
            BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                reader.lineSequence().forEach { stderr.append(it).append('\n') }
            }
        }
        outThread.start()
        errThread.start()
        val code = waitForProcess(process, timeoutMs)
        if (code == null) {
            process.destroy()
            outThread.join(1000)
            errThread.join(1000)
            return ShellResult(-1, stdout.toString(), "命令超时: $command")
        }
        outThread.join()
        errThread.join()
        return ShellResult(code, stdout.toString(), stderr.toString())
    }

    fun copyRemoteFile(remotePath: String, dest: File, timeoutMs: Long = 120_000) {
        dest.parentFile?.mkdirs()
        val process = newProcess(arrayOf("sh", "-c", "cat '$remotePath'"))
        val worker = Thread {
            process.inputStream.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        }
        worker.start()
        val code = waitForProcess(process, timeoutMs)
        if (code == null) {
            process.destroy()
            worker.join(1000)
            throw IllegalStateException("拷贝系统日志超时")
        }
        worker.join()
        if (code != 0) {
            throw IllegalStateException("拷贝系统日志失败")
        }
    }

    private fun newProcess(cmd: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }

    private fun waitForProcess(process: Process, timeoutMs: Long): Int? {
        val code = arrayOfNulls<Int>(1)
        val error = arrayOfNulls<Throwable>(1)
        val waiter = Thread {
            try {
                code[0] = process.waitFor()
            } catch (t: Throwable) {
                error[0] = t
            }
        }
        waiter.start()
        waiter.join(timeoutMs)
        if (waiter.isAlive) {
            return null
        }
        error[0]?.let { throw it }
        return code[0] ?: -1
    }
}
