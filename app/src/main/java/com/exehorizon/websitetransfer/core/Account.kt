package com.exehorizon.websitetransfer.core

import android.content.Context

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("wtb_prefs", Context.MODE_PRIVATE)

    fun defaultPort(ctx: Context): Int = p(ctx).getInt("default_port", 8080)
    fun setDefaultPort(ctx: Context, port: Int) = p(ctx).edit().putInt("default_port", port).apply()

    fun keepAwake(ctx: Context): Boolean = p(ctx).getBoolean("keep_awake", true)
    fun setKeepAwake(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("keep_awake", v).apply()

    fun lastTunnelTarget(ctx: Context): String = p(ctx).getString("last_target", "http://127.0.0.1:8080") ?: ""
    fun setLastTunnelTarget(ctx: Context, v: String) = p(ctx).edit().putString("last_target", v).apply()

    fun nodeUrl(ctx: Context): String = p(ctx).getString("node_url", "") ?: ""
    fun setNodeUrl(ctx: Context, v: String) = p(ctx).edit().putString("node_url", v).apply()
}

/** Local-only account. No server involved; the password is stored as a salted PBKDF2 hash. */
object AccountStore {
    private const val PREFS = "wtb_account"
    private val USER_RE = Regex("^[A-Za-z0-9_.\\-]{3,32}$")
    private var failures = 0
    private var lockedUntil = 0L

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun exists(ctx: Context): Boolean = p(ctx).contains("hash")

    fun username(ctx: Context): String = p(ctx).getString("user", "") ?: ""

    fun validatePassword(pw: String): String? = when {
        pw.length < 8 -> "Password must be at least 8 characters"
        pw.length > 128 -> "Password is too long"
        else -> null
    }

    /** Returns null on success or an error message. */
    fun create(ctx: Context, user: String, pw: String, confirm: String): String? {
        if (exists(ctx)) return "An account already exists on this device"
        if (!USER_RE.matches(user)) return "Username: 3-32 characters, letters, digits, . _ -"
        validatePassword(pw)?.let { return it }
        if (pw != confirm) return "Passwords do not match"
        store(ctx, user, pw)
        return null
    }

    private fun store(ctx: Context, user: String, pw: String) {
        val salt = PasswordHasher.newSalt()
        val iter = PasswordHasher.DEFAULT_ITERATIONS
        val hash = PasswordHasher.hash(pw.toCharArray(), salt, iter)
        p(ctx).edit()
            .putString("user", user)
            .putString("salt", PasswordHasher.b64(salt))
            .putString("hash", PasswordHasher.b64(hash))
            .putInt("iter", iter)
            .apply()
    }

    /** Returns null on success or an error message. */
    fun login(ctx: Context, user: String, pw: String): String? {
        val now = System.currentTimeMillis()
        if (now < lockedUntil) return "Too many attempts. Try again in ${(lockedUntil - now) / 1000 + 1}s"
        val sp = p(ctx)
        val ok = try {
            val salt = PasswordHasher.unb64(sp.getString("salt", "") ?: "")
            val expected = PasswordHasher.unb64(sp.getString("hash", "") ?: "")
            val userOk = user == (sp.getString("user", "") ?: "")
            val pwOk = PasswordHasher.verify(pw.toCharArray(), salt, sp.getInt("iter", PasswordHasher.DEFAULT_ITERATIONS), expected)
            userOk && pwOk
        } catch (e: Exception) {
            false
        }
        if (ok) {
            failures = 0
            return null
        }
        failures++
        if (failures >= 5) {
            lockedUntil = now + 30_000L * (failures - 4)
        }
        return "Wrong username or password"
    }

    fun changePassword(ctx: Context, old: String, new: String, confirm: String): String? {
        login(ctx, username(ctx), old)?.let { return it }
        validatePassword(new)?.let { return it }
        if (new != confirm) return "Passwords do not match"
        store(ctx, username(ctx), new)
        return null
    }
}
