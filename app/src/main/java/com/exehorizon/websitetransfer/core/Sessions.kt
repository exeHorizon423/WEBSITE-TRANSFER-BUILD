package com.exehorizon.websitetransfer.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.exehorizon.websitetransfer.RuntimeService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Bridge to the embedded CPython (Chaquopy). All calls return JSON text. */
object PythonBridge {
    @Volatile var ready = false
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var pythonVersion: String = ""
        private set
    @Volatile var packages: Map<String, String> = emptyMap()
        private set
    @Volatile var status: String = "Not started"
        private set

    private fun module() = Python.getInstance().getModule("runner")

    /** First launch: extracts the bundled runtime and imports Flask. Runs on a worker thread. */
    fun init(ctx: Context) {
        Thread {
            try {
                status = "Extracting Python runtime..."
                if (!Python.isStarted()) Python.start(AndroidPlatform(ctx.applicationContext))
                status = "Configuring Flask..."
                val info = JSONObject(module().callAttr("info").toString())
                pythonVersion = info.optString("python")
                val pk = info.optJSONObject("packages")
                val map = LinkedHashMap<String, String>()
                if (pk != null) {
                    for (k in pk.keys()) map[k] = if (pk.isNull(k)) "missing" else pk.optString(k)
                }
                packages = map
                ready = true
                status = "Ready"
            } catch (t: Throwable) {
                error = t.message ?: t.toString()
                status = "Failed: $error"
            }
        }.also { it.name = "python-init"; it.isDaemon = true }.start()
    }

    fun start(sid: String, dir: File, entry: String, port: Int, mode: String): String? {
        return try {
            val r = JSONObject(module().callAttr("start_session", sid, dir.absolutePath, entry, port, mode).toString())
            if (r.optBoolean("ok")) null else r.optString("error", "Could not start")
        } catch (t: Throwable) {
            t.message ?: t.toString()
        }
    }

    fun stop(sid: String): String? {
        return try {
            JSONObject(module().callAttr("stop_session", sid).toString()).optString("note").ifEmpty { null }
        } catch (t: Throwable) {
            t.message
        }
    }

    fun forget(sid: String) {
        try { module().callAttr("forget", sid) } catch (t: Throwable) { }
    }

    fun poll(sid: String): JSONObject? {
        return try { JSONObject(module().callAttr("poll", sid).toString()) } catch (t: Throwable) { null }
    }
}

object Sessions {
    lateinit var appContext: Context
        private set
    val list = CopyOnWriteArrayList<Session>()
    @Volatile var currentId: String? = null
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var pollerStarted = false
    @Volatile var onChange: (() -> Unit)? = null

