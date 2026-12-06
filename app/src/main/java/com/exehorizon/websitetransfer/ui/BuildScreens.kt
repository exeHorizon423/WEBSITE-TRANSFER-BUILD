package com.exehorizon.websitetransfer.ui

import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.exehorizon.websitetransfer.core.LogBuffer
import com.exehorizon.websitetransfer.core.LogKind
import com.exehorizon.websitetransfer.core.ProjectImporter
import com.exehorizon.websitetransfer.core.ProjectUtil
import com.exehorizon.websitetransfer.core.PythonBridge
import com.exehorizon.websitetransfer.core.RunState
import com.exehorizon.websitetransfer.core.RuntimeKind
import com.exehorizon.websitetransfer.core.SafePath
import com.exehorizon.websitetransfer.core.Session
import com.exehorizon.websitetransfer.core.Sessions
import com.exehorizon.websitetransfer.core.Tunnels
import java.io.File

// =====================================================================
// Dashboard
// =====================================================================
class DashboardScreen : Screen() {
    override val title = "Dashboard"
    private lateinit var status: TextView

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))
        col.addv(act.label("WEBSITE TRANSFER & BUILD", 20f, C.GOLD, bold = true))
        col.addv(act.label("Developer: EXE Horizon  ·  ARM64  ·  Standalone", 12f, C.MUTED), t = 2, b = 16)

        col.addv(bigCard("1  Website Build", "Upload or create a Python / Flask / HTML project, edit the code and run it on this phone.") {
            act.show(BuildScreen())
        }, b = 12)
        col.addv(bigCard("2  Public URL Transfer", "Expose a localhost port to the internet with a Cloudflare Tunnel or ngrok.") {
            act.show(TunnelScreen())
        }, b = 12)

        val st = act.card()
        st.addv(act.label("Status", 15f, C.TEXT, bold = true), b = 6)
        status = act.label("", 13f, C.MUTED)
        st.addv(status)
        col.addv(st)
        scroll.addView(col)
        refresh()
        return scroll
    }

    private fun bigCard(title: String, desc: String, onClick: () -> Unit): View {
        val c = act.card()
        c.background = rounded(C.SURFACE, act.dp(12), act.dp(1), C.GOLD_DIM)
        c.addv(act.label(title, 18f, C.GOLD, bold = true), b = 4)
        c.addv(act.label(desc, 13f, C.MUTED))
        c.isClickable = true
        c.setOnClickListener { onClick() }
        return c
    }

    override fun refresh() {
        val py = if (PythonBridge.ready) "ready (Python ${PythonBridge.pythonVersion})" else PythonBridge.status
        status.text = "Python runtime: $py\n" +
            "Sessions: ${Sessions.list.size}  ·  running servers: ${Sessions.runningCount()}\n" +
            "Active tunnels: ${Tunnels.activeCount()}"
    }
}

