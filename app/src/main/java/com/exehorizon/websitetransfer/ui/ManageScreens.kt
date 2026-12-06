package com.exehorizon.websitetransfer.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.exehorizon.websitetransfer.core.AccountStore
import com.exehorizon.websitetransfer.core.DlState
import com.exehorizon.websitetransfer.core.DownloadRecord
import com.exehorizon.websitetransfer.core.Downloads
import com.exehorizon.websitetransfer.core.Prefs
import com.exehorizon.websitetransfer.core.PythonBridge
import com.exehorizon.websitetransfer.core.RunState
import com.exehorizon.websitetransfer.core.RuntimeId
import com.exehorizon.websitetransfer.core.Runtimes
import com.exehorizon.websitetransfer.core.SecureStore
import com.exehorizon.websitetransfer.core.Sessions
import com.exehorizon.websitetransfer.core.Tunnels
import com.exehorizon.websitetransfer.core.UrlValidator

// =====================================================================
// Sessions
// =====================================================================
class SessionsScreen : Screen() {
    override val title = "Sessions"
    private lateinit var list: LinearLayout
    private var sig = ""

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))
        col.addv(act.btn("+ Create Session", primary = true) {
            act.promptText("Session name", "e.g. Flask Server", "Session ${Sessions.list.size + 1}", "Create") { n ->
                val s = Sessions.create(n)
                act.openProject(s)
            }
        }, w = WRAP, b = 12)
        col.addv(
            act.label("Each session has its own project folder, port, console and process. Servers keep running while you work in another session.", 12f, C.MUTED),
            b = 12
        )
        list = act.vbox()
        col.addv(list)
        scroll.addView(col)
        refresh()
        return scroll
    }

    override fun refresh() {
        val s = Sessions.list.joinToString("|") { it.id + it.name + it.state + it.port + it.entry } + Sessions.currentId + Tunnels.activeCount()
        if (s == sig) return
        sig = s
        list.removeAllViews()
        if (Sessions.list.isEmpty()) {
            list.addv(act.label("No sessions. Create one to get started.", 13f, C.MUTED))
            return
        }
        for (x in Sessions.list) {
            val c = act.card()
            val isCurrent = x.id == Sessions.currentId
            c.addv(act.label((if (isCurrent) "● " else "") + x.name, 16f, if (isCurrent) C.GOLD else C.TEXT, bold = true))
            c.addv(
                act.label(
                    "${x.runtime.name.lowercase()} · port ${x.port} · ${if (x.entry.isEmpty()) "static" else x.entry}",
                    12f, C.MUTED
                ), t = 2
            )
            c.addv(act.label("● " + stateText(x.state) + (x.error?.let { " — $it" } ?: ""), 12f, stateColor(x.state)), t = 2, b = 8)
            val r1 = act.hbox()
            r1.addv(act.btn("Switch / Open", primary = true) { act.openProject(x) }, w = WRAP, r = 6)
            val running = x.state == RunState.RUNNING || x.state == RunState.STARTING
            if (running) r1.addv(act.btn("Stop", danger = true) { Sessions.stop(x) }, w = WRAP)
            else r1.addv(act.btn("Start") { Sessions.start(x) }, w = WRAP)
            c.addv(r1, b = 6)
            val r2 = act.hbox()
            r2.addv(act.btn("Rename") {
                act.promptText("Rename session", "name", x.name, "Rename") { n ->
                    Sessions.rename(x, n)
                    sig = ""
                }
            }, w = WRAP, r = 6)
            r2.addv(act.btn("Close", danger = true) {
                act.confirm(
                    "Close session",
                    "Stops the process and permanently deletes the project files of “${x.name}”.",
                    "Close & delete"
                ) { Sessions.close(x); sig = "" }
            }, w = WRAP)
            c.addv(r2)
            list.addv(c, b = 10)
        }
    }
}

// =====================================================================
// Runtime Manager
// =====================================================================
class RuntimeScreen : Screen() {
    override val title = "Runtime Manager"
    private lateinit var col: LinearLayout
    private var sig = ""
    private val bars = HashMap<String, Pair<ProgressBar, TextView>>()
    private lateinit var nodeUrl: android.widget.EditText

