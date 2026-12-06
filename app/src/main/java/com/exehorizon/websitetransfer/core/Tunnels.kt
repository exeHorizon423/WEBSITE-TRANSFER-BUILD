package com.exehorizon.websitetransfer.core

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

enum class Provider(val title: String) { CLOUDFLARE("Cloudflare Tunnel"), NGROK("ngrok") }

enum class TunnelState { STARTING, CONNECTING, CONNECTED, STOPPED, ERROR }

class Tunnel(val id: String, val provider: Provider, val target: LocalTarget) {
    @Volatile var state: TunnelState = TunnelState.STARTING
    @Volatile var publicUrl: String? = null
    @Volatile var error: String? = null
    @Volatile var process: ManagedProcess? = null
    @Volatile var stopRequested = false
    val logs = LogBuffer(1500)
    val startedAt = System.currentTimeMillis()

    val isActive: Boolean
        get() = state == TunnelState.STARTING || state == TunnelState.CONNECTING || state == TunnelState.CONNECTED
}

/**
 * Minimal local DNS forwarder.
 *
 * Go programs built for linux/arm64 (cloudflared, ngrok) read /etc/resolv.conf, which does not exist
 * on Android, so they fall back to 127.0.0.1:53 / [::1]:53. If this app is allowed to bind
 * 127.0.0.1:53 it forwards queries to public resolvers. Whether binding port 53 is allowed depends
 * on the device; [lastError] explains the failure when it is not.
 */
object DnsShim {
    @Volatile var running = false
        private set
    @Volatile var lastError: String? = null
        private set
    private var socket: DatagramSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val upstreams = listOf("1.1.1.1", "8.8.8.8")

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        return try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 53))
            socket = s
            running = true
            lastError = null
            val t = Thread {
                val buf = ByteArray(4096)
                while (!s.isClosed) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val query = p.data.copyOf(p.length)
                        val from = InetSocketAddress(p.address, p.port)
                        pool.execute { forward(s, query, from) }
                    } catch (e: IOException) {
                        if (s.isClosed) break
                    }
                }
            }
            t.isDaemon = true
            t.name = "dns-shim"
            t.start()
            true
        } catch (e: Exception) {
            lastError = "Cannot listen on 127.0.0.1:53 (${e.message})"
            running = false
            false
        }
    }

    @Synchronized
    fun stop() {
        running = false
        try { socket?.close() } catch (e: Exception) { }
        socket = null
    }

    private fun forward(listener: DatagramSocket, query: ByteArray, to: InetSocketAddress) {
        for (up in upstreams) {
            try {
                DatagramSocket().use { out ->
                    out.soTimeout = 3000
                    out.send(DatagramPacket(query, query.size, InetAddress.getByName(up), 53))
                    val rbuf = ByteArray(4096)
                    val rp = DatagramPacket(rbuf, rbuf.size)
                    out.receive(rp)
                    val reply = rbuf.copyOf(rp.length)
                    listener.send(DatagramPacket(reply, reply.size, to))
                }
                return
            } catch (e: Exception) {
                // try next upstream
            }
        }
    }
}

object Net {
    fun isPortOpen(port: Int, timeoutMs: Int = 400): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    fun isPortFree(port: Int): Boolean {
        return try {
            java.net.ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { true }
        } catch (e: Exception) {
            false
        }
    }
}

object Tunnels {
    val list = CopyOnWriteArrayList<Tunnel>()
    private val CF_URL = Regex("https://([a-z0-9-]+)\\.trycloudflare\\.com", RegexOption.IGNORE_CASE)
    private val NGROK_URL_JSON = Regex("\"url\":\"(https://[^\"]+)\"")
    private val NGROK_URL_KV = Regex("url=(https://\\S+)")
    private val TOKEN_RE = Regex("^[A-Za-z0-9_\\-]{20,200}$")

    fun isValidNgrokToken(token: String): Boolean = TOKEN_RE.matches(token)

    fun parseCloudflareUrl(line: String): String? {
        for (m in CF_URL.findAll(line)) {
            if (m.groupValues[1].lowercase() != "api") return m.value.lowercase()
        }
        return null
    }

    fun parseNgrokUrl(line: String): String? =
        NGROK_URL_JSON.find(line)?.groupValues?.get(1) ?: NGROK_URL_KV.find(line)?.groupValues?.get(1)

    fun activeCount(): Int = list.count { it.isActive }

