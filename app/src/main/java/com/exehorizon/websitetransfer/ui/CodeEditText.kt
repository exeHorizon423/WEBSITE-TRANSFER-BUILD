package com.exehorizon.websitetransfer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.EditText

/** Monospace editor with a line-number gutter, auto-indent and light syntax colouring. */
class CodeEditText(context: Context) : EditText(context) {
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutterBg = Paint()
    private val handler = Handler(Looper.getMainLooper())
    private var language = "text"
    private var applying = false
    private var pendingIndentAt = -1
    private var gutterWidth = 0

    private val highlightRunnable = Runnable { highlight() }

    init {
        typeface = Typeface.MONOSPACE
        textSize = 13f
        setTextColor(C.TEXT)
        setBackgroundColor(C.CODE_BG)
        gravity = Gravity.TOP or Gravity.START
        setHorizontallyScrolling(false)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        isVerticalScrollBarEnabled = true
        setPadding(dp(8), dp(6), dp(8), dp(6))
        gutterPaint.typeface = Typeface.MONOSPACE
        gutterPaint.textSize = textSize * 0.9f
        gutterPaint.color = C.MUTED
        gutterPaint.textAlign = Paint.Align.RIGHT
        gutterBg.color = Color.parseColor("#1C1C1F")
        updateGutter()
        addTextChangedListener(object : TextWatcher {
            private var before = 0
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                before = count
            }

            override fun onTextChanged(s: CharSequence?, start: Int, b: Int, count: Int) {
                if (!applying && before == 0 && count == 1 && s != null && s[start] == '\n') pendingIndentAt = start
            }

            override fun afterTextChanged(s: Editable?) {
                if (applying || s == null) return
                if (pendingIndentAt >= 0) {
                    val at = pendingIndentAt
                    pendingIndentAt = -1
                    autoIndent(s, at)
                }
                handler.removeCallbacks(highlightRunnable)
                handler.postDelayed(highlightRunnable, 250)
                updateGutter()
            }
        })
    }

    fun setLanguageFor(fileName: String) {
        val n = fileName.lowercase()
        language = when {
            n.endsWith(".py") -> "py"
            n.endsWith(".js") || n.endsWith(".mjs") || n.endsWith(".json") -> "js"
            n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".xml") -> "html"
            n.endsWith(".css") -> "css"
            else -> "text"
        }
        highlight()
    }

    private fun autoIndent(s: Editable, newlineAt: Int) {
        val lineStart = s.lastIndexOf('\n', newlineAt - 1) + 1
        val prev = s.subSequence(lineStart, newlineAt).toString()
        var indent = prev.takeWhile { it == ' ' || it == '\t' }
        val trimmed = prev.trimEnd()
        if (language == "py" && trimmed.endsWith(":")) indent += "    "
        if ((language == "js" || language == "css") && trimmed.endsWith("{")) indent += "  "
        if (indent.isNotEmpty()) {
            applying = true
            s.insert(newlineAt + 1, indent)
            applying = false
        }
    }

    fun insertTab() {
        val s = text ?: return
        val start = selectionStart.coerceAtLeast(0)
        val end = selectionEnd.coerceAtLeast(start)
        applying = true
        s.replace(start, end, "    ")
        applying = false
        handler.postDelayed(highlightRunnable, 250)
    }

    fun currentLine(): Int {
        val t = text ?: return 0
        val pos = selectionStart.coerceIn(0, t.length)
        var line = 0
        for (i in 0 until pos) if (t[i] == '\n') line++
        return line
    }

    /** Remove the current line and return its text (including newline), nano ^K. */
    fun cutLine(): String? {
        val s = text ?: return null
        if (s.isEmpty()) return null
        val pos = selectionStart.coerceIn(0, s.length)
        val start = if (pos == 0) 0 else s.lastIndexOf('\n', pos - 1) + 1
        var end = s.indexOf('\n', pos)
        end = if (end < 0) s.length else end + 1
        val cut = s.substring(start, end)
        s.delete(start, end)
        return if (cut.endsWith("\n")) cut else cut + "\n"
    }

    fun pasteLine(line: String) {
        val s = text ?: return
        val pos = selectionStart.coerceIn(0, s.length)
        val start = if (pos == 0) 0 else s.lastIndexOf('\n', pos - 1) + 1
        s.insert(start, line)
        setSelection(start + line.length)
    }

    fun gotoLine(oneBased: Int) {
        val s = text ?: return
        var line = 1
        var idx = 0
        while (line < oneBased && idx < s.length) {
            val n = s.indexOf('\n', idx)
            if (n < 0) break
            idx = n + 1
            line++
        }
        setSelection(idx.coerceIn(0, s.length))
    }

    fun findNext(query: String): Boolean {
        val s = text?.toString() ?: return false
        if (query.isEmpty()) return false
        var i = s.indexOf(query, selectionEnd.coerceAtLeast(0), ignoreCase = true)
        if (i < 0) i = s.indexOf(query, 0, ignoreCase = true)
        if (i < 0) return false
        setSelection(i, i + query.length)
        return true
    }

    private fun updateGutter() {
        val lines = (text?.count { it == '\n' } ?: 0) + 1
        val digits = lines.toString().length.coerceAtLeast(2)
        val w = (gutterPaint.measureText("8") * digits).toInt() + dp(14)
        if (w != gutterWidth) {
            gutterWidth = w
            setPadding(w + dp(6), dp(6), dp(8), dp(6))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout
        if (l != null) {
            canvas.drawRect(
                scrollX.toFloat(), scrollY.toFloat(), (scrollX + gutterWidth).toFloat(),
                (scrollY + height).toFloat(), gutterBg
            )
            val t = text
            val first = l.getLineForVertical(scrollY)
            val last = l.getLineForVertical(scrollY + height)
            var logical = 0
            if (t != null) {
                val firstStart = l.getLineStart(first)
                for (i in 0 until firstStart) if (t[i] == '\n') logical++
                for (line in first..last) {
                    val start = l.getLineStart(line)
                    if (start == 0 || (t != null && t[start - 1] == '\n')) {
                        val y = l.getLineBaseline(line) + paddingTop
                        canvas.drawText((logical + 1).toString(), (scrollX + gutterWidth - dp(8)).toFloat(), y.toFloat(), gutterPaint)
                        logical++
                    }
                }
            }
        }
        super.onDraw(canvas)
    }

    // ---- highlighting --------------------------------------------------
    private val pyKeywords = setOf(
        "False", "None", "True", "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del",
        "elif", "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda",
        "nonlocal", "not", "or", "pass", "raise", "return", "try", "while", "with", "yield"
    )
    private val jsKeywords = setOf(
        "const", "let", "var", "function", "return", "if", "else", "for", "while", "do", "switch", "case", "break",
        "continue", "new", "class", "extends", "import", "export", "from", "async", "await", "try", "catch",
        "finally", "throw", "typeof", "null", "undefined", "true", "false", "this", "require"
    )
    private val tokenRe = Regex(
        "(\"\"\"[\\s\\S]*?\"\"\"|'''[\\s\\S]*?'''|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`[^`]*`)" + // 1 strings
            "|(#[^\\n]*|//[^\\n]*|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->)" +                                       // 2 comments
            "|(\\b\\d+(?:\\.\\d+)?\\b)" +                                                                          // 3 numbers
            "|(\\b[A-Za-z_][A-Za-z_0-9]*\\b)"                                                                      // 4 words
    )

    private fun highlight() {
        val s = text ?: return
        if (s.length > 200_000) return
        applying = true
        try {
            for (sp in s.getSpans(0, s.length, ForegroundColorSpan::class.java)) s.removeSpan(sp)
            if (language == "text") return
            val keywords = when (language) {
                "py" -> pyKeywords
                "js" -> jsKeywords
                else -> emptySet()
            }
            val stringColor = Color.parseColor("#9CCB6B")
            val commentColor = Color.parseColor("#7C7C85")
            val numberColor = Color.parseColor("#E08A5A")
            val keywordColor = C.GOLD
            for (m in tokenRe.findAll(s)) {
                val color = when {
                    m.groups[1] != null -> stringColor
                    m.groups[2] != null -> {
                        val txt = m.value
                        if (txt.startsWith("#") && language != "py" && language != "text") continue
                        commentColor
                    }
                    m.groups[3] != null -> numberColor
                    else -> if (m.value in keywords) keywordColor else continue
                }
                s.setSpan(ForegroundColorSpan(color), m.range.first, m.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } finally {
            applying = false
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
