package app.vitals.pulse.sync

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A paired device: the phone as the tablet sees it, or a tablet as the phone sees it. */
data class Peer(val id: String, val name: String, val token: String, val host: String, val port: Int, val seen: Long = 0)

/** A phone answering discovery on the local network. */
data class Found(val id: String, val name: String, val host: String, val port: Int)

/**
 * Phone → tablet link, modelled on Clocky's LanSync. The phone is the host: it owns the data and
 * serves it; the tablet pairs once with a 6-digit code and then pulls.
 *
 *  - UDP 47861: `{"q":"pulse","id"}` broadcast; a phone answers `{"pulse":1,"id","name","port"}`.
 *    Discovery only works on the same Wi-Fi; over Tailscale the tablet types the phone's address.
 *  - TCP 47862: one JSON line in, one out per connection. `pair` (code shown on the phone) returns a
 *    shared token; every other request is signed with HMAC-SHA256(token) over its type, sender, time
 *    and body, and so is the reply. `snapshot` returns the scored days (`fresh` asks the phone to
 *    re-read its sources first).
 */
class PairLink(ctx: Context, private val host: Boolean) {
    private val app = ctx.applicationContext
    private val prefs = app.getSharedPreferences("pulse_link", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _peers = MutableStateFlow(loadPeers())
    val peers: StateFlow<List<Peer>> = _peers

    private val _code = MutableStateFlow<String?>(null)
    /** The code the phone is showing while its pairing sheet is open. */
    val code: StateFlow<String?> = _code
    private var wrongCodes = 0
    @Volatile private var port = TCP_PORT

    /** Host side: produces the snapshot JSON; `fresh` = re-read sources first if possible. */
    var provider: (suspend (fresh: Boolean) -> String?)? = null

    val myId: String = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    val myName: String = runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    @Volatile private var serving = false

    /** Host side: start answering discovery and requests. */
    fun serve() {
        if (!host || serving) return
        serving = true
        scope.launch { udpResponder() }
        scope.launch { tcpServer() }
    }

    // ------------------------------------------------------------------ pairing

    fun startShowingCode(): String {
        wrongCodes = 0
        return "%06d".format(SecureRandom().nextInt(1_000_000)).also { _code.value = it }
    }

    fun stopShowingCode() { _code.value = null }

    /** Client side: enter the code shown on the phone at [hostAddr]. Null on success, else the problem. */
    suspend fun pair(hostAddr: String, port: Int, code: String): String? {
        val req = JSONObject().put("t", "pair").put("id", myId).put("name", myName).put("port", 0).put("code", code.trim())
        val r = exchange(hostAddr, port, req.toString(), 6000)
            ?: return "Couldn't reach $hostAddr. Same Wi-Fi, or Tailscale on both?"
        if (!r.optBoolean("ok")) return if (r.optString("err") == "code") "Wrong code. Check the code on the phone." else "The phone isn't showing a pairing code."
        // A client keeps exactly one phone.
        _peers.value = listOf(Peer(r.getString("id"), r.optString("name", "Phone"), r.getString("token"), hostAddr, r.optInt("port", port)))
        savePeers()
        return null
    }

    fun forget(id: String) {
        val p = _peers.value.firstOrNull { it.id == id } ?: return
        scope.launch { request(p, "unpair", JSONObject(), 4000) }
        _peers.value = _peers.value.filter { it.id != id }
        savePeers()
    }

    /** Client side: pull the phone's snapshot JSON (null if unreachable). */
    suspend fun fetch(fresh: Boolean): String? {
        val p = _peers.value.firstOrNull() ?: return null
        return request(p, "snapshot", JSONObject().put("fresh", fresh), if (fresh) 120_000 else 20_000)?.optString("snapshot")?.ifEmpty { null }
    }

    /** Client side: point the paired phone at a new address (e.g. its Tailscale IP). */
    fun setPeerHost(addr: String) {
        val p = _peers.value.firstOrNull() ?: return
        _peers.value = listOf(p.copy(host = addr.trim()))
        savePeers()
    }

    // ------------------------------------------------------------------ requests (client side)

    private suspend fun request(p: Peer, type: String, body: JSONObject, timeoutMs: Int): JSONObject? {
        val line = signed(p.token, type, body)
        exchange(p.host, p.port, line, timeoutMs)?.let { return verifyReply(p, it) }
        // The phone's Wi-Fi address may have changed: look for it again once.
        val found = discover(1200).firstOrNull { it.id == p.id } ?: return null
        update(p.id) { it.copy(host = found.host, port = found.port) }
        return exchange(found.host, found.port, line, timeoutMs)?.let { verifyReply(p, it) }
    }

    private fun verifyReply(p: Peer, reply: JSONObject): JSONObject? {
        if (!reply.optBoolean("ok")) return null
        val body = reply.optString("body", "{}")
        if (!macOk(p.token, "reply\n${p.id}\n${reply.optLong("ts")}\n$body", reply.optString("mac"))) return null
        update(p.id) { it.copy(seen = System.currentTimeMillis()) }
        return runCatching { JSONObject(body) }.getOrNull()
    }

    private suspend fun exchange(hostAddr: String, port: Int, line: String, timeoutMs: Int): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(hostAddr, port), 2500)
                s.soTimeout = timeoutMs
                s.getOutputStream().apply { write((line + "\n").toByteArray()); flush() }
                JSONObject(s.getInputStream().bufferedReader().readLine() ?: return@use null)
            }
        }.onFailure { Log.d(TAG, "exchange $hostAddr:$port failed: ${it.message}") }.getOrNull()
    }

    private fun signed(token: String, type: String, body: JSONObject): String {
        val ts = System.currentTimeMillis()
        val b = body.toString()
        return JSONObject().put("t", type).put("from", myId).put("ts", ts).put("body", b)
            .put("mac", mac(token, "$type\n$myId\n$ts\n$b")).toString()
    }

    // ------------------------------------------------------------------ serving (host side)

    private suspend fun tcpServer() {
        val server = runCatching { ServerSocket(TCP_PORT) }.getOrElse { ServerSocket(0) }
        port = server.localPort
        while (scope.isActive) {
            val s = runCatching { server.accept() }.getOrNull() ?: continue
            scope.launch {
                runCatching {
                    s.use {
                        it.soTimeout = 10_000
                        val req = JSONObject(it.getInputStream().bufferedReader().readLine() ?: return@use)
                        val reply = handle(req, it.inetAddress.hostAddress ?: "")
                        it.getOutputStream().apply { write((reply.toString() + "\n").toByteArray()); flush() }
                    }
                }.onFailure { e -> Log.d(TAG, "request failed: ${e.message}") }
            }
        }
    }

    private suspend fun handle(req: JSONObject, from: String): JSONObject {
        val type = req.optString("t")
        if (type == "pair") return pairRequest(req, from)
        val id = req.optString("from")
        val p = _peers.value.firstOrNull { it.id == id } ?: return JSONObject().put("ok", false).put("err", "unpaired")
        val ts = req.optLong("ts")
        val body = req.optString("body", "{}")
        if (kotlin.math.abs(System.currentTimeMillis() - ts) > MAX_SKEW_MS || !macOk(p.token, "$type\n$id\n$ts\n$body", req.optString("mac")))
            return JSONObject().put("ok", false).put("err", "auth")
        update(id) { it.copy(host = from.ifBlank { it.host }, seen = System.currentTimeMillis()) }
        val out = JSONObject()
        when (type) {
            "snapshot" -> {
                val fresh = runCatching { JSONObject(body).optBoolean("fresh") }.getOrDefault(false)
                val snap = withTimeoutOrNull(if (fresh) 100_000 else 15_000) { provider?.invoke(fresh) }
                out.put("snapshot", snap ?: "")
            }
            "unpair" -> { _peers.value = _peers.value.filter { it.id != id }; savePeers() }
        }
        val rts = System.currentTimeMillis()
        val ob = out.toString()
        return JSONObject().put("ok", true).put("ts", rts).put("body", ob).put("mac", mac(p.token, "reply\n$myId\n$rts\n$ob"))
    }

    private fun pairRequest(req: JSONObject, from: String): JSONObject {
        val shown = _code.value ?: return JSONObject().put("ok", false).put("err", "nocode")
        if (!MessageDigest.isEqual(shown.toByteArray(), req.optString("code").toByteArray())) {
            // A handful of guesses, then the code changes.
            if (++wrongCodes >= 5) startShowingCode()
            return JSONObject().put("ok", false).put("err", "code")
        }
        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        _peers.value = _peers.value.filter { it.id != req.getString("id") } +
            Peer(req.getString("id"), req.optString("name", "Tablet"), token, from, 0, System.currentTimeMillis())
        savePeers()
        _code.value = null
        return JSONObject().put("ok", true).put("id", myId).put("name", myName).put("token", token).put("port", port)
    }

    private fun udpResponder() {
        val sock = runCatching {
            DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(UDP_PORT)) }
        }.getOrElse { Log.w(TAG, "UDP $UDP_PORT unavailable: ${it.message}"); return }
        val buf = ByteArray(1024)
        while (scope.isActive) {
            runCatching {
                val p = DatagramPacket(buf, buf.size)
                sock.receive(p)
                val q = JSONObject(String(p.data, 0, p.length))
                if (q.optString("q") != "pulse" || q.optString("id") == myId) return@runCatching
                val reply = JSONObject().put("pulse", 1).put("id", myId).put("name", myName).put("port", port).toString().toByteArray()
                sock.send(DatagramPacket(reply, reply.size, p.address, p.port))
            }
        }
    }

    /** Client side: broadcasts for [ms] and returns every phone that answered. */
    suspend fun discover(ms: Int = 1500): List<Found> = withContext(Dispatchers.IO) {
        val wifi = app.getSystemService(WifiManager::class.java)
        val lock = runCatching { wifi?.createMulticastLock("pulse-discovery")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val found = linkedMapOf<String, Found>()
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 250
                val msg = JSONObject().put("q", "pulse").put("id", myId).toString().toByteArray()
                val targets = (listOf("255.255.255.255") + subnetBroadcast()).distinct()
                val end = System.currentTimeMillis() + ms
                var nextSend = 0L
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        targets.forEach { t -> runCatching { sock.send(DatagramPacket(msg, msg.size, InetAddress.getByName(t), UDP_PORT)) } }
                        nextSend = System.currentTimeMillis() + 400
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        sock.receive(p)
                        val j = JSONObject(String(p.data, 0, p.length))
                        val id = j.optString("id")
                        if (j.optInt("pulse") >= 1 && id.isNotEmpty() && id != myId)
                            found[id] = Found(id, j.optString("name", "Phone"), p.address.hostAddress ?: continue, j.optInt("port", TCP_PORT))
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            runCatching { lock?.release() }
        }
        found.values.toList()
    }

    @Suppress("DEPRECATION")
    private fun subnetBroadcast(): List<String> {
        val dhcp = app.getSystemService(WifiManager::class.java)?.dhcpInfo ?: return emptyList()
        if (dhcp.ipAddress == 0) return emptyList()
        val bc = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
        return listOf((0..3).joinToString(".") { ((bc shr (it * 8)) and 0xFF).toString() })
    }

    // ------------------------------------------------------------------ storage & crypto

    @Synchronized private fun update(id: String, f: (Peer) -> Peer) {
        val before = _peers.value
        val after = before.map { if (it.id == id) f(it) else it }
        if (after == before) return
        _peers.value = after
        savePeers()
    }

    private fun loadPeers(): List<Peer> = runCatching {
        val a = JSONArray(prefs.getString("peers", null) ?: return emptyList())
        List(a.length()) {
            val o = a.getJSONObject(it)
            Peer(o.getString("id"), o.optString("name"), o.getString("token"), o.optString("host"), o.optInt("port", TCP_PORT), o.optLong("seen"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun savePeers() {
        val a = JSONArray()
        _peers.value.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("token", it.token).put("host", it.host).put("port", it.port).put("seen", it.seen))
        }
        prefs.edit().putString("peers", a.toString()).apply()
    }

    private fun mac(token: String, text: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(token.toByteArray(), "HmacSHA256"))
        return m.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun macOk(token: String, text: String, given: String) =
        MessageDigest.isEqual(mac(token, text).toByteArray(), given.toByteArray())

    companion object {
        private const val TAG = "PulseLink"
        const val UDP_PORT = 47861
        const val TCP_PORT = 47862
        private const val MAX_SKEW_MS = 10 * 60_000L
    }
}

/** Wear Data Layer paths shared by the phone and watch apps (both are app.vitals.pulse, same key). */
object WearPaths {
    /** DataItem: `json` = the last 7 days as a [app.vitals.pulse.data.Snapshot] without intraday traces. */
    const val WEEK = "/pulse/week"
    /** Message from the watch: please re-read sources and push. */
    const val REFRESH = "/pulse/refresh"
}