    fun start(ctx: Context, provider: Provider, target: LocalTarget): Pair<Tunnel?, String?> {
        val appCtx = ctx.applicationContext
        if (!Net.isPortOpen(target.port)) {
            return Pair(null, "Nothing is listening on ${target.host}:${target.port}. Start your server first.")
        }
        val id = RuntimeId.valueOf(if (provider == Provider.CLOUDFLARE) "CLOUDFLARED" else "NGROK")
        val bin = Runtimes.binary(appCtx, id)
            ?: return Pair(null, "${id.title} is not installed yet")
        val t = Tunnel(java.util.UUID.randomUUID().toString().take(8), provider, target)
        t.logs.add(LogKind.SYS, "Starting ${provider.title} for ${target.url()}")

        var cleanup: File? = null
        val env = HashMap(Runtimes.childEnv(appCtx, id))
        val cmd: List<String> = when (provider) {
            Provider.CLOUDFLARE -> {
                if (DnsShim.start()) {
                    t.logs.add(LogKind.SYS, "Local DNS forwarder is listening on 127.0.0.1:53")
                } else {
                    t.logs.add(LogKind.SYS, "Warning: ${DnsShim.lastError}. cloudflared may fail to resolve hostnames on Android.")
                }
                listOf(
                    bin.absolutePath, "tunnel", "--url", target.url(),
                    "--no-autoupdate", "--protocol", "http2", "--edge-ip-version", "4"
                )
            }
            Provider.NGROK -> {
                val token = SecureStore.get(appCtx, "ngrok_token")
                if (token.isNullOrEmpty() || !isValidNgrokToken(token)) {
                    return Pair(null, "Save a valid ngrok auth token first (Public URL Transfer or Settings)")
                }
                val cfg = File(Runtimes.dir(appCtx, RuntimeId.NGROK), "ngrok.yml")
                cfg.writeText(
                    "version: \"3\"\nagent:\n  authtoken: $token\n  dns_resolver_ips:\n    - 1.1.1.1\n    - 8.8.8.8\n"
                )
                cfg.setReadable(false, false); cfg.setReadable(true, true)
                cfg.setWritable(false, false); cfg.setWritable(true, true)
                cleanup = cfg
                listOf(
                    bin.absolutePath, "http", target.url(),
                    "--config", cfg.absolutePath, "--log", "stdout", "--log-format", "json"
                )
            }
        }

        val proc = ManagedProcess(cmd, env, Runtimes.dir(appCtx, id)) { line -> onLine(t, line) }
        t.process = proc
        list.add(t)
        val err = proc.start()
        if (err != null) {
            t.state = TunnelState.ERROR
            t.error = err
            cleanup?.delete()
            return Pair(t, err)
        }
        val tokenFile = cleanup
        val watcher = Thread {
            val began = System.currentTimeMillis()
            while (proc.isAlive) {
                if (t.publicUrl == null && System.currentTimeMillis() - began > 60_000) {
                    t.state = TunnelState.ERROR
                    t.error = "No public URL after 60 seconds. See the log for details."
                    t.logs.add(LogKind.ERR, t.error!!)
                    proc.stop()
                    break
                }
                try { Thread.sleep(500) } catch (e: InterruptedException) { break }
            }
            tokenFile?.delete()
            if (!t.stopRequested && t.state != TunnelState.ERROR) {
                t.state = TunnelState.ERROR
                t.error = t.error ?: ("Process exited (code ${proc.exitCode}). " + t.logs.lastLines(3).joinToString(" | "))
            } else if (t.stopRequested) {
                t.state = TunnelState.STOPPED
            }
            if (t.provider == Provider.CLOUDFLARE && list.none { it.provider == Provider.CLOUDFLARE && it.isActive }) {
                DnsShim.stop()
            }
        }
        watcher.isDaemon = true
        watcher.name = "tunnel-watch-${t.id}"
        watcher.start()
        return Pair(t, null)
    }

    private fun onLine(t: Tunnel, line: String) {
        val kind = if (line.contains("ERR", false) || line.contains("\"lvl\":\"eror\"") || line.contains("failed", true)) LogKind.ERR else LogKind.LOG
        t.logs.add(kind, line)
        if (t.provider == Provider.CLOUDFLARE) {
            if (t.publicUrl == null) {
                val u = parseCloudflareUrl(line)
                if (u != null) {
                    t.publicUrl = u
                    t.state = TunnelState.CONNECTING
                }
            }
            if (line.contains("Registered tunnel connection") || line.contains("Connection ", true) && line.contains("registered", true)) {
                t.state = TunnelState.CONNECTED
            }
        } else {
            if (t.publicUrl == null) {
                val u = parseNgrokUrl(line)
                if (u != null) {
                    t.publicUrl = u
                    t.state = TunnelState.CONNECTED
                }
            }
            if (line.contains("ERR_NGROK_")) {
                val code = Regex("ERR_NGROK_\\d+").find(line)?.value
                t.error = "ngrok reported $code. Check the auth token and your ngrok account."
            }
        }
    }

    fun stop(t: Tunnel) {
        t.stopRequested = true
        t.process?.stop()
        t.state = TunnelState.STOPPED
        t.logs.add(LogKind.SYS, "Tunnel stopped")
    }

    fun stopAll() {
        list.filter { it.isActive }.forEach { stop(it) }
    }

    fun remove(t: Tunnel) {
        if (t.isActive) stop(t)
        list.remove(t)
    }
}
