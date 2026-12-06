package com.exehorizon.websitetransfer.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.drawerlayout.widget.DrawerLayout
import com.exehorizon.websitetransfer.core.AccountStore
import com.exehorizon.websitetransfer.core.Session
import com.exehorizon.websitetransfer.core.Sessions

class MainActivity : Activity() {
    private lateinit var drawer: DrawerLayout
    private lateinit var content: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var sideSession: TextView
    private val stack = ArrayList<Screen>()
    private var current: Screen? = null
    private var loggedIn = false
    private val handler = Handler(Looper.getMainLooper())
    private var pickCallback: ((List<Uri>) -> Unit)? = null

    private val ticker = object : Runnable {
        override fun run() {
            try {
                current?.refresh()
                if (loggedIn) updateSideSession()
            } catch (e: Exception) {
                // a screen that is being rebuilt can throw once; the next tick recovers
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (loggedIn) showShell() else showAuth()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ---- authentication ------------------------------------------------
    private fun showAuth() {
        loggedIn = false
        current = null
        stack.clear()
        val first = !AccountStore.exists(this)
        val root = FrameLayout(this)
        root.setBackgroundColor(C.BG)
        val scroll = ScrollView(this)
        val col = vbox()
        col.setPadding(dp(24), dp(48), dp(24), dp(24))
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.addv(label("WEBSITE TRANSFER & BUILD", 22f, C.GOLD, bold = true).also { it.gravity = Gravity.CENTER })
        col.addv(label("Developer: EXE Horizon", 13f, C.MUTED).also { it.gravity = Gravity.CENTER }, t = 4, b = 28)

        val card = card()
        card.addv(label(if (first) "Create your account" else "Login", 18f, C.TEXT, bold = true), b = 4)
        card.addv(
            label(
                if (first) "The account is stored only on this device. The password is saved as a salted hash."
                else "Welcome back, ${AccountStore.username(this)}.",
                12f, C.MUTED
            ), b = 12
        )
        val user = input("Username", if (first) "" else AccountStore.username(this))
        val pass = input("Password", password = true)
        val confirm = input("Confirm Password", password = true)
        val error = label("", 13f, C.ERR)
        card.addv(user, b = 8)
        card.addv(pass, b = 8)
        if (first) card.addv(confirm, b = 8)
        card.addv(error, b = 8)
        val go = btn(if (first) "Create Account" else "Login", primary = true) {
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            val err = if (first) AccountStore.create(this, u, p, confirm.text.toString()) else AccountStore.login(this, u, p)
            if (err != null) {
                error.text = err
            } else {
                pass.setText("")
                confirm.setText("")
                showShell()
            }
        }
        card.addv(go)
        col.addv(card)
        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
    }

    fun logout() {
        showAuth()
    }

    // ---- shell ---------------------------------------------------------
    private fun showShell() {
        loggedIn = true
        drawer = DrawerLayout(this)
        drawer.setBackgroundColor(C.BG)

        val main = vbox()
        val bar = hbox()
        bar.setBackgroundColor(C.SURFACE)
        bar.setPadding(dp(8), dp(6), dp(12), dp(6))
        bar.addv(btn("☰") { drawer.openDrawer(Gravity.START) }.also { it.textSize = 20f }, w = WRAP)
        titleView = label("Dashboard", 17f, C.GOLD, bold = true)
        bar.addv(titleView, weight = 1f, l = 10, w = 0)
        main.addv(bar)
        content = FrameLayout(this)
        main.addv(content, h = 0, weight = 1f)
        drawer.addView(main, DrawerLayout.LayoutParams(MATCH, MATCH))

        val side = vbox()
        side.setBackgroundColor(C.SURFACE)
        side.setPadding(dp(16), dp(32), dp(16), dp(16))
        side.addv(label("WEBSITE TRANSFER\n& BUILD", 17f, C.GOLD, bold = true))
        side.addv(label("by EXE Horizon", 12f, C.MUTED), t = 2, b = 4)
        sideSession = label("", 12f, C.MUTED)
        side.addv(sideSession, b = 14)
        fun item(name: String, make: () -> Screen) {
            val b = btn(name) {
                drawer.closeDrawers()
                show(make(), push = false)
            }
            b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            side.addv(b, b = 6)
        }
        item("Dashboard") { DashboardScreen() }
        item("Sessions") { SessionsScreen() }
        item("Runtime Manager") { RuntimeScreen() }
        item("Download Manager") { DownloadsScreen() }
        item("Settings") { SettingsScreen() }
        item("About") { AboutScreen() }
        val sideParams = DrawerLayout.LayoutParams(dp(270), MATCH)
        sideParams.gravity = Gravity.START
        drawer.addView(side, sideParams)

        setContentView(drawer)
        show(DashboardScreen(), push = false)
    }

    private fun updateSideSession() {
        val s = Sessions.current
        sideSession.text = if (s == null) "No active session" else "Session: ${s.name}"
    }

    fun show(screen: Screen, push: Boolean = true) {
        val cur = current
        if (push && cur != null) stack.add(cur) else if (!push) stack.clear()
        display(screen)
    }

    private fun display(screen: Screen) {
        screen.act = this
        current = screen
        titleView.text = screen.title
        content.removeAllViews()
        content.addView(screen.build(), FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun openProject(s: Session) {
        Sessions.select(s)
        show(ProjectScreen(s))
    }

    override fun onBackPressed() {
        if (loggedIn && drawer.isDrawerOpen(Gravity.START)) {
            drawer.closeDrawers()
            return
        }
        if (current?.onBack() == true) return
        if (stack.isNotEmpty()) {
            display(stack.removeAt(stack.size - 1))
            return
        }
        super.onBackPressed()
    }

    /** Called by screens that were pushed (e.g. the editor) to return to the previous one. */
    fun goBack() {
        if (stack.isNotEmpty()) display(stack.removeAt(stack.size - 1)) else show(DashboardScreen(), push = false)
    }

    // ---- file picker ---------------------------------------------------
    fun pickFiles(cb: (List<Uri>) -> Unit) {
        pickCallback = cb
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            startActivityForResult(i, REQ_PICK)
        } catch (e: Exception) {
            toast("No file picker available: ${e.message}")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        } else if (data.data != null) {
            uris.add(data.data!!)
        }
        if (uris.isNotEmpty()) pickCallback?.invoke(uris)
    }

    companion object {
        private const val REQ_PICK = 4711
    }
}