    override fun build(): View {
        val scroll = ScrollView(act)
        col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))
        scroll.addView(col)
        refresh()
        return scroll
    }

    override fun refresh() {
        val active = Downloads.active()
        val statuses = RuntimeId.values().map { Runtimes.status(act, it) }
        val last = RuntimeId.values().joinToString { id -> Downloads.records.lastOrNull { it.title == id.title }?.let { it.state.name + (it.error ?: "") } ?: "-" }
        val s = "${PythonBridge.status}|${active.size}|" + statuses.joinToString { "${it.installed}${it.version}" } + "|$last"
        if (s != sig) {
            sig = s
            rebuild()
        }
        for (rec in active) {
            val b = bars[rec.title] ?: continue
            if (rec.percent >= 0) b.first.progress = rec.percent
            b.second.text = (if (rec.total > 0) "${formatBytes(rec.bytes)} / ${formatBytes(rec.total)} (${rec.percent}%)" else formatBytes(rec.bytes)) +
                "  attempt ${rec.attempt}/3"
        }
    }

    private fun rebuild() {
        bars.clear()
        col.removeAllViews()
        // Python + Flask (bundled)
        val py = act.card()
        py.addv(act.label("Python + Flask  (bundled in the APK)", 15f, C.GOLD, bold = true), b = 4)
        if (PythonBridge.ready) {
            py.addv(act.label("✔ Ready — Python ${PythonBridge.pythonVersion}", 13f, C.OK))
            py.addv(act.label(PythonBridge.packages.entries.joinToString("\n") { "${it.key} ${it.value}" }, 12f, C.MUTED, mono = true), t = 6)
            py.addv(act.label("Extracted from the APK on first launch. Only these pure-Python packages are available to your projects.", 11f, C.MUTED), t = 6)
        } else {
            py.addv(act.label(PythonBridge.status, 13f, if (PythonBridge.error != null) C.ERR else C.WARN))
        }
        col.addv(py, b = 12)

        for (id in RuntimeId.values()) col.addv(runtimeCard(id), b = 12)
    }

    private fun runtimeCard(id: RuntimeId): View {
        val st = Runtimes.status(act, id)
        val dl = Downloads.active().firstOrNull { it.title == id.title }
        val lastRec = Downloads.records.lastOrNull { it.title == id.title }
        val c = act.card()
        c.addv(act.label(id.title, 15f, C.GOLD, bold = true), b = 4)
        when {
            dl != null -> {
                c.addv(act.label("Downloading…", 13f, C.WARN))
                val pb = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
                pb.max = 100
                c.addv(pb, h = act.dp(8), t = 6)
                val tv = act.label("", 12f, C.MUTED)
                c.addv(tv, t = 4)
                bars[id.title] = Pair(pb, tv)
                c.addv(act.btn("Cancel", danger = true) { Downloads.cancel(dl) }, w = WRAP, t = 8)
                return c
            }
            st.installed -> c.addv(
                act.label("✔ Installed${st.version?.let { " — $it" } ?: ""}  ·  ${formatBytes(st.sizeBytes)}", 13f, C.OK)
            )
            else -> c.addv(act.label("Not installed (downloaded only when needed — saves storage).", 13f, C.MUTED))
        }
        if (id == RuntimeId.NODE) {
            c.addv(
                act.label(
                    "Node.js needs a build for Android/Linux ARM64. Paste an https:// link to a .tar.gz, .zip or raw executable that contains bin/node.",
                    11f, C.MUTED
                ), t = 6, b = 6
            )
            nodeUrl = act.input("https://…/node-android-arm64.tar.gz", Prefs.nodeUrl(act), mono = true)
            c.addv(nodeUrl, b = 8)
        }
        if (lastRec != null && lastRec.state == DlState.FAILED) {
            c.addv(act.label("Last attempt failed: ${lastRec.error}", 12f, C.ERR), t = 6, b = 6)
        }
        val r = act.hbox()
        r.addv(act.btn(if (st.installed) "Re-download" else if (lastRec?.state == DlState.FAILED) "Retry" else "Download", primary = !st.installed) {
            val url = if (id == RuntimeId.NODE) nodeUrl.text.toString().trim() else null
            if (id == RuntimeId.NODE) Prefs.setNodeUrl(act, url ?: "")
            Runtimes.install(act, id, url) { act.runOnUiThread { sig = "" } }
            sig = ""
        }, w = WRAP, r = 8)
        if (st.installed) r.addv(act.btn("Remove", danger = true) {
            act.confirm("Remove ${id.title}", "Delete the downloaded files?", "Remove") {
                Runtimes.remove(act, id)
                sig = ""
            }
        }, w = WRAP)
        c.addv(r, t = 6)
        return c
    }
}

