package com.exehorizon.websitetransfer.ui

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.exehorizon.websitetransfer.core.DlState
import com.exehorizon.websitetransfer.core.LocalTarget
import com.exehorizon.websitetransfer.core.Prefs
import com.exehorizon.websitetransfer.core.Provider
import com.exehorizon.websitetransfer.core.RunState
import com.exehorizon.websitetransfer.core.RuntimeId
import com.exehorizon.websitetransfer.core.Runtimes
import com.exehorizon.websitetransfer.core.SecureStore
import com.exehorizon.websitetransfer.core.Sessions
import com.exehorizon.websitetransfer.core.Tunnel
import com.exehorizon.websitetransfer.core.TunnelState
import com.exehorizon.websitetransfer.core.Tunnels
import com.exehorizon.websitetransfer.core.UrlValidator
import com.exehorizon.websitetransfer.core.Downloads
import com.exehorizon.websitetransfer.core.DnsShim

class TunnelScreen(private val prefill: String? = null) : Screen() {
    override val title = "Public URL Transfer"

    private var provider = Provider.CLOUDFLARE
    private lateinit var urlInput: EditText
    private lateinit var cfBtn: TextView
    private lateinit var ngBtn: TextView
    private lateinit var providerBox: LinearLayout
    private lateinit var message: TextView
    private lateinit var list: LinearLayout
    private var signature = ""
    private var providerSig = ""
    private val expandedLogs = HashSet<String>()
    private var pendingStart = false

    override fun build(): View {
        val scroll = ScrollView(act)
        val col = act.vbox()
        col.setPadding(act.dp(16), act.dp(16), act.dp(16), act.dp(16))

        val c1 = act.card()
        c1.addv(act.label("Enter Localhost URL", 16f, C.GOLD, bold = true), b = 6)
        urlInput = act.input("http://127.0.0.1:8080", prefill ?: Prefs.lastTunnelTarget(act), mono = true)
        c1.addv(urlInput, b = 8)
        val chips = act.hbox()
        val chipScroll = android.widget.HorizontalScrollView(act)
        for (ex in listOf("http://127.0.0.1:8080", "http://localhost:4040", "http://127.0.0.1:3000", "http://localhost:5000")) {
            val b = act.btn(ex.removePrefix("http://")) { urlInput.setText(ex) }
            b.textSize = 12f
            chips.addv(b, w = WRAP, r = 6)
        }
        chipScroll.addView(chips)
        c1.addv(chipScroll, b = 4)
        c1.addv(act.label("Only 127.0.0.1 / localhost with a port is accepted.", 11f, C.MUTED))
        col.addv(c1, b = 12)

        val c2 = act.card()
        c2.addv(act.label("Provider", 16f, C.GOLD, bold = true), b = 8)
        val row = act.hbox()
        cfBtn = act.btn("Cloudflare Tunnel") { setProvider(Provider.CLOUDFLARE) }
        ngBtn = act.btn("ngrok") { setProvider(Provider.NGROK) }
        row.addv(cfBtn, weight = 1f, w = 0, r = 8)
        row.addv(ngBtn, weight = 1f, w = 0)
        c2.addv(row, b = 10)
        providerBox = act.vbox()
        c2.addv(providerBox)
        message = act.label("", 13f, C.ERR)
        c2.addv(message, t = 8)
        c2.addv(act.btn("Start Tunnel", primary = true) { startTunnel() }, t = 10)
        col.addv(c2, b = 12)

        col.addv(act.label("Tunnels", 15f, C.TEXT, bold = true), b = 6)
        list = act.vbox()
        col.addv(list)
        scroll.addView(col)
        setProvider(provider)
        refresh()
        return scroll
    }

    private fun setProvider(p: Provider) {
        provider = p
        providerSig = ""
        fun style(b: TextView, on: Boolean) {
            b.setTextColor(if (on) C.BG else C.TEXT)
            b.background = rounded(if (on) C.GOLD else C.SURFACE2, act.dp(8))
        }
        style(cfBtn, p == Provider.CLOUDFLARE)
        style(ngBtn, p == Provider.NGROK)
        refresh()
    }

    private fun runtimeId(): RuntimeId = if (provider == Provider.CLOUDFLARE) RuntimeId.CLOUDFLARED else RuntimeId.NGROK