    private fun file() = File(appContext.filesDir, "sessions.json")

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        load()
        if (!pollerStarted) {
            pollerStarted = true
            Thread { pollLoop() }.also { it.name = "session-poller"; it.isDaemon = true }.start()
        }
    }

    val current: Session? get() = list.firstOrNull { it.id == currentId } ?: list.firstOrNull()

    fun byId(id: String?): Session? = list.firstOrNull { it.id == id }

    private fun load() {
        list.clear()
        try {
            if (!file().exists()) return
            val root = JSONObject(file().readText())
            currentId = root.optString("current").ifEmpty { null }
            val arr = root.optJSONArray("sessions") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = Session(o.getString("id"), o.optString("name", "Session"))
                s.projectName = o.optString("projectName", s.name)
                s.runtime = try { RuntimeKind.valueOf(o.optString("runtime", "PYTHON")) } catch (e: Exception) { RuntimeKind.PYTHON }
                s.entry = o.optString("entry", "")
                s.port = o.optInt("port", 8080)
                list.add(s)
            }
        } catch (e: Exception) {
            // corrupted file: start empty, project folders remain on disk
        }
    }

    @Synchronized
    fun save() {
        try {
            val arr = JSONArray()
            for (s in list) {
                arr.put(JSONObject().put("id", s.id).put("name", s.name).put("projectName", s.projectName)
                    .put("runtime", s.runtime.name).put("entry", s.entry).put("port", s.port))
            }
            val root = JSONObject().put("current", currentId ?: "").put("sessions", arr)
            val tmp = File(appContext.filesDir, "sessions.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file())
        } catch (e: Exception) {
        }
    }

    fun create(name: String): Session {
        val s = Session(UUID.randomUUID().toString().replace("-", "").take(10), name.trim().ifEmpty { "Session ${list.size + 1}" })
        s.dir(appContext).mkdirs()
        s.port = nextFreePort(Prefs.defaultPort(appContext))
        list.add(s)
        currentId = s.id
        save()
        return s
    }

    private fun nextFreePort(start: Int): Int {
        var p = start
        while (list.any { it.port == p } && p < 65000) p++
        return p
    }

    fun rename(s: Session, name: String) {
        s.name = name.trim().ifEmpty { s.name }
        save()
    }

    fun select(s: Session) {
        currentId = s.id
        save()
    }

    /** Stops the session and deletes its project files. */
    fun close(s: Session) {
        stop(s)
        worker.execute {
            if (s.runtime == RuntimeKind.PYTHON) PythonBridge.forget(s.id)
            s.dir(appContext).deleteRecursively()
        }
        list.remove(s)
        if (currentId == s.id) currentId = list.firstOrNull()?.id
        save()
        notifyChange()
    }

    fun redetect(s: Session) {
        val d = ProjectUtil.detect(s.dir(appContext))
        s.runtime = d.runtime
        s.entry = d.entry
        save()
    }

    fun start(s: Session) {
        if (s.state == RunState.RUNNING || s.state == RunState.STARTING) return
        s.error = null
        s.stopRequested = false
        s.logs.add(LogKind.SYS, "Preparing to start ${s.name}")
        val dir = s.dir(appContext)
        if (s.entry.isEmpty() && s.runtime == RuntimeKind.PYTHON && dir.listFiles().isNullOrEmpty()) {
            fail(s, "The project has no files yet. Create or import a file first.")
            return
        }
        if (s.port < 1024 || s.port > 65535) {
            fail(s, "Port must be between 1024 and 65535")
            return
        }
        if (list.any { it.id != s.id && it.port == s.port && (it.state == RunState.RUNNING || it.state == RunState.STARTING) }) {
            fail(s, "Port ${s.port} is already used by another running session")
            return
        }
        if (!Net.isPortFree(s.port)) {
            fail(s, "Port ${s.port} is already in use on this device. Choose another port.")
            return
        }
        s.state = RunState.STARTING
        s.launching = true
        notifyChange()
        worker.execute {
            try {
                when (s.runtime) {
                    RuntimeKind.PYTHON -> startPython(s, dir)
                    RuntimeKind.NODE -> startNode(s, dir)
                }
            } finally {
                s.launching = false
            }
            notifyChange()
        }
    }

    private fun fail(s: Session, msg: String) {
        s.state = RunState.ERROR
        s.error = msg
        s.logs.add(LogKind.ERR, msg)
        notifyChange()
    }

    private fun startPython(s: Session, dir: File) {
        if (!PythonBridge.ready) {
            fail(s, PythonBridge.error?.let { "Python runtime failed: $it" } ?: "Python runtime is still being prepared. Try again in a moment.")
            return
        }
        val mode = if (s.entry.isEmpty()) "static" else "script"
        if (mode == "script" && !File(dir, s.entry).isFile) {
            fail(s, "Entry file '${s.entry}' does not exist")
            return
        }
        val err = PythonBridge.start(s.id, dir, s.entry, s.port, mode)
        if (err != null) fail(s, err)
    }

    private fun startNode(s: Session, dir: File) {
        val node = Runtimes.binary(appContext, RuntimeId.NODE)
        if (node == null) {
            fail(s, "Node.js is not installed. Open Runtime Manager and install it first.")
            return
        }
        if (s.entry.isEmpty() || !File(dir, s.entry).isFile) {
            fail(s, "Entry file '${s.entry}' does not exist")
            return
        }
        val env = HashMap(Runtimes.childEnv(appContext, RuntimeId.NODE))
        env["PORT"] = s.port.toString()
        env["HOST"] = "127.0.0.1"
        val proc = ManagedProcess(listOf(node.absolutePath, s.entry), env, dir) { line ->
            val isErr = line.contains("Error", false) || line.startsWith("    at ") || line.contains("EADDRINUSE")
            s.logs.add(if (isErr) LogKind.ERR else LogKind.OUT, line)
        }
        s.process = proc
        val err = proc.start()
        if (err != null) fail(s, err) else s.logs.add(LogKind.SYS, "Node.js process started")
    }

    fun stop(s: Session) {
        if (s.state == RunState.STOPPED) return
        s.stopRequested = true
        worker.execute {
            when (s.runtime) {
                RuntimeKind.PYTHON -> {
                    val note = PythonBridge.stop(s.id)
                    if (note != null) s.logs.add(LogKind.SYS, note)
                }
                RuntimeKind.NODE -> {
                    s.process?.stop()
                    s.logs.add(LogKind.SYS, "Stopped")
                }
            }
            s.state = RunState.STOPPED
            notifyChange()
        }
    }

    fun stopAll() {
        list.filter { it.state == RunState.RUNNING || it.state == RunState.STARTING }.forEach { stop(it) }
        Tunnels.stopAll()
    }

    fun runningCount(): Int = list.count { it.state == RunState.RUNNING || it.state == RunState.STARTING }

    fun notifyChange() {
        RuntimeService.sync(appContext)
        onChange?.invoke()
    }

    // ---- polling -------------------------------------------------------
    private fun pollLoop() {
        var lastServiceCount = -1
        while (true) {
            try {
                for (s in list) {
                    if (s.runtime == RuntimeKind.PYTHON) pollPython(s) else pollNode(s)
                }
                val count = runningCount() + Tunnels.activeCount()
                if (count != lastServiceCount) {
                    lastServiceCount = count
                    notifyChange()
                }
                Thread.sleep(400)
            } catch (e: InterruptedException) {
                return
            } catch (e: Throwable) {
                try { Thread.sleep(1000) } catch (ie: InterruptedException) { return }
            }
        }
    }

    private fun pollPython(s: Session) {
        if (s.launching || !PythonBridge.ready) return
        if (s.state == RunState.STOPPED && s.stopRequested) {
            drain(s)
            return
        }
        val o = PythonBridge.poll(s.id) ?: return
        val lines = o.optJSONArray("lines")
        if (lines != null) {
            for (i in 0 until lines.length()) {
                val pair = lines.getJSONArray(i)
                val kind = when (pair.getString(0)) {
                    "out" -> LogKind.OUT
                    "err" -> LogKind.ERR
                    "sys" -> LogKind.SYS
                    else -> LogKind.LOG
                }
                s.logs.add(kind, pair.getString(1))
            }
        }
        if (s.state == RunState.STARTING || s.state == RunState.RUNNING) {
            when (o.optString("state")) {
                "running" -> if (s.state != RunState.RUNNING) s.state = RunState.RUNNING
                "error" -> {
                    s.state = RunState.ERROR
                    s.error = o.optString("error").ifEmpty { "The script failed. See Error Logs." }
                }
                "stopped" -> {
                    s.state = RunState.STOPPED
                    s.logs.add(LogKind.SYS, "Process finished")
                }
            }
        }
    }

    private fun drain(s: Session) {
        val o = PythonBridge.poll(s.id) ?: return
        val lines = o.optJSONArray("lines") ?: return
        for (i in 0 until lines.length()) {
            val pair = lines.getJSONArray(i)
            val kind = when (pair.getString(0)) { "out" -> LogKind.OUT; "err" -> LogKind.ERR; "sys" -> LogKind.SYS; else -> LogKind.LOG }
            s.logs.add(kind, pair.getString(1))
        }
    }

    private fun pollNode(s: Session) {
        if (s.launching) return
        val p = s.process ?: return
        if (s.state == RunState.STARTING && p.isAlive && Net.isPortOpen(s.port, 150)) {
            s.state = RunState.RUNNING
        } else if ((s.state == RunState.STARTING || s.state == RunState.RUNNING) && !p.isAlive) {
            val code = p.exitCode
            if (s.stopRequested || code == 0) {
                s.state = RunState.STOPPED
            } else {
                s.state = RunState.ERROR
                s.error = "Node.js exited with code $code"
            }
            s.logs.add(LogKind.SYS, "Process exited (code $code)")
        }
    }
}