// =====================================================================
// Website Build: upload / create
// =====================================================================
class BuildScreen : Screen() {
    override val title = "Website Build"
    private lateinit var list: LinearLayout
    private var signature = ""

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))

        val up = act.card()
        up.addv(act.label("A. Upload Project", 16f, C.GOLD, bold = true), b = 4)
        up.addv(
            act.label("Pick .py files, a Flask project as .zip, or .html / .css / .js files. Multiple files can be selected.", 13f, C.MUTED), b = 10
        )
        up.addv(act.btn("Choose files…", primary = true) { upload() })
        col.addv(up, b = 12)

        val cr = act.card()
        cr.addv(act.label("B. Create Project", 16f, C.GOLD, bold = true), b = 4)
        cr.addv(act.label("Start with an empty project and write your own code in the built-in editor.", 13f, C.MUTED), b = 10)
        cr.addv(act.btn("New project…", primary = true) { create() })
        col.addv(cr, b = 12)

        col.addv(act.label("Your projects", 15f, C.TEXT, bold = true), b = 6)
        list = act.vbox()
        col.addv(list)
        scroll.addView(col)
        refresh()
        return scroll
    }

    private fun upload() {
        act.pickFiles { uris: List<Uri> ->
            val first = ProjectImporter.displayName(act, uris[0])
            val s = Sessions.create(first.substringBeforeLast('.', first).take(40))
            s.projectName = s.name
            act.toast("Importing…")
            Thread {
                val r = ProjectImporter.import(act, uris, s)
                act.runOnUiThread {
                    if (r.message != null) act.alert("Some files could not be imported", r.message)
                    act.toast("Imported ${r.files} file(s)")
                    act.openProject(s)
                }
            }.start()
        }
    }

    private fun create() {
        act.promptText("Project name", "e.g. my-flask-site", "", "Create") { name ->
            val n = name.trim()
            if (n.isEmpty() || n.length > 40) {
                act.toast("Enter a name (max 40 characters)")
                return@promptText
            }
            val s = Sessions.create(n)
            act.openProject(s)
        }
    }

    override fun refresh() {
        val sig = Sessions.list.joinToString("|") { it.id + it.name + it.state }
        if (sig == signature) return
        signature = sig
        list.removeAllViews()
        if (Sessions.list.isEmpty()) {
            list.addv(act.label("No projects yet.", 13f, C.MUTED))
            return
        }
        for (s in Sessions.list) {
            val row = act.card()
            row.addv(act.label(s.name, 15f, C.TEXT, bold = true))
            row.addv(act.label("${s.runtime.name.lowercase()} · ${stateText(s.state)} · port ${s.port}", 12f, stateColor(s.state)), t = 2, b = 8)
            row.addv(act.btn("Open") { act.openProject(s) }, w = WRAP)
            list.addv(row, b = 8)
        }
    }
}

fun stateText(s: RunState): String = when (s) {
    RunState.STOPPED -> "stopped"
    RunState.STARTING -> "starting…"
    RunState.RUNNING -> "running"
    RunState.ERROR -> "error"
}

fun stateColor(s: RunState): Int = when (s) {
    RunState.RUNNING -> C.OK
    RunState.STARTING -> C.WARN
    RunState.ERROR -> C.ERR
    RunState.STOPPED -> C.MUTED
}

// =====================================================================
// Project: file manager + server control + console + error logs
// =====================================================================
class ProjectScreen(private val s: Session) : Screen() {
    override val title: String get() = s.name

    private lateinit var statusView: TextView
    private lateinit var urlView: TextView
    private lateinit var startBtn: TextView
    private lateinit var stopBtn: TextView
    private lateinit var portInput: android.widget.EditText
    private lateinit var entryBtn: TextView
    private lateinit var actionRow: LinearLayout
    private lateinit var body: android.widget.FrameLayout
    private lateinit var tabFiles: TextView
    private lateinit var tabConsole: TextView
    private lateinit var tabErrors: TextView

    private var tab = 1
    private var filesView: LinearLayout? = null
    private var consoleScroll: ScrollView? = null
    private var consoleText: TextView? = null
    private var errorsScroll: ScrollView? = null
    private var errorsText: TextView? = null
    private var shownConsoleVersion = -1
    private var shownErrorsVersion = -1
    private var filesSig = ""
    private var tickCount = 0