    // ---- provider panel (binary status, token) ------------------------
    private fun refreshProviderBox() {
        val id = runtimeId()
        val st = Runtimes.status(act, id)
        val dl = Downloads.active().firstOrNull { it.title == id.title }
        val hasToken = SecureStore.has(act, "ngrok_token")
        val sig = "${provider}|${st.installed}|${st.version}|${dl != null}|$hasToken"
        if (dl != null) {
            updateProgress(dl.bytes, dl.total, dl.percent, dl.attempt)
        }
        if (sig == providerSig) return
        providerSig = sig
        progressView = null
        providerBox.removeAllViews()
        if (dl != null) {
            providerBox.addv(act.label("Downloading ${id.title} (ARM64)…", 13f, C.WARN), b = 6)
            val pb = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
            pb.max = 100
            providerBox.addv(pb, h = act.dp(8))
            val tv = act.label("", 12f, C.MUTED)
            providerBox.addv(tv, t = 4)
            progressView = Pair(pb, tv)
            providerBox.addv(act.btn("Cancel download", danger = true) { Downloads.cancel(dl) }, w = WRAP, t = 8)
        } else if (st.installed) {
            providerBox.addv(
                act.label("✔ ${id.title} installed${st.version?.let { " — $it" } ?: ""} (${formatBytes(st.sizeBytes)})", 13f, C.OK)
            )
        } else {
            providerBox.addv(
                act.label("${id.title} is not installed. It will be downloaded automatically (ARM64) the first time you start a tunnel.", 13f, C.MUTED)
            )
        }
        if (provider == Provider.NGROK) {
            providerBox.addv(
                act.label(if (hasToken) "Auth token saved (encrypted with Android Keystore)." else "An ngrok auth token is required.", 12f, if (hasToken) C.OK else C.WARN),
                t = 10, b = 6
            )
            val tok = act.input(if (hasToken) "Replace auth token" else "ngrok auth token", password = true, mono = true)
            providerBox.addv(tok, b = 6)
            val r = act.hbox()
            r.addv(act.btn("Save token") {
                val v = tok.text.toString().trim()
                if (!Tunnels.isValidNgrokToken(v)) {
                    act.alert("Invalid token", "An ngrok token is 20+ characters of letters, digits, _ and -.")
                } else {
                    SecureStore.put(act, "ngrok_token", v)
                    tok.setText("")
                    act.toast("Token saved")
                    providerSig = ""
                }
            }, w = WRAP, r = 8)
            if (hasToken) r.addv(act.btn("Delete token", danger = true) {
                SecureStore.remove(act, "ngrok_token")
                providerSig = ""
            }, w = WRAP)
            providerBox.addv(r)
        }
    }

    private var progressView: Pair<ProgressBar, TextView>? = null

    private fun updateProgress(bytes: Long, total: Long, percent: Int, attempt: Int) {
        val pv = progressView ?: return
        if (percent >= 0) pv.first.progress = percent
        pv.second.text = if (total > 0) "${formatBytes(bytes)} / ${formatBytes(total)} ($percent%)  attempt $attempt/3"
        else "${formatBytes(bytes)} downloaded  attempt $attempt/3"
    }

    // ---- start --------------------------------------------------------
    private fun startTunnel() {
        message.text = ""
        message.setTextColor(C.ERR)
        val res = UrlValidator.validate(urlInput.text.toString())
        val target = res.target
        if (target == null) {
            message.text = res.error ?: "Invalid URL"
            return
        }
        Prefs.setLastTunnelTarget(act, target.url())
        if (provider == Provider.NGROK && !SecureStore.has(act, "ngrok_token")) {
            message.text = "Save your ngrok auth token first."
            return
        }
        val id = runtimeId()
        if (Runtimes.binary(act, id) != null) {
            launch(target)
            return
        }
        if (Downloads.hasActive(id.title) || pendingStart) {
            message.text = "Download already in progress"
            return
        }
        pendingStart = true
        message.setTextColor(C.WARN)
        message.text = "Downloading ${id.title}…"
        Runtimes.install(act, id) { rec ->
            act.runOnUiThread {
                pendingStart = false
                providerSig = ""
                if (rec.state == DlState.DONE) {
                    message.text = ""
                    launch(target)
                } else {
                    message.setTextColor(C.ERR)
                    message.text = "Download/setup failed: ${rec.error ?: "unknown error"}\nTap Start Tunnel to retry."
                }
            }
        }
    }

