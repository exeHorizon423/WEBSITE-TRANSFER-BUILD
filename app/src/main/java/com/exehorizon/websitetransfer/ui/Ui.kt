package com.exehorizon.websitetransfer.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.exehorizon.websitetransfer.core.LogKind
import com.exehorizon.websitetransfer.core.LogLine

object C {
    val BG = Color.parseColor("#1A1A1C")
    val SURFACE = Color.parseColor("#242427")
    val SURFACE2 = Color.parseColor("#2F2F34")
    val SURFACE3 = Color.parseColor("#3A3A40")
    val BORDER = Color.parseColor("#3C3C42")
    val GOLD = Color.parseColor("#D4AF37")
    val GOLD_DIM = Color.parseColor("#7A6620")
    val TEXT = Color.parseColor("#ECECEC")
    val MUTED = Color.parseColor("#9A9AA0")
    val ERR = Color.parseColor("#E5534B")
    val ERR_DIM = Color.parseColor("#5A2724")
    val OK = Color.parseColor("#4CAF7A")
    val WARN = Color.parseColor("#E0A030")
    val CODE_BG = Color.parseColor("#141416")
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun rounded(color: Int, radius: Int, strokeWidth: Int = 0, strokeColor: Int = 0): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    d.cornerRadius = radius.toFloat()
    if (strokeWidth > 0) d.setStroke(strokeWidth, strokeColor)
    return d
}

fun Context.label(
    text: CharSequence,
    size: Float = 14f,
    color: Int = C.TEXT,
    bold: Boolean = false,
    mono: Boolean = false
): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = size
    t.setTextColor(color)
    val base = if (mono) Typeface.MONOSPACE else Typeface.DEFAULT
    t.typeface = Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
    return t
}

fun Context.vbox(): LinearLayout {
    val l = LinearLayout(this)
    l.orientation = LinearLayout.VERTICAL
    return l
}

fun Context.hbox(): LinearLayout {
    val l = LinearLayout(this)
    l.orientation = LinearLayout.HORIZONTAL
    l.gravity = Gravity.CENTER_VERTICAL
    return l
}

fun Context.card(): LinearLayout {
    val l = vbox()
    l.background = rounded(C.SURFACE, dp(12), dp(1), C.BORDER)
    l.setPadding(dp(14), dp(12), dp(14), dp(12))
    return l
}

fun Context.btn(text: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit): TextView {
    val t = label(text, 14f, if (primary) C.BG else C.TEXT, bold = true)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(14), dp(10), dp(14), dp(10))
    val normal = if (primary) C.GOLD else if (danger) C.ERR_DIM else C.SURFACE2
    val pressed = if (primary) C.GOLD_DIM else C.SURFACE3
    val sl = StateListDrawable()
    sl.addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, dp(8)))
    sl.addState(intArrayOf(), rounded(normal, dp(8)))
    t.background = sl
    t.isClickable = true
    t.setOnClickListener { onClick() }
    return t
}

fun Context.input(
    hint: String,
    text: String = "",
    password: Boolean = false,
    mono: Boolean = false,
    numeric: Boolean = false
): EditText {
    val e = EditText(this)
    e.hint = hint
    e.setText(text)
    e.setTextColor(C.TEXT)
    e.setHintTextColor(C.MUTED)
    e.textSize = 15f
    e.setSingleLine(true)
    e.typeface = if (mono) Typeface.MONOSPACE else Typeface.DEFAULT
    e.background = rounded(C.SURFACE2, dp(8), dp(1), C.BORDER)
    e.setPadding(dp(12), dp(10), dp(12), dp(10))
    e.inputType = when {
        password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        numeric -> InputType.TYPE_CLASS_NUMBER
        else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    return e
}

fun LinearLayout.addv(
    v: View,
    w: Int = MATCH,
    h: Int = WRAP,
    l: Int = 0,
    t: Int = 0,
    r: Int = 0,
    b: Int = 0,
    weight: Float = 0f
): View {
    val p = LinearLayout.LayoutParams(w, h, weight)
    p.setMargins(context.dp(l), context.dp(t), context.dp(r), context.dp(b))
    addView(v, p)
    return v
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun Context.copyToClipboard(label: String, text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    toast("Copied")
}

private fun Context.dialogBuilder(): AlertDialog.Builder =
    AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)

fun Context.alert(title: String, message: String) {
    dialogBuilder().setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
}

fun Context.confirm(title: String, message: String, okLabel: String = "OK", onOk: () -> Unit) {
    dialogBuilder().setTitle(title).setMessage(message)
        .setPositiveButton(okLabel) { _, _ -> onOk() }
        .setNegativeButton("Cancel", null).show()
}

fun Context.promptText(title: String, hint: String, initial: String = "", okLabel: String = "OK", onOk: (String) -> Unit) {
    val box = vbox()
    box.setPadding(dp(20), dp(8), dp(20), 0)
    val e = input(hint, initial)
    box.addv(e)
    dialogBuilder().setTitle(title).setView(box)
        .setPositiveButton(okLabel) { _, _ -> onOk(e.text.toString()) }
        .setNegativeButton("Cancel", null).show()
}

fun Context.choose(title: String, items: List<String>, onPick: (Int) -> Unit) {
    dialogBuilder().setTitle(title)
        .setItems(items.toTypedArray()) { _, which -> onPick(which) }
        .setNegativeButton("Cancel", null).show()
}

fun formatBytes(n: Long): String {
    if (n < 1024) return "$n B"
    val kb = n / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

fun renderLogs(lines: List<LogLine>, max: Int = 700): SpannableStringBuilder {
    val sb = SpannableStringBuilder()
    val start = if (lines.size > max) lines.size - max else 0
    for (i in start until lines.size) {
        val l = lines[i]
        val from = sb.length
        sb.append(l.text).append('\n')
        val color = when (l.kind) {
            LogKind.ERR -> C.ERR
            LogKind.SYS -> C.GOLD
            LogKind.LOG -> C.MUTED
            else -> C.TEXT
        }
        sb.setSpan(ForegroundColorSpan(color), from, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return sb
}

/** Base class for every screen shown inside the main shell. */
abstract class Screen {
    lateinit var act: MainActivity
    abstract val title: String
    abstract fun build(): View
    open fun refresh() {}
    /** return true when the screen consumed the back press */
    open fun onBack(): Boolean = false
}
