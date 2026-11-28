package com.zenith.tvwellbeing.service

import android.content.Context
import com.zenith.tvwellbeing.data.Stage2Action
import com.zenith.tvwellbeing.data.WellbeingStore
import com.zenith.tvwellbeing.utils.InstalledAppsHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight optional LAN Web Companion Server (Port 8765).
 * Allows setting app timers, warning stages, and overrides from a phone on the same Wi-Fi.
 * Off by default; requires pairing with a fresh random 6-digit code shown on the TV screen.
 */
class LocalCompanionServer(private val context: Context, private val port: Int = 8765) {

    private val running = AtomicBoolean(false)
    private val failedPairAttempts = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()

    var pairingCode: String = ""
        private set
    private var sessionToken: String = ""

    fun start(): Boolean {
        if (running.get()) return true
        return try {
            val rng = SecureRandom()
            pairingCode = "%06d".format(rng.nextInt(1_000_000))
            val tokenBytes = ByteArray(24)
            rng.nextBytes(tokenBytes)
            sessionToken = tokenBytes.joinToString("") { "%02x".format(it) }
            failedPairAttempts.set(0)

            val ss = ServerSocket(port)
            serverSocket = ss
            running.set(true)

            executor.execute {
                while (running.get()) {
                    try {
                        val client = ss.accept()
                        executor.execute { handleClient(client) }
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        pairingCode = ""
        sessionToken = ""
    }

    fun isRunning(): Boolean = running.get()

    fun getLanAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return "http://${addr.hostAddress}:$port"
                    }
                }
            }
            "http://<TV-IP>:$port"
        } catch (_: Exception) {
            "http://<TV-IP>:$port"
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val out = s.getOutputStream()

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore("?")

            val headers = mutableMapOf<String, String>()
            var line: String?
            while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                val idx = line!!.indexOf(':')
                if (idx > 0) {
                    headers[line!!.substring(0, idx).trim().lowercase()] = line!!.substring(idx + 1).trim()
                }
            }