// =====================================================================
// Download Manager
// =====================================================================
class DownloadsScreen : Screen() {
    override val title = "Download Manager"
    private lateinit var summary: TextView
    private lateinit var list: LinearLayout
    private var sig = ""

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))
        val c = act.card()
        c.addv(act.label("Storage", 15f, C.GOLD, bold = true), b = 4)
        summary = act.label("", 13f, C.MUTED)
        c.addv(summary, b = 8)
        c.addv(act.btn("Clear download cache") {
            val n = Runtimes.clearCache(act)
            act.toast("Freed ${formatBytes(n)}")
        }, w = WRAP)
        col.addv(c, b = 12)
        col.addv(act.label("Downloads", 15f, C.TEXT, bold = true), b = 6)
        list = act.vbox()
        col.addv(list)
        scroll.addView(col)
        refresh()
        return scroll
    }

    override fun refresh() {
        var total = 0L
        for (id in RuntimeId.values()) total += Runtimes.status(act, id).sizeBytes
        summary.text = "Installed runtimes: ${formatBytes(total)}\nDownload cache (partial files): ${formatBytes(Runtimes.cacheSize(act))}\n" +
            "A runtime that is already installed is never downloaded again unless you press Re-download."
        val s = Downloads.records.joinToString("|") { "${it.id}${it.state}${it.bytes / 65536}${it.attempt}" }
        if (s == sig) return
        sig = s
        list.removeAllViews()
        if (Downloads.records.isEmpty()) {
            list.addv(act.label("No downloads yet.", 13f, C.MUTED))
            return
        }
        for (rec in Downloads.records.reversed()) list.addv(item(rec), b = 8)
    }

    private fun item(rec: DownloadRecord): View {
        val c = act.card()
        c.addv(act.label(rec.title, 14f, C.TEXT, bold = true))
        c.addv(act.label(rec.url, 11f, C.MUTED, mono = true), t = 2)
        val (txt, color) = when (rec.state) {
            DlState.QUEUED -> Pair("queued", C.WARN)
            DlState.RUNNING -> Pair("downloading ${if (rec.percent >= 0) "${rec.percent}%" else formatBytes(rec.bytes)} · attempt ${rec.attempt}/3", C.WARN)
            DlState.DONE -> Pair("done · ${formatBytes(rec.bytes)}", C.OK)
            DlState.FAILED -> Pair("failed: ${rec.error}", C.ERR)
            DlState.CANCELLED -> Pair("cancelled", C.MUTED)
        }
        c.addv(act.label(txt, 12f, color), t = 4)
        return c
    }
}