    private fun launch(target: LocalTarget) {
        message.setTextColor(C.WARN)
        message.text = "Starting tunnel…"
        val p = provider
        Thread {
            val (t, err) = Tunnels.start(act, p, target)
            act.runOnUiThread {
                if (err != null) {
                    message.setTextColor(C.ERR)
                    message.text = err
                } else {
                    message.text = ""
                }
                Sessions.notifyChange()
            }
        }.start()
    }

    // ---- tunnel list --------------------------------------------------
    override fun refresh() {
        if (!::providerBox.isInitialized) return
        refreshProviderBox()
        val sig = Tunnels.list.joinToString("|") { it.id + it.state + (it.publicUrl ?: "") + (it.error ?: "") } + expandedLogs.joinToString(",")
        if (sig != signature) {
            signature = sig
            list.removeAllViews()
            if (Tunnels.list.isEmpty()) {
                list.addv(act.label("No tunnels yet.", 13f, C.MUTED))
            }
            for (t in Tunnels.list.reversed()) list.addv(tunnelCard(t), b = 8)
        }
        // live log of expanded tunnels
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i)
            val t = v.tag as? Tunnel ?: continue
            val logView = v.findViewWithTag<TextView>("log")
            if (logView != null && t.id in expandedLogs) logView.text = renderLogs(t.logs.snapshot(), 80)
        }
    }

    private fun tunnelCard(t: Tunnel): View {
        val c = act.card()
        c.tag = t
        val (stateText, color) = when (t.state) {
            TunnelState.STARTING -> Pair("starting…", C.WARN)
            TunnelState.CONNECTING -> Pair("URL created, connecting…", C.WARN)
            TunnelState.CONNECTED -> Pair("connected", C.OK)
            TunnelState.STOPPED -> Pair("stopped", C.MUTED)
            TunnelState.ERROR -> Pair("error", C.ERR)
        }
        c.addv(act.label("${t.provider.title}  →  ${t.target.url()}", 13f, C.TEXT, bold = true))
        c.addv(act.label("● $stateText", 12f, color), t = 2, b = 6)
        val url = t.publicUrl
        if (url != null) {
            val u = act.label(url, 15f, C.GOLD, mono = true)
            u.setTextIsSelectable(true)
            c.addv(u, b = 8)
        }
        if (t.error != null) c.addv(act.label(t.error!!, 12f, C.ERR), b = 8)
        val r = act.hbox()
        val scroll = android.widget.HorizontalScrollView(act)
        if (url != null && t.isActive) {
            r.addv(act.btn("Copy URL") { act.copyToClipboard("public url", url) }, w = WRAP, r = 6)
            r.addv(act.btn("Open in Chrome") { act.openInChrome(url) }, w = WRAP, r = 6)
        }
        if (t.isActive) r.addv(act.btn("Stop Tunnel", danger = true) { Tunnels.stop(t); Sessions.notifyChange() }, w = WRAP, r = 6)
        else r.addv(act.btn("Remove") { Tunnels.remove(t) }, w = WRAP, r = 6)
        r.addv(act.btn(if (t.id in expandedLogs) "Hide log" else "Log") {
            if (t.id in expandedLogs) expandedLogs.remove(t.id) else expandedLogs.add(t.id)
            signature = ""
        }, w = WRAP)
        scroll.addView(r)
        c.addv(scroll)
        if (t.id in expandedLogs) {
            val lv = act.label("", 11f, C.MUTED, mono = true)
            lv.tag = "log"
            lv.setTextIsSelectable(true)
            lv.background = rounded(C.CODE_BG, act.dp(6))
            lv.setPadding(act.dp(8), act.dp(6), act.dp(8), act.dp(6))
            c.addv(lv, t = 8)
            if (t.provider == Provider.CLOUDFLARE && !DnsShim.running && t.isActive) {
                c.addv(act.label("Note: local DNS forwarder (127.0.0.1:53) is not active: ${DnsShim.lastError ?: "-"}", 11f, C.WARN), t = 6)
            }
        }
        return c
    }
}
