package com.exehorizon.websitetransfer.core

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Wrapper for an external process. The command is always an argument list that is
 * executed directly (never through a shell), so user input cannot inject commands.
 */
class ManagedProcess(
    private val command: List<String>,
    private val env: Map<String, String> = emptyMap(),
    private val workDir: File? = null,
    private val onLine: (String) -> Unit
) {
    @Volatile private var proc: Process? = null
    @Volatile private var reader: Thread? = null

    val isAlive: Boolean get() = proc?.isAlive == true

    val exitCode: Int?
        get() {
            val p = proc ?: return null
            return try { p.exitValue() } catch (e: IllegalThreadStateException) { null }
        }

    /** Returns null on success, or an error message. */
    fun start(): String? {
        return try {
            val pb = ProcessBuilder(command)
            pb.redirectErrorStream(true)
            if (workDir != null) pb.directory(workDir)
            pb.environment().putAll(env)
            val p = pb.start()
            proc = p
            val t = Thread {
                try {
                    BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8)).use { r ->
                        while (true) {
                            val line = r.readLine() ?: break
                            onLine(line)
                        }
                    }
                } catch (e: Exception) {
                    // stream closed on stop
                }
            }
            t.isDaemon = true
            t.name = "proc-reader"
            t.start()
            reader = t
            null
        } catch (e: Exception) {
            "Cannot start ${File(command[0]).name}: ${e.message}"
        }
    }

    fun stop() {
        val p = proc ?: return
        if (!p.isAlive) return
        p.destroy()
        try {
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                p.waitFor(2, TimeUnit.SECONDS)
            }
        } catch (e: InterruptedException) {
            p.destroyForcibly()
        }
    }

    companion object {
        /** Run a short command and capture its combined output. */
        fun runOnce(command: List<String>, env: Map<String, String> = emptyMap(), timeoutSec: Long = 10): Pair<Int, String> {
            return try {
                val pb = ProcessBuilder(command)
                pb.redirectErrorStream(true)
                pb.environment().putAll(env)
                val p = pb.start()
                val sb = StringBuilder()
                val t = Thread {
                    try {
                        p.inputStream.bufferedReader().useLines { seq -> seq.forEach { sb.append(it).append('\n') } }
                    } catch (e: Exception) {
                    }
                }
                t.isDaemon = true
                t.start()
                if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    return Pair(-1, "timed out")
                }
                t.join(1000)
                Pair(p.exitValue(), sb.toString().trim())
            } catch (e: Exception) {
                Pair(-2, e.message ?: e.toString())
            }
        }
    }
}