// =====================================================================
// Settings
// =====================================================================
class SettingsScreen : Screen() {
    override val title = "Settings"

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))

        val acc = act.card()
        acc.addv(act.label("Account — ${AccountStore.username(act)}", 15f, C.GOLD, bold = true), b = 8)
        val old = act.input("Current password", password = true)
        val n1 = act.input("New password (min 8 characters)", password = true)
        val n2 = act.input("Confirm new password", password = true)
        val msg = act.label("", 12f, C.ERR)
        acc.addv(old, b = 6); acc.addv(n1, b = 6); acc.addv(n2, b = 6); acc.addv(msg, b = 6)
        val row = act.hbox()
        row.addv(act.btn("Change password", primary = true) {
            val err = AccountStore.changePassword(act, old.text.toString(), n1.text.toString(), n2.text.toString())
            if (err == null) {
                msg.setTextColor(C.OK); msg.text = "Password changed"
                old.setText(""); n1.setText(""); n2.setText("")
            } else {
                msg.setTextColor(C.ERR); msg.text = err
            }
        }, w = WRAP, r = 8)
        row.addv(act.btn("Logout") { act.logout() }, w = WRAP)
        acc.addv(row)
        col.addv(acc, b = 12)

        val run = act.card()
        run.addv(act.label("Runtime", 15f, C.GOLD, bold = true), b = 8)
        run.addv(act.label("Default port for new sessions", 12f, C.MUTED), b = 4)
        val port = act.input("8080", Prefs.defaultPort(act).toString(), numeric = true, mono = true)
        run.addv(port, b = 6)
        run.addv(act.btn("Save default port") {
            val p = port.text.toString().toIntOrNull()
            if (p == null || p < 1024 || p > 65535) act.toast("Port must be 1024-65535") else {
                Prefs.setDefaultPort(act, p); act.toast("Saved")
            }
        }, w = WRAP, b = 10)
        val awake = CheckBox(act)
        awake.text = "Hold a CPU wake-lock while servers or tunnels are running"
        awake.setTextColor(C.TEXT)
        awake.isChecked = Prefs.keepAwake(act)
        awake.setOnCheckedChangeListener { _, v -> Prefs.setKeepAwake(act, v) }
        run.addv(awake, b = 8)
        run.addv(act.label("Android may stop background apps to save battery. Exempt this app so servers and tunnels keep running with the screen off.", 12f, C.MUTED), b = 6)
        run.addv(act.btn("Battery optimization settings") {
            try {
                val pm = act.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
                if (pm.isIgnoringBatteryOptimizations(act.packageName)) act.toast("Already unrestricted")
                act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                act.alert("Cannot open settings", e.message ?: "error")
            }
        }, w = WRAP)
        col.addv(run, b = 12)

        val data = act.card()
        data.addv(act.label("Data", 15f, C.GOLD, bold = true), b = 8)
        data.addv(act.btn("Clear all logs") {
            Sessions.list.forEach { it.logs.clear() }
            Tunnels.list.forEach { it.logs.clear() }
            act.toast("Logs cleared")
        }, w = WRAP, b = 8)
        data.addv(act.btn("Stop everything", danger = true) { Sessions.stopAll(); act.toast("Stopping…") }, w = WRAP)
        col.addv(data)
        scroll.addView(col)
        return scroll
    }
}

// =====================================================================
// About
// =====================================================================
class AboutScreen : Screen() {
    override val title = "About"

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))
        val c = act.card()
        c.addv(act.label("WEBSITE TRANSFER & BUILD", 20f, C.GOLD, bold = true), b = 4)
        c.addv(act.label("Developer: EXE Horizon", 14f, C.TEXT), b = 2)
        c.addv(act.label("Version ${versionName()}  ·  Android ARM64 (arm64-v8a)", 13f, C.MUTED), b = 12)
        c.addv(
            act.label(
                "Build and run Python / Flask / static websites on your phone and publish a localhost port " +
                    "through a Cloudflare Tunnel or ngrok.",
                13f, C.TEXT
            ), b = 12
        )
        c.addv(act.label("Open-source components", 14f, C.GOLD, bold = true), b = 4)
        c.addv(
            act.label(
                "• Chaquopy (MIT) — embedded CPython\n• Flask, Werkzeug, Jinja2 (BSD-3)\n• requests (Apache-2.0)\n" +
                    "• cloudflared (Apache-2.0) — downloaded on demand\n• ngrok agent — downloaded on demand, subject to ngrok's terms",
                12f, C.MUTED
            )
        )
        col.addv(c)
        scroll.addView(col)
        return scroll
    }

    private fun versionName(): String = try {
        act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "1.0.0"
    } catch (e: Exception) {
        "1.0.0"
    }
}