/** Importing user files and archives into a project. */
object ProjectImporter {
    class Result(val files: Int, val message: String?)

    fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrEmpty()) return n
                }
            }
        } catch (e: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    fun import(ctx: Context, uris: List<Uri>, session: Session): Result {
        val dir = session.dir(ctx)
        dir.mkdirs()
        var total = 0
        val problems = ArrayList<String>()
        for (uri in uris) {
            val raw = displayName(ctx, uri)
            val name = SafePath.sanitizeSegment(raw)
            try {
                if (name.lowercase().endsWith(".zip")) {
                    val tmp = File(dir, ".import_" + System.nanoTime())
                    ctx.contentResolver.openInputStream(uri)?.use { total += Archive.unzip(it, tmp) }
                        ?: throw java.io.IOException("Cannot open $raw")
                    Archive.flattenSingleRoot(tmp)
                    mergeInto(tmp, dir)
                    tmp.deleteRecursively()
                    if (session.projectName == session.name || session.projectName.isEmpty()) {
                        session.projectName = name.removeSuffix(".zip").removeSuffix(".ZIP")
                    }
                } else {
                    val target = File(dir, name)
                    ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        target.outputStream().use { out -> ins.copyTo(out) }
                    } ?: throw java.io.IOException("Cannot open $raw")
                    total++
                }
            } catch (e: Exception) {
                problems.add("$raw: ${e.message}")
            }
        }
        Sessions.redetect(session)
        return Result(total, if (problems.isEmpty()) null else problems.joinToString("\n"))
    }

    private fun mergeInto(src: File, dest: File) {
        src.listFiles()?.forEach { child ->
            val target = File(dest, child.name)
            if (child.isDirectory) {
                target.mkdirs()
                mergeInto(child, target)
            } else {
                target.parentFile?.mkdirs()
                child.copyTo(target, overwrite = true)
            }
        }
    }
}