            val contentLength = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 16384)
            val body = if (contentLength > 0) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val r = reader.read(buf, read, contentLength - read)
                    if (r == -1) break
                    read += r
                }
                String(buf, 0, read)
            } else ""

            when {
                method == "GET" && path == "/" -> sendResponse(out, 200, "text/html; charset=utf-8", MOBILE_HTML)
                method == "POST" && path == "/api/pair" -> handlePair(out, body)
                path.startsWith("/api/") -> {
                    val provided = headers["x-companion-token"] ?: ""
                    if (sessionToken.isBlank() || !MessageDigest.isEqual(provided.toByteArray(), sessionToken.toByteArray())) {
                        sendResponse(out, 401, "application/json", """{"error":"Unauthorized"}""")
                        return
                    }
                    when {
                        method == "GET" && path == "/api/state" -> handleGetState(out)
                        method == "POST" && path == "/api/timer" -> handleSetTimer(out, body)
                        method == "POST" && path == "/api/override" -> handleOverride(out, body)
                        method == "POST" && path == "/api/config" -> handleConfig(out, body)
                        else -> sendResponse(out, 404, "application/json", """{"error":"Not found"}""")
                    }
                }
                else -> sendResponse(out, 404, "text/plain", "Not Found")
            }
        }
    }

    private fun handlePair(out: OutputStream, body: String) {
        if (failedPairAttempts.get() >= 5) {
            sendResponse(out, 429, "application/json", """{"error":"Too many attempts. Restart Phone Setup on TV."}""")
            return
        }
        val code = runCatching { JSONObject(body).optString("code", "").trim() }.getOrDefault("")
        if (pairingCode.isNotBlank() && MessageDigest.isEqual(code.toByteArray(), pairingCode.toByteArray())) {
            failedPairAttempts.set(0)
            sendResponse(out, 200, "application/json", JSONObject().put("token", sessionToken).toString())
        } else {
            failedPairAttempts.incrementAndGet()
            sendResponse(out, 403, "application/json", """{"error":"Invalid pairing code"}""")
        }
    }

    private fun handleGetState(out: OutputStream) {
        val installed = InstalledAppsHelper.loadLaunchableApps(context)
        val rulesByPkg = WellbeingStore.getAllRules(context).associateBy { it.packageName }
        val cfg = WellbeingStore.getGlobalConfig(context)

        val appsArr = JSONArray()
        for (app in installed) {
            val r = rulesByPkg[app.packageName]
            appsArr.put(JSONObject().apply {
                put("packageName", app.packageName)
                put("label", app.label)
                put("limitMinutes", r?.dailyLimitMinutes ?: 0)
                put("usedSeconds", r?.usedSecondsToday ?: 0)
                put("locked", r?.isLockedNow() ?: false)
                put("unlockedToday", r?.unlockedForToday ?: false)
            })
        }

        val resp = JSONObject().apply {
            put("stage1Minutes", cfg.stage1Minutes)
            put("stage2Minutes", cfg.stage2Minutes)
            put("stage2Action", cfg.stage2Action.name)
            put("apps", appsArr)
        }
        sendResponse(out, 200, "application/json", resp.toString())
    }

    private fun handleSetTimer(out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val pkg = obj?.optString("packageName", "")?.trim() ?: ""
        val mins = obj?.optInt("limitMinutes", -1) ?: -1
        if (pkg.isBlank() || pkg == context.packageName || pkg in InstalledAppsHelper.PROTECTED_SYSTEM_PACKAGES || mins < 0 || mins > 720) {
            sendResponse(out, 400, "application/json", """{"error":"Invalid package or limit"}""")
            return
        }
        val label = InstalledAppsHelper.resolveAppLabel(context, pkg)
        WellbeingStore.upsertRule(context, pkg, label, mins, null)
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun handleOverride(out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val pkg = obj?.optString("packageName", "")?.trim() ?: ""
        val mode = obj?.optString("mode", "grace15") ?: "grace15"
        if (pkg.isBlank()) {
            sendResponse(out, 400, "application/json", """{"error":"Invalid package"}""")
            return
        }
        if (mode == "today") {
            WellbeingStore.unlockForRestOfToday(context, pkg)
        } else {
            WellbeingStore.grantGraceMinutes(context, pkg, 15)
        }
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun handleConfig(out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: run {
            sendResponse(out, 400, "application/json", """{"error":"Invalid JSON"}""")
            return
        }
        val current = WellbeingStore.getGlobalConfig(context)
        val s1 = obj.optInt("stage1Minutes", current.stage1Minutes).coerceIn(2, 30)
        val s2 = obj.optInt("stage2Minutes", current.stage2Minutes).coerceIn(1, s1 - 1)
        val action = Stage2Action.fromString(obj.optString("stage2Action", current.stage2Action.name))
        WellbeingStore.saveGlobalConfig(context, current.copy(stage1Minutes = s1, stage2Minutes = s2, stage2Action = action))
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun sendResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val MOBILE_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Zenith TV Companion</title>
<style>
  body { font-family: system-ui, sans-serif; background:#0b0e14; color:#f8fafc; margin:0; padding:16px; }
  .card { background:#151a24; border:1px solid #252e3e; border-radius:14px; padding:14px; margin-bottom:12px; }
  button { background:#3b82f6; color:#fff; border:none; border-radius:10px; padding:8px 12px; font-weight:600; cursor:pointer; }
  button.sec { background:#1e293b; color:#e2e8f0; border:1px solid #334155; }
  input, select { background:#0b0e14; color:#fff; border:1px solid #334155; border-radius:8px; padding:8px; }
  .row { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap; }
  .muted { color:#94a3b8; font-size:12px; }
</style>
</head>
<body>
<h2>Zenith TV Companion</h2>
<div id="pairBox" class="card">
  <p>Enter the 6-digit pairing code displayed on your TV:</p>
  <div class="row">
    <input id="code" type="text" inputmode="numeric" maxlength="6" placeholder="6-digit code" />
    <button onclick="pair()">Connect</button>
  </div>
  <p id="pairErr" class="muted" style="color:#f87171"></p>
</div>
<div id="mainBox" style="display:none">
  <div class="card">
    <div class="row">
      <label>Stage 1 Toast (min): <input id="s1" type="number" min="2" max="30" style="width:60px" /></label>
      <label>Stage 2 Wind-down (min): <input id="s2" type="number" min="1" max="15" style="width:60px" /></label>
      <select id="s2act"><option value="GRAYSCALE">Black &amp; White</option><option value="DIM">50% Dim</option><option value="BANNER_ONLY">Banner Only</option></select>
      <button onclick="saveConfig()">Save Rules</button>
    </div>
  </div>
  <div id="appsList"></div>
</div>
<script>
let token = '';
async function api(path, body) {
  const res = await fetch(path, {
    method: body ? 'POST' : 'GET',
    headers: { 'Content-Type': 'application/json', 'X-Companion-Token': token },
    body: body ? JSON.stringify(body) : undefined
  });
  return res.json();
}
async function pair() {
  const res = await api('/api/pair', { code: document.getElementById('code').value.trim() });
  if (res.token) {
    token = res.token;
    document.getElementById('pairBox').style.display = 'none';
    document.getElementById('mainBox').style.display = 'block';
    loadState();
  } else {
    document.getElementById('pairErr').textContent = res.error || 'Pairing failed';
  }
}
async function loadState() {
  const st = await api('/api/state');
  document.getElementById('s1').value = st.stage1Minutes;
  document.getElementById('s2').value = st.stage2Minutes;
  document.getElementById('s2act').value = st.stage2Action;
  const list = document.getElementById('appsList');
  list.textContent = '';
  (st.apps || []).forEach(app => {
    const card = document.createElement('div');
    card.className = 'card row';
    const left = document.createElement('div');
    const title = document.createElement('strong');
    title.textContent = app.label + (app.locked ? ' (LOCKED)' : '');
    const sub = document.createElement('div');
    sub.className = 'muted';
    sub.textContent = Math.floor(app.usedSeconds / 60) + 'm used · ' + (app.limitMinutes > 0 ? app.limitMinutes + 'm limit' : 'No limit');
    left.appendChild(title);
    left.appendChild(sub);
    const right = document.createElement('div');
    right.className = 'row';
    const inp = document.createElement('input');
    inp.type = 'number'; inp.min = '0'; inp.max = '480'; inp.value = app.limitMinutes; inp.style.width = '68px';
    const saveBtn = document.createElement('button');
    saveBtn.textContent = 'Set (m)';
    saveBtn.onclick = async () => { await api('/api/timer', { packageName: app.packageName, limitMinutes: parseInt(inp.value, 10) || 0 }); loadState(); };
    const graceBtn = document.createElement('button');
    graceBtn.className = 'sec'; graceBtn.textContent = '+15m';
    graceBtn.onclick = async () => { await api('/api/override', { packageName: app.packageName, mode: 'grace15' }); loadState(); };
    right.appendChild(inp); right.appendChild(saveBtn); right.appendChild(graceBtn);
    card.appendChild(left); card.appendChild(right);
    list.appendChild(card);
  });
}
async function saveConfig() {
  await api('/api/config', {
    stage1Minutes: parseInt(document.getElementById('s1').value, 10) || 5,
    stage2Minutes: parseInt(document.getElementById('s2').value, 10) || 1,
    stage2Action: document.getElementById('s2act').value
  });
  loadState();
}
</script>
</body>
</html>"""
    }
}
