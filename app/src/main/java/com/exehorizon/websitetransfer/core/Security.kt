package com.exehorizon.websitetransfer.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-HMAC-SHA256 password hashing. */
object PasswordHasher {
    const val DEFAULT_ITERATIONS = 150_000

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun hash(password: CharArray, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun verify(password: CharArray, salt: ByteArray, iterations: Int, expected: ByteArray): Boolean {
        val actual = hash(password, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}

/** Encrypts small secrets (API tokens) with an Android Keystore AES-GCM key. */
object SecureStore {
    private const val ALIAS = "wtb_secure_store_key"
    private const val PREFS = "wtb_secure"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val existing = ks.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun put(ctx: Context, name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = PasswordHasher.b64(cipher.iv) + ":" + PasswordHasher.b64(ct)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(name, blob).apply()
    }

    fun get(ctx: Context, name: String): String? {
        val blob = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(name, null) ?: return null
        return try {
            val parts = blob.split(":")
            val iv = PasswordHasher.unb64(parts[0])
            val ct = PasswordHasher.unb64(parts[1])
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    fun has(ctx: Context, name: String): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(name)

    fun remove(ctx: Context, name: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(name).apply()
    }
}

data class LocalTarget(val scheme: String, val host: String, val port: Int) {
    fun url(): String = "$scheme://$host:$port"
}

data class TargetResult(val target: LocalTarget?, val error: String?)

/** Accepts only loopback addresses with an explicit valid port. */
object UrlValidator {
    private val FULL = Regex("^(https?)://(127\\.0\\.0\\.1|localhost):(\\d{1,5})/?$", RegexOption.IGNORE_CASE)
    private val BARE = Regex("^(127\\.0\\.0\\.1|localhost):(\\d{1,5})$", RegexOption.IGNORE_CASE)
    private val PORT_ONLY = Regex("^(\\d{1,5})$")

    fun validate(raw: String): TargetResult {
        val input = raw.trim()
        if (input.isEmpty()) return TargetResult(null, "Enter a localhost URL, e.g. http://127.0.0.1:8080")
        if (input.length > 64 || input.any { it.isWhitespace() || it.isISOControl() }) {
            return TargetResult(null, "Invalid URL")
        }
        var scheme = "http"
        val hostPart: String
        val portText: String
        val full = FULL.matchEntire(input)
        val bare = BARE.matchEntire(input)
        val portOnly = PORT_ONLY.matchEntire(input)
        when {
            full != null -> {
                scheme = full.groupValues[1].lowercase()
                hostPart = full.groupValues[2]
                portText = full.groupValues[3]
            }
            bare != null -> {
                hostPart = bare.groupValues[1]
                portText = bare.groupValues[2]
            }
            portOnly != null -> {
                hostPart = "127.0.0.1"
                portText = portOnly.groupValues[1]
            }
            else -> return TargetResult(
                null,
                "Only http(s)://127.0.0.1:PORT or http(s)://localhost:PORT are allowed (a port is required)."
            )
        }
        val port = portText.toIntOrNull()
        if (port == null || port < 1 || port > 65535) return TargetResult(null, "Port must be between 1 and 65535")
        val host = if (hostPart.equals("localhost", true)) "127.0.0.1" else hostPart
        return TargetResult(LocalTarget(scheme, host, port), null)
    }
}

/** File and folder name safety for the in-app file manager. */
object SafePath {
    private val SEGMENT = Regex("^[\\p{L}\\p{N}_][\\p{L}\\p{N} ._\\-()+@]*$")

    fun validateRelative(rel: String): String? {
        val path = rel.trim().replace('\\', '/').trim('/')
        if (path.isEmpty()) return "Enter a file name"
        if (path.length > 200) return "Name is too long"
        for (seg in path.split("/")) {
            if (seg.isEmpty() || seg == "." || seg == "..") return "Invalid path"
            if (seg.length > 120) return "Name is too long"
            if (!SEGMENT.matches(seg)) {
                return "Allowed: letters, digits, space and . _ - ( ) + @ (must not start with '.')"
            }
        }
        return null
    }

    fun normalize(rel: String): String = rel.trim().replace('\\', '/').trim('/')

    /** Resolve `rel` inside `root`; returns null if it would escape the root. */
    fun resolve(root: File, rel: String): File? {
        val candidate = File(root, normalize(rel))
        val rootCanon = root.canonicalFile
        val canon = candidate.canonicalFile
        return if (canon.path == rootCanon.path || canon.path.startsWith(rootCanon.path + File.separator)) canon else null
    }

    /** Sanitize a display name coming from an untrusted source into a single safe segment. */
    fun sanitizeSegment(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { if (it.isLetterOrDigit() || it in " ._-()+@") it else '_' }.joinToString("")
            .trimStart('.', ' ')
        return cleaned.ifEmpty { "file" }.take(120)
    }
}
