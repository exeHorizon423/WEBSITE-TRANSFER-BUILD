package com.exehorizon.websitetransfer.core

import android.content.Context
import java.io.File
import java.util.ArrayDeque

object LogKind {
    const val OUT = 0   // stdout
    const val LOG = 1   // informational stderr (request log etc.)
    const val ERR = 2   // errors / tracebacks
    const val SYS = 3   // messages from the app itself
}

class LogLine(val kind: Int, val text: String, val time: Long = System.currentTimeMillis())

/** Thread-safe ring buffer of log lines. */
class LogBuffer(private val capacity: Int = 3000) {
    private val lines = ArrayDeque<LogLine>()
    @Volatile var version = 0
        private set

    @Synchronized
    fun add(kind: Int, text: String) {
        lines.addLast(LogLine(kind, text))
        while (lines.size > capacity) lines.removeFirst()
        version++
    }

    @Synchronized
    fun snapshot(errorsOnly: Boolean = false): List<LogLine> =
        if (errorsOnly) lines.filter { it.kind == LogKind.ERR } else lines.toList()

    @Synchronized
    fun clear() {
        lines.clear()
        version++
    }

    @Synchronized
    fun lastLines(n: Int): List<String> = lines.toList().takeLast(n).map { it.text }
}

enum class RuntimeKind { PYTHON, NODE }

enum class RunState { STOPPED, STARTING, RUNNING, ERROR }

class Session(val id: String, var name: String) {
    var projectName: String = name
    var runtime: RuntimeKind = RuntimeKind.PYTHON
    var entry: String = ""        // relative path of the file to run, "" = static site
    var port: Int = 8080

    @Volatile var state: RunState = RunState.STOPPED
    @Volatile var error: String? = null
    val logs = LogBuffer()

    /** Set only for Node.js sessions. */
    @Volatile var process: ManagedProcess? = null
    @Volatile var stopRequested = false
    /** true while a start request is being handed to the runtime (poller must not interpret old state) */
    @Volatile var launching = false

    val url: String get() = "http://127.0.0.1:$port"

    fun dir(ctx: Context): File = File(File(ctx.filesDir, "projects"), id)
}

object ProjectUtil {
    private val PY_ENTRY = listOf("app.py", "main.py", "server.py", "wsgi.py", "run.py", "index.py")
    private val JS_ENTRY = listOf("server.js", "app.js", "index.js", "main.js")

    data class Detection(val runtime: RuntimeKind, val entry: String)

    private fun walk(root: File, maxDepth: Int = 4): List<String> {
        val out = ArrayList<String>()
        fun rec(dir: File, prefix: String, depth: Int) {
            val kids = dir.listFiles() ?: return
            for (k in kids.sortedBy { it.name.lowercase() }) {
                val rel = if (prefix.isEmpty()) k.name else prefix + "/" + k.name
                if (k.isDirectory) {
                    if (depth < maxDepth && k.name != "__pycache__" && k.name != "node_modules") rec(k, rel, depth + 1)
                } else {
                    out.add(rel)
                }
            }
        }
        rec(root, "", 0)
        return out
    }

    fun listFiles(root: File): List<String> = walk(root, 8)

    /** Guess how to run a project. Returns entry "" for a pure static site. */
    fun detect(root: File): Detection {
        val files = walk(root, 3)
        val set = files.toSet()
        for (c in PY_ENTRY) if (c in set) return Detection(RuntimeKind.PYTHON, c)
        if ("package.json" in set) {
            for (c in JS_ENTRY) if (c in set) return Detection(RuntimeKind.NODE, c)
        }
        for (c in JS_ENTRY) if (c in set) return Detection(RuntimeKind.NODE, c)
        // any python file that looks like a Flask app
        for (f in files.filter { it.endsWith(".py") }) {
            val text = try { File(root, f).readText().take(20000) } catch (e: Exception) { "" }
            if (text.contains("Flask(")) return Detection(RuntimeKind.PYTHON, f)
        }
        val anyPy = files.firstOrNull { it.endsWith(".py") }
        if (anyPy != null) return Detection(RuntimeKind.PYTHON, anyPy)
        return Detection(RuntimeKind.PYTHON, "") // static
    }
}