    override fun build(): View {
        val root = act.vbox()
        root.setPadding(act.dp(12), act.dp(10), act.dp(12), 0)

        val head = act.card()
        val r1 = act.hbox()
        statusView = act.label("", 14f, C.MUTED, bold = true)
        r1.addv(statusView, weight = 1f, w = 0)
        r1.addv(act.label(s.runtime.name.lowercase(), 12f, C.MUTED), w = WRAP)
        head.addv(r1)
        urlView = act.label("", 14f, C.GOLD, mono = true)
        urlView.setOnClickListener { act.copyToClipboard("url", s.url) }
        head.addv(urlView, t = 4)
        actionRow = act.hbox()
        actionRow.addv(act.btn("Open in Chrome") { act.openInChrome(s.url) }, w = WRAP, r = 8)
        actionRow.addv(act.btn("Public URL") { act.show(TunnelScreen(s.url)) }, w = WRAP)
        head.addv(actionRow, t = 6)

        val ctl = act.hbox()
        startBtn = act.btn("▶ Start", primary = true) { start() }
        stopBtn = act.btn("■ Stop", danger = true) { Sessions.stop(s) }
        ctl.addv(startBtn, w = WRAP, r = 8)
        ctl.addv(stopBtn, w = WRAP, r = 8)
        ctl.addv(act.label("Port", 12f, C.MUTED), w = WRAP, r = 6)
        portInput = act.input("8080", s.port.toString(), numeric = true, mono = true)
        portInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val p = e?.toString()?.toIntOrNull()
                if (p != null && p in 1024..65535 && s.state != RunState.RUNNING && s.state != RunState.STARTING) {
                    s.port = p
                    Sessions.save()
                }
            }
        })
        ctl.addv(portInput, w = act.dp(90))
        head.addv(ctl, t = 8)
        entryBtn = act.btn("") { chooseEntry() }
        head.addv(entryBtn, t = 8)
        root.addv(head)

        val tabs = act.hbox()
        tabFiles = act.btn("Files") { selectTab(0) }
        tabConsole = act.btn("Console") { selectTab(1) }
        tabErrors = act.btn("Error Logs") { selectTab(2) }
        tabs.addv(tabFiles, weight = 1f, w = 0, r = 6)
        tabs.addv(tabConsole, weight = 1f, w = 0, r = 6)
        tabs.addv(tabErrors, weight = 1f, w = 0)
        root.addv(tabs, t = 10, b = 8)

        body = android.widget.FrameLayout(act)
        root.addv(body, h = 0, weight = 1f, b = 8)
        selectTab(tab)
        refresh()
        return root
    }

    private fun selectTab(i: Int) {
        tab = i
        val on = { v: TextView, active: Boolean ->
            v.setTextColor(if (active) C.BG else C.TEXT)
            v.background = rounded(if (active) C.GOLD else C.SURFACE2, act.dp(8))
        }
        on(tabFiles, i == 0)
        on(tabConsole, i == 1)
        on(tabErrors, i == 2)
        body.removeAllViews()
        shownConsoleVersion = -1
        shownErrorsVersion = -1
        filesSig = ""
        when (i) {
            0 -> body.addView(buildFiles(), android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            1 -> body.addView(buildLog(false), android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            else -> body.addView(buildLog(true), android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        }
        refresh()
    }

    // ---- actions ------------------------------------------------------
    private fun start() {
        val p = portInput.text.toString().toIntOrNull()
        if (p == null || p < 1024 || p > 65535) {
            act.toast("Port must be between 1024 and 65535")
            return
        }
        s.port = p
        Sessions.save()
        Sessions.start(s)
        selectTab(1)
    }

    private fun chooseEntry() {
        val files = ProjectUtil.listFiles(s.dir(act)).filter {
            it.endsWith(".py") || it.endsWith(".js") || it.endsWith(".mjs")
        }
        val items = ArrayList<String>()
        items.add("(none) serve the folder as a static website")
        items.addAll(files)
        act.choose("File to run", items) { idx ->
            if (idx == 0) {
                s.entry = ""
                s.runtime = RuntimeKind.PYTHON
            } else {
                s.entry = files[idx - 1]
                s.runtime = if (s.entry.endsWith(".py")) RuntimeKind.PYTHON else RuntimeKind.NODE
            }
            Sessions.save()
            refresh()
        }
    }

    // ---- files tab ----------------------------------------------------
    private fun buildFiles(): View {
        val col = act.vbox()
        val bar = act.hbox()
        bar.addv(act.btn("+ New file", primary = true) { newFile() }, w = WRAP, r = 8)
        bar.addv(act.btn("Import") { import() }, w = WRAP)
        col.addv(bar, b = 8)
        val sv = ScrollView(act)
        val list = act.vbox()
        filesView = list
        sv.addView(list)
        col.addv(sv, h = 0, weight = 1f)
        return col
    }

    private fun import() {
        act.pickFiles { uris ->
            act.toast("Importing…")
            Thread {
                val r = ProjectImporter.import(act, uris, s)
                act.runOnUiThread {
                    if (r.message != null) act.alert("Some files could not be imported", r.message)
                    act.toast("Imported ${r.files} file(s)")
                    filesSig = ""
                    refresh()
                }
            }.start()
        }
    }

    private fun newFile() {
        act.promptText("New file", "e.g. app.py or templates/index.html", "", "Create") { raw ->
            val err = SafePath.validateRelative(raw)
            if (err != null) {
                act.alert("Invalid file name", err)
                return@promptText
            }
            val rel = SafePath.normalize(raw)
            val f = SafePath.resolve(s.dir(act), rel)
            if (f == null) {
                act.alert("Invalid file name", "Path is outside the project")
                return@promptText
            }
            if (f.exists()) {
                act.alert("Already exists", rel)
                return@promptText
            }
            val templates = listOf("Empty file", "Flask starter (Python)", "HTML page")
            act.choose("Start from", templates) { which ->
                try {
                    f.parentFile?.mkdirs()
                    f.writeText(
                        when (which) {
                            1 -> FLASK_STARTER
                            2 -> HTML_STARTER
                            else -> ""
                        }
                    )
                    Sessions.redetect(s)
                    filesSig = ""
                    act.show(EditorScreen(s, rel))
                } catch (e: Exception) {
                    act.alert("Cannot create file", e.message ?: "error")
                }
            }
        }
    }

    private fun refreshFiles() {
        val v = filesView ?: return
        val root = s.dir(act)
        val names = ProjectUtil.listFiles(root)
        val sig = names.joinToString("|") { it + File(root, it).length() + File(root, it).lastModified() }
        if (sig == filesSig) return
        filesSig = sig
        v.removeAllViews()
        if (names.isEmpty()) {
            v.addv(act.label("No files. Use “+ New file” or “Import”.", 13f, C.MUTED), t = 8)
            return
        }
        for (rel in names) {
            val f = File(root, rel)
            val row = act.hbox()
            row.background = rounded(C.SURFACE, act.dp(8))
            row.setPadding(act.dp(12), act.dp(8), act.dp(8), act.dp(8))
            val info = act.vbox()
            val isEntry = rel == s.entry
            info.addv(act.label(rel + if (isEntry) "  ★" else "", 14f, if (isEntry) C.GOLD else C.TEXT, mono = true))
            info.addv(act.label(formatBytes(f.length()), 11f, C.MUTED))
            row.addv(info, weight = 1f, w = 0)
            row.addv(act.btn("Edit") { act.show(EditorScreen(s, rel)) }, w = WRAP, r = 6)
            row.addv(act.btn("⋮") { fileMenu(rel) }, w = WRAP)
            v.addv(row, b = 6)
        }
    }

    private fun fileMenu(rel: String) {
        act.choose(rel, listOf("Rename", "Delete", "Set as file to run")) { i ->
            when (i) {
                0 -> act.promptText("Rename", "new path", rel, "Rename") { raw ->
                    val err = SafePath.validateRelative(raw)
                    val from = SafePath.resolve(s.dir(act), rel)
                    val to = SafePath.resolve(s.dir(act), SafePath.normalize(raw))
                    if (err != null || from == null || to == null) {
                        act.alert("Cannot rename", err ?: "Invalid path")
                    } else if (to.exists()) {
                        act.alert("Cannot rename", "Target already exists")
                    } else {
                        to.parentFile?.mkdirs()
                        if (!from.renameTo(to)) act.alert("Cannot rename", "The file could not be renamed")
                        if (s.entry == rel) s.entry = SafePath.normalize(raw)
                        Sessions.save()
                        filesSig = ""
                    }
                }
                1 -> act.confirm("Delete file", "Delete $rel permanently?", "Delete") {
                    SafePath.resolve(s.dir(act), rel)?.delete()
                    if (s.entry == rel) {
                        s.entry = ""
                        Sessions.save()
                    }
                    filesSig = ""
                }
                2 -> {
                    s.entry = rel
                    s.runtime = if (rel.endsWith(".js") || rel.endsWith(".mjs")) RuntimeKind.NODE else RuntimeKind.PYTHON
                    Sessions.save()
                    filesSig = ""
                }
            }
        }
    }

    // ---- console / error tabs -----------------------------------------
    private fun buildLog(errorsOnly: Boolean): View {
        val col = act.vbox()
        val bar = act.hbox()
        bar.addv(act.btn("Clear") { s.logs.clear() }, w = WRAP, r = 8)
        bar.addv(act.btn("Copy") { act.copyToClipboard("log", s.logs.snapshot(errorsOnly).joinToString("\n") { it.text }) }, w = WRAP)
        col.addv(bar, b = 8)
        val sv = ScrollView(act)
        sv.setBackgroundColor(C.CODE_BG)
        val tv = act.label("", 12f, C.TEXT, mono = true)
        tv.setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
        tv.setTextIsSelectable(true)
        sv.addView(tv)
        col.addv(sv, h = 0, weight = 1f)
        if (errorsOnly) {
            errorsScroll = sv
            errorsText = tv
        } else {
            consoleScroll = sv
            consoleText = tv
        }
        return col
    }

    private fun updateLog(sv: ScrollView?, tv: TextView?, errorsOnly: Boolean, buf: LogBuffer) {
        if (sv == null || tv == null) return
        val shown = if (errorsOnly) shownErrorsVersion else shownConsoleVersion
        if (shown == buf.version) return
        if (errorsOnly) shownErrorsVersion = buf.version else shownConsoleVersion = buf.version
        val child = sv.getChildAt(0)
        val atBottom = child == null || child.height - (sv.scrollY + sv.height) < act.dp(80)
        val lines = buf.snapshot(errorsOnly)
        if (lines.isEmpty()) {
            tv.text = if (errorsOnly) "No errors." else "Console is empty. Press Start."
            tv.setTextColor(C.MUTED)
        } else {
            tv.setTextColor(C.TEXT)
            tv.text = renderLogs(lines)
        }
        if (atBottom) sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    override fun refresh() {
        if (!::statusView.isInitialized) return
        statusView.text = "● " + stateText(s.state).uppercase() + (s.error?.let { "  —  $it" } ?: "")
        statusView.setTextColor(stateColor(s.state))
        val running = s.state == RunState.RUNNING
        val busy = running || s.state == RunState.STARTING
        urlView.text = if (running) s.url else "http://127.0.0.1:${s.port}"
        urlView.alpha = if (running) 1f else 0.5f
        actionRow.visibility = if (running) View.VISIBLE else View.GONE
        startBtn.alpha = if (busy) 0.4f else 1f
        stopBtn.alpha = if (busy) 1f else 0.4f
        portInput.isEnabled = !busy
        entryBtn.text = "File to run:  " + (if (s.entry.isEmpty()) "(static site)" else s.entry) + "   ▾"
        when (tab) {
            0 -> if (tickCount % 2 == 0) refreshFiles()
            1 -> updateLog(consoleScroll, consoleText, false, s.logs)
            else -> updateLog(errorsScroll, errorsText, true, s.logs)
        }
        tickCount++
    }

    companion object {
        const val FLASK_STARTER = """from flask import Flask

app = Flask(__name__)


@app.route("/")
def index():
    return "<h1>Hello from WEBSITE TRANSFER & BUILD</h1>"


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=8080)
"""
        const val HTML_STARTER = """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>My page</title>
</head>
<body>
  <h1>Hello</h1>
</body>
</html>
"""
    }
}

fun android.content.Context.openInChrome(url: String) {
    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        i.setPackage("com.android.chrome")
        startActivity(i)
    } catch (e: Exception) {
        try {
            i.setPackage(null)
            startActivity(i)
        } catch (e2: Exception) {
            alert("Cannot open browser", e2.message ?: "No browser found")
        }
    }
}

// =====================================================================
// Code editor (nano style)
// =====================================================================
class EditorScreen(private val s: Session, private val rel: String) : Screen() {
    override val title: String get() = "Edit: $rel"
    private lateinit var editor: CodeEditText
    private lateinit var modified: TextView
    private var original = ""
    private var clipLine: String? = null
    private var lastQuery = ""
    private var file: File? = null

    override fun build(): View {
        val root = act.vbox()
        val f = SafePath.resolve(s.dir(act), rel)
        file = f
        val text = try {
            if (f == null || !f.isFile) throw java.io.IOException("File not found")
            if (f.length() > 1_000_000) throw java.io.IOException("File is larger than 1 MB")
            val bytes = f.readBytes()
            if (bytes.take(4096).any { it == 0.toByte() }) throw java.io.IOException("Binary file cannot be edited")
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            act.alert("Cannot open file", e.message ?: "error")
            act.goBack()
            return root
        }
        original = text

        val bar = act.hbox()
        bar.setPadding(act.dp(8), act.dp(6), act.dp(8), act.dp(6))
        modified = act.label(rel, 13f, C.MUTED, mono = true)
        bar.addv(modified, weight = 1f, w = 0)
        bar.addv(act.btn("Save", primary = true) { save() }, w = WRAP, r = 6)
        bar.addv(act.btn("Save & Run") { saveAndRun() }, w = WRAP)
        root.addv(bar)

        editor = CodeEditText(act)
        editor.setText(text)
        editor.setLanguageFor(rel)
        editor.setSelection(0)
        root.addv(editor, h = 0, weight = 1f)

        val nano = android.widget.HorizontalScrollView(act)
        nano.setBackgroundColor(C.SURFACE)
        val keys = act.hbox()
        keys.setPadding(act.dp(6), act.dp(4), act.dp(6), act.dp(4))
        fun key(k: String, name: String, action: () -> Unit) {
            val t = act.label("$k $name", 12f, C.TEXT, bold = true, mono = true)
            t.setPadding(act.dp(10), act.dp(8), act.dp(10), act.dp(8))
            t.background = rounded(C.SURFACE2, act.dp(6))
            t.setOnClickListener { action() }
            keys.addv(t, w = WRAP, r = 6)
        }
        key("^O", "Save") { save() }
        key("^X", "Exit") { exit() }
        key("^K", "Cut Line") { editor.cutLine()?.let { clipLine = it } }
        key("^U", "Paste") { clipLine?.let { editor.pasteLine(it) } }
        key("^W", "Find") { find() }
        key("^_", "Go To") { goTo() }
        key("TAB", "Indent") { editor.insertTab() }
        nano.addView(keys)
        root.addv(nano)
        return root
    }

    private fun dirty(): Boolean = ::editor.isInitialized && editor.text.toString() != original

    private fun save(): Boolean {
        val f = file ?: return false
        return try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(editor.text.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(editor.text.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            original = editor.text.toString()
            act.toast("Saved $rel")
            true
        } catch (e: Exception) {
            act.alert("Save failed", e.message ?: "error")
            false
        }
    }

    private fun saveAndRun() {
        if (!save()) return
        if (s.state == RunState.RUNNING || s.state == RunState.STARTING) {
            act.toast("Stop the server before running again")
            return
        }
        if (rel.endsWith(".py") || rel.endsWith(".js") || rel.endsWith(".mjs")) {
            s.entry = rel
            s.runtime = if (rel.endsWith(".py")) RuntimeKind.PYTHON else RuntimeKind.NODE
            Sessions.save()
        }
        Sessions.start(s)
        act.goBack()
    }

    private fun exit() {
        if (!dirty()) {
            act.goBack()
            return
        }
        act.confirm("Unsaved changes", "Save $rel before closing?", "Save") {
            if (save()) act.goBack()
        }
    }

    private fun find() {
        act.promptText("Search", "text to find", lastQuery, "Find") { q ->
            lastQuery = q
            if (!editor.findNext(q)) act.toast("Not found")
        }
    }

    private fun goTo() {
        act.promptText("Go to line", "line number", "", "Go") { n ->
            val line = n.trim().toIntOrNull()
            if (line == null || line < 1) act.toast("Enter a line number") else editor.gotoLine(line)
        }
    }

    override fun refresh() {
        if (!::editor.isInitialized) return
        modified.text = rel + if (dirty()) "  [Modified]" else ""
        modified.setTextColor(if (dirty()) C.GOLD else C.MUTED)
    }

    override fun onBack(): Boolean {
        if (dirty()) {
            exit()
            return true
        }
        return false
    }
}
