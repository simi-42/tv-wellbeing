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

object LocalCompanionServer {

    private const val PORT = 8765
    private val running = AtomicBoolean(false)
    private val failedPairAttempts = AtomicInteger(0)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()
    private var appContext: Context? = null

    var pairingCode: String = ""
        private set
    private var sessionToken: String = ""

    fun start(context: Context): Boolean {
        if (running.get()) return true
        appContext = context.applicationContext
        return try {
            val rng = SecureRandom()
            pairingCode = "%06d".format(rng.nextInt(1_000_000))
            val tokenBytes = ByteArray(24)
            rng.nextBytes(tokenBytes)
            sessionToken = tokenBytes.joinToString("") { "%02x".format(it) }
            failedPairAttempts.set(0)

            val ss = ServerSocket(PORT)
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

    fun getLanBaseUrl(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return "http://${addr.hostAddress}:$PORT"
                    }
                }
            }
            "http://<TV-IP>:$PORT"
        } catch (_: Exception) {
            "http://<TV-IP>:$PORT"
        }
    }

    fun getQrPairUrl(): String = "${getLanBaseUrl()}/?code=$pairingCode"

    private fun extractCookie(cookieHeader: String?, name: String): String {
        if (cookieHeader.isNullOrBlank()) return ""
        return cookieHeader.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")
            ?.trim()
            ?: ""
    }

    private fun isAuthenticated(headers: Map<String, String>): Boolean {
        if (sessionToken.isBlank()) return false
        val cookieToken = extractCookie(headers["cookie"], "zenith_sid")
        val headerToken = headers["x-companion-token"] ?: ""
        val candidate = if (cookieToken.isNotBlank()) cookieToken else headerToken
        if (candidate.isBlank()) return false
        return MessageDigest.isEqual(candidate.toByteArray(), sessionToken.toByteArray())
    }

    private fun handleClient(socket: Socket) {
        val ctx = appContext ?: return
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
                    if (!isAuthenticated(headers)) {
                        sendResponse(out, 401, "application/json", """{"error":"Unauthorized"}""")
                        return
                    }
                    when {
                        method == "GET" && path == "/api/state" -> handleGetState(ctx, out)
                        method == "POST" && path == "/api/timer" -> handleSetTimer(ctx, out, body)
                        method == "POST" && path == "/api/override" -> handleOverride(ctx, out, body)
                        method == "POST" && path == "/api/priority" -> handlePriority(ctx, out, body)
                        method == "POST" && path == "/api/config" -> handleConfig(ctx, out, body)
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
            val cookie = "zenith_sid=$sessionToken; Path=/; HttpOnly; SameSite=Strict; Max-Age=86400"
            sendResponse(out, 200, "application/json", """{"ok":true}""", extraHeader = "Set-Cookie: $cookie\r\n")
        } else {
            failedPairAttempts.incrementAndGet()
            sendResponse(out, 403, "application/json", """{"error":"Invalid pairing code"}""")
        }
    }

    private fun handleGetState(ctx: Context, out: OutputStream) {
        val (priorityApps, otherApps) = InstalledAppsHelper.loadGroupedAndSortedApps(ctx)
        val rulesByPkg = WellbeingStore.getAllRules(ctx).associateBy { it.packageName }
        val cfg = WellbeingStore.getGlobalConfig(ctx)

        val appsArr = JSONArray()
        for (app in (priorityApps + otherApps)) {
            val r = rulesByPkg[app.packageName]
            appsArr.put(JSONObject().apply {
                put("packageName", app.packageName)
                put("label", app.label)
                put("isPriority", app.isPriority)
                put("recentUsageMinutes", app.recentUsageMinutes)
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
            put("bedtimeEnabled", cfg.bedtimeEnabled)
            put("bedtimeForceNow", cfg.bedtimeForceNow)
            put("bedtimeStart", "%02d:%02d".format(cfg.bedtimeStartHour, cfg.bedtimeStartMinute))
            put("bedtimeEnd", "%02d:%02d".format(cfg.bedtimeEndHour, cfg.bedtimeEndMinute))
            put("bedtimeIntensity", cfg.bedtimeIntensity)
            put("apps", appsArr)
        }
        sendResponse(out, 200, "application/json", resp.toString())
    }

    private fun handleSetTimer(ctx: Context, out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val pkg = obj?.optString("packageName", "")?.trim() ?: ""
        val mins = obj?.optInt("limitMinutes", -1) ?: -1
        if (pkg.isBlank() || pkg == ctx.packageName || pkg in InstalledAppsHelper.PROTECTED_SYSTEM_PACKAGES || mins < 0 || mins > 720) {
            sendResponse(out, 400, "application/json", """{"error":"Invalid package or limit"}""")
            return
        }
        val label = InstalledAppsHelper.resolveAppLabel(ctx, pkg)
        WellbeingStore.upsertRule(ctx, pkg, label, mins, null)
        TvWellbeingAccessibilityService.requestImmediateRefresh()
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun handleOverride(ctx: Context, out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val pkg = obj?.optString("packageName", "")?.trim() ?: ""
        val mode = obj?.optString("mode", "grace15") ?: "grace15"
        if (pkg.isBlank()) {
            sendResponse(out, 400, "application/json", """{"error":"Invalid package"}""")
            return
        }
        if (mode == "today") {
            WellbeingStore.unlockForRestOfToday(ctx, pkg)
        } else {
            WellbeingStore.grantGraceMinutes(ctx, pkg, 15)
        }
        TvWellbeingAccessibilityService.requestImmediateRefresh()
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun handlePriority(ctx: Context, out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val pkg = obj?.optString("packageName", "")?.trim() ?: ""
        val pinned = obj?.optBoolean("pinned", true) ?: true
        if (pkg.isBlank() || pkg == ctx.packageName) {
            sendResponse(out, 400, "application/json", """{"error":"Invalid package"}""")
            return
        }
        WellbeingStore.setPriorityOverride(ctx, pkg, pinned)
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun handleConfig(ctx: Context, out: OutputStream, body: String) {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: run {
            sendResponse(out, 400, "application/json", """{"error":"Invalid JSON"}""")
            return
        }
        val cur = WellbeingStore.getGlobalConfig(ctx)
        val s1 = obj.optInt("stage1Minutes", cur.stage1Minutes).coerceIn(2, 30)
        val s2 = obj.optInt("stage2Minutes", cur.stage2Minutes).coerceIn(1, s1 - 1)
        val action = Stage2Action.fromString(obj.optString("stage2Action", cur.stage2Action.name))

        val startParts = obj.optString("bedtimeStart", "").split(":")
        val endParts = obj.optString("bedtimeEnd", "").split(":")
        val startH = startParts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: cur.bedtimeStartHour
        val startM = startParts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: cur.bedtimeStartMinute
        val endH = endParts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: cur.bedtimeEndHour
        val endM = endParts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: cur.bedtimeEndMinute

        WellbeingStore.saveGlobalConfig(
            ctx,
            cur.copy(
                stage1Minutes = s1,
                stage2Minutes = s2,
                stage2Action = action,
                bedtimeEnabled = obj.optBoolean("bedtimeEnabled", cur.bedtimeEnabled),
                bedtimeForceNow = obj.optBoolean("bedtimeForceNow", cur.bedtimeForceNow),
                bedtimeStartHour = startH,
                bedtimeStartMinute = startM,
                bedtimeEndHour = endH,
                bedtimeEndMinute = endM,
                bedtimeIntensity = obj.optInt("bedtimeIntensity", cur.bedtimeIntensity).coerceIn(10, 85)
            )
        )
        TvWellbeingAccessibilityService.requestImmediateRefresh()
        sendResponse(out, 200, "application/json", """{"ok":true}""")
    }

    private fun sendResponse(
        out: OutputStream,
        status: Int,
        contentType: String,
        body: String,
        extraHeader: String = ""
    ) {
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
            extraHeader +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private const val MOBILE_HTML = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Zenith TV Companion</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, sans-serif; background:#0b0e14; color:#f8fafc; margin:0; padding:16px; max-width:640px; margin-inline:auto; }
  h2 { margin: 4px 0 14px; font-size:20px; }
  h3 { margin: 14px 0 8px; font-size:14px; color:#93c5fd; text-transform:uppercase; letter-spacing:0.04em; }
  .card { background:#151a24; border:1px solid #252e3e; border-radius:14px; padding:14px; margin-bottom:10px; }
  .card.locked { border-color:#7f1d1d; opacity:0.82; }
  button { background:#3b82f6; color:#fff; border:none; border-radius:10px; padding:8px 11px; font-weight:600; cursor:pointer; font-size:13px; }
  button.sec { background:#1e293b; color:#e2e8f0; border:1px solid #334155; }
  button.green { background:#10b981; color:#052e16; }
  input, select { background:#0b0e14; color:#fff; border:1px solid #334155; border-radius:8px; padding:8px; font-size:14px; }
  .row { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap; }
  .col { display:flex; flex-direction:column; gap:10px; }
  .muted { color:#94a3b8; font-size:12px; }
  label { font-size:13px; color:#cbd5e1; display:flex; align-items:center; gap:6px; }
</style>
</head>
<body>
<h2>Zenith TV Companion</h2>
<div id="pairBox" class="card" style="display:none">
  <p style="margin-top:0">Enter the 6-digit pairing code shown on your TV:</p>
  <div class="row">
    <input id="code" type="text" inputmode="numeric" maxlength="6" placeholder="6-digit code" />
    <button onclick="pair()">Connect</button>
  </div>
  <p id="pairErr" class="muted" style="color:#f87171;margin-bottom:0"></p>
</div>

<div id="mainBox" style="display:none">
  <div class="card col">
    <h3 style="margin-top:0;color:#fb923c">Bedtime Mode (Whole-TV Warm / Red Light Filter)</h3>
    <div class="row">
      <label><input id="btEn" type="checkbox" onchange="saveConfig(true)" /> Scheduled Bedtime</label>
      <label><input id="btForce" type="checkbox" onchange="saveConfig(true)" /> Force ON Now (Live)</label>
    </div>
    <div class="row">
      <label>Start: <input id="btStart" type="time" value="21:00" onchange="saveConfig(true)" /></label>
      <label>End: <input id="btEnd" type="time" value="07:00" onchange="saveConfig(true)" /></label>
    </div>
    <div class="row">
      <label style="flex:1">Red / Warmth Intensity (<span id="btIntVal">45</span>%):
        <input id="btInt" type="range" min="10" max="85" step="5" value="45" style="flex:1"
          oninput="document.getElementById('btIntVal').textContent=this.value"
          onchange="saveConfig(true)" />
      </label>
    </div>
  </div>

  <div class="card col">
    <h3 style="margin-top:0">2-Stage Warning Rules</h3>
    <div class="row">
      <label>Stage 1 Toast (m): <input id="s1" type="number" min="2" max="30" style="width:64px" /></label>
      <label>Stage 2 Wind-down (m): <input id="s2" type="number" min="1" max="15" style="width:64px" /></label>
      <select id="s2act">
        <option value="GRAYSCALE">Black &amp; White</option>
        <option value="DIM">50% Dim</option>
        <option value="BANNER_ONLY">Banner Only</option>
      </select>
    </div>
    <button class="green" onclick="saveConfig(false)">Save All Settings</button>
    <span id="saveMsg" class="muted"></span>
  </div>

  <h3>Priority &amp; Timed Apps</h3>
  <div id="prioAppsList"></div>

  <h3 style="color:#94a3b8">Other Installed Apps (By Usage)</h3>
  <div id="otherAppsList"></div>
</div>

<script>
async function api(path, body) {
  const res = await fetch(path, {
    method: body ? 'POST' : 'GET',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined
  });
  const data = await res.json().catch(() => ({}));
  return { ok: res.ok, status: res.status, data };
}

async function pair(explicitCode) {
  const codeVal = (explicitCode || document.getElementById('code').value || '').trim();
  if (!codeVal) return;
  const r = await api('/api/pair', { code: codeVal });
  if (r.ok) {
    if (window.location.search) {
      window.history.replaceState({}, '', '/');
    }
    document.getElementById('pairBox').style.display = 'none';
    document.getElementById('mainBox').style.display = 'block';
    loadState();
  } else {
    document.getElementById('pairBox').style.display = 'block';
    document.getElementById('pairErr').textContent = r.data.error || 'Pairing failed';
  }
}

function buildAppCard(app) {
  const card = document.createElement('div');
  card.className = 'card row' + (app.locked ? ' locked' : '');
  const left = document.createElement('div');
  const title = document.createElement('strong');
  title.textContent = app.label + (app.locked ? ' (PAUSED)' : '');
  const sub = document.createElement('div');
  sub.className = 'muted';
  const usageTxt = Math.floor(app.usedSeconds / 60) + 'm today';
  const recentTxt = app.recentUsageMinutes > 0 ? ' · ' + app.recentUsageMinutes + 'm (14d)' : '';
  const limitTxt = app.limitMinutes > 0 ? ' · ' + app.limitMinutes + 'm limit' : ' · No limit';
  sub.textContent = usageTxt + recentTxt + limitTxt;
  left.appendChild(title);
  left.appendChild(sub);

  const right = document.createElement('div');
  right.className = 'row';
  const inp = document.createElement('input');
  inp.type = 'number'; inp.min = '0'; inp.max = '480'; inp.value = app.limitMinutes; inp.style.width = '64px';
  const saveBtn = document.createElement('button');
  saveBtn.textContent = 'Set';
  saveBtn.onclick = async () => { await api('/api/timer', { packageName: app.packageName, limitMinutes: parseInt(inp.value, 10) || 0 }); loadState(); };
  const graceBtn = document.createElement('button');
  graceBtn.className = 'sec'; graceBtn.textContent = '+15m';
  graceBtn.onclick = async () => { await api('/api/override', { packageName: app.packageName, mode: 'grace15' }); loadState(); };
  const unlockBtn = document.createElement('button');
  unlockBtn.className = 'sec'; unlockBtn.textContent = 'Unlock';
  unlockBtn.onclick = async () => { await api('/api/override', { packageName: app.packageName, mode: 'today' }); loadState(); };
  const pinBtn = document.createElement('button');
  pinBtn.className = 'sec';
  pinBtn.textContent = app.isPriority ? 'Unpin' : 'Pin';
  pinBtn.onclick = async () => { await api('/api/priority', { packageName: app.packageName, pinned: !app.isPriority }); loadState(); };
  right.appendChild(inp); right.appendChild(saveBtn); right.appendChild(graceBtn); right.appendChild(unlockBtn); right.appendChild(pinBtn);
  card.appendChild(left); card.appendChild(right);
  return card;
}

async function loadState() {
  const r = await api('/api/state');
  if (!r.ok) {
    document.getElementById('mainBox').style.display = 'none';
    document.getElementById('pairBox').style.display = 'block';
    return false;
  }
  const st = r.data;
  document.getElementById('pairBox').style.display = 'none';
  document.getElementById('mainBox').style.display = 'block';
  document.getElementById('s1').value = st.stage1Minutes;
  document.getElementById('s2').value = st.stage2Minutes;
  document.getElementById('s2act').value = st.stage2Action;
  document.getElementById('btEn').checked = !!st.bedtimeEnabled;
  document.getElementById('btForce').checked = !!st.bedtimeForceNow;
  document.getElementById('btStart').value = st.bedtimeStart || '21:00';
  document.getElementById('btEnd').value = st.bedtimeEnd || '07:00';
  document.getElementById('btInt').value = st.bedtimeIntensity || 45;
  document.getElementById('btIntVal').textContent = st.bedtimeIntensity || 45;

  const prioList = document.getElementById('prioAppsList');
  const otherList = document.getElementById('otherAppsList');
  prioList.textContent = '';
  otherList.textContent = '';

  (st.apps || []).forEach(app => {
    const card = buildAppCard(app);
    if (app.isPriority) prioList.appendChild(card);
    else otherList.appendChild(card);
  });
  return true;
}

async function saveConfig(silent) {
  await api('/api/config', {
    stage1Minutes: parseInt(document.getElementById('s1').value, 10) || 5,
    stage2Minutes: parseInt(document.getElementById('s2').value, 10) || 1,
    stage2Action: document.getElementById('s2act').value,
    bedtimeEnabled: document.getElementById('btEn').checked,
    bedtimeForceNow: document.getElementById('btForce').checked,
    bedtimeStart: document.getElementById('btStart').value,
    bedtimeEnd: document.getElementById('btEnd').value,
    bedtimeIntensity: parseInt(document.getElementById('btInt').value, 10) || 45
  });
  document.getElementById('saveMsg').textContent = silent ? 'Applied live to TV!' : 'Saved! TV updated immediately.';
  setTimeout(() => { document.getElementById('saveMsg').textContent = ''; }, 2500);
}

(async function boot() {
  const ok = await loadState();
  if (ok) return;
  const params = new URLSearchParams(window.location.search);
  const qrCode = params.get('code');
  if (qrCode) {
    document.getElementById('code').value = qrCode;
    await pair(qrCode);
  }
})();
</script>
</body>
</html>"""
}
