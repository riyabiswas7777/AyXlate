package ayx.translate

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ReleaseHighlight(
    val title: String,
    val desc: String = "",
    val icon: String = "spark",
)

data class RemoteRelease(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String,
    val releasedAt: String,
    val forceUpdate: Boolean,
    val highlights: List<ReleaseHighlight>,
)

data class RemoteNotification(
    val id: String,
    val title: String,
    val body: String,
    val url: String = "",
)

data class UnlockStartResult(
    val ok: Boolean,
    val sessionId: String = "",
    val launchUrl: String = "",
    val stepDurations: List<Int> = emptyList(),
    val error: String = "",
)

data class UnlockVerifyResult(
    val verified: Boolean,
    val unlockMinutes: Int = 0,
    val expiresAtMs: Long = 0L,
    val message: String = "",
)

/**
 * Secured backend sync & 3-step server-verified unlock client.
 * - All URLs/endpoints decoded transiently via AppGuard (zero plaintext strings in DEX).
 * - Blocks proxy/MITM interception & enforces HTTPS system-CA trust.
 * - HMAC-SHA256 signed handshakes on unlock start & verification.
 * - Dynamic background sync interval controlled by admin panel (syncIntervalMinutes).
 */
object BackendClient {
    private const val CHANNEL_PUSH = "st_push"
    private const val CHANNEL_UNLOCK = "st_unlock"

    val latestRelease = mutableStateOf<RemoteRelease?>(null)
    val announcements = mutableStateListOf<RemoteNotification>()

    private fun openSecureConn(fullUrl: String, method: String, body: JSONObject? = null): HttpURLConnection? {
        if (!fullUrl.startsWith("https://") || AppGuard.isProxyActive()) return null
        val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 9_000
            readTimeout = 11_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ScreenTranslate/${BuildConfig.VERSION_NAME}")
            setRequestProperty("X-App-Pkg", AppGuard.expectedPkg())
            val ts = System.currentTimeMillis().toString()
            setRequestProperty("X-App-Ts", ts)
            val payload = body?.toString().orEmpty()
            setRequestProperty("X-App-Sig", AppGuard.hmacSha256(AppGuard.signSeed(), "$method|$ts|$payload"))
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload) }
            }
        }
        return conn
    }

    private fun httpGetJson(path: String): JSONObject? = runCatching {
        val conn = openSecureConn("${AppGuard.apiBase()}$path", "GET") ?: return@runCatching null
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun httpPostJson(path: String, body: JSONObject): JSONObject? = runCatching {
        val conn = openSecureConn("${AppGuard.apiBase()}$path", "POST", body) ?: return@runCatching null
        try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (text.isBlank()) null else JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    suspend fun syncAll(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val cfg = httpGetJson(AppGuard.epConfig())
        if (cfg != null) {
            val arr = cfg.optJSONArray("stepDurations")
            val steps = ArrayList<Int>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val v = arr.optInt(i, 0)
                    if (v in 5..180) steps.add(v)
                }
            }
            if (steps.isEmpty()) {
                val single = cfg.optInt("adWatchSec", 0)
                if (single > 0) {
                    val part = (single / 3).coerceIn(10, 120)
                    steps.addAll(listOf(part, part, (single - part * 2).coerceIn(10, 120)))
                }
            }
            val oldSync = AppPrefs.syncIntervalMinutes.intValue
            val newSync = cfg.optInt("syncIntervalMinutes", oldSync).coerceIn(15, 1440)
            AppPrefs.applyRemoteAdConfig(
                enabled = cfg.optBoolean("adEnabled", AppPrefs.adEnabled.value),
                url = cfg.optString("adUrl", AppGuard.unlockWebUrl()),
                steps = steps,
                unlockMin = cfg.optInt("unlockMinutes", AppPrefs.unlockMinutes.intValue),
                syncMin = newSync,
                nextAdAtMs = cfg.optLong("nextAdAtMs", 0L),
                forceLock = cfg.optBoolean("forceLock", false),
                freeTrialMin = cfg.optInt("freeTrialMinutes", AppPrefs.freeTrialMinutes.intValue),
            )
            if (newSync != oldSync) scheduleBackgroundSync(ctx, newSync, replace = true)
        }
        val devOk = syncDeviceState(ctx)
        val rel = fetchRelease()
        val notifOk = syncNotifications(ctx)
        cfg != null || devOk || rel != null || notifOk
    }

    /**
     * Authoritative device-bound state sync (survives Clear Data & Uninstall/Reinstall!).
     * Sends salted deviceHash (derived from ANDROID_ID) + install info so the server
     * returns the true remaining unlockedUntilMs (or 0 if expired/trial already used).
     */
    suspend fun syncDeviceState(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        if (AppGuard.isProxyActive()) return@withContext false
        val dev = AppGuard.deviceHash(ctx)
        val ts = System.currentTimeMillis()
        val firstInstall = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
        }.getOrDefault(ts)
        val req = JSONObject().apply {
            put("deviceHash", dev)
            put("pkg", AppGuard.expectedPkg())
            put("versionCode", BuildConfig.VERSION_CODE)
            put("firstInstallTimeMs", firstInstall)
            put("localUnlockedUntilMs", AppPrefs.unlockedUntilMs.longValue)
            put("freeTrialMinutes", AppPrefs.freeTrialMinutes.intValue)
            put("ts", ts)
            put("sig", AppGuard.hmacSha256(AppGuard.signSeed(), "$dev|$ts|$firstInstall"))
        }
        val resp = httpPostJson(AppGuard.epDevSync(), req) ?: return@withContext false
        if (resp.has("unlockedUntilMs")) {
            val serverUntil = resp.optLong("unlockedUntilMs", 0L)
            val forceLock = resp.optBoolean("forceLock", AppPrefs.backendForceLock.value)
            AppPrefs.applyServerDeviceState(serverUntil, forceLock)
            return@withContext true
        }
        false
    }

    suspend fun fetchRelease(): RemoteRelease? = withContext(Dispatchers.IO) {
        val o = httpGetJson(AppGuard.epRelease()) ?: return@withContext null
        val code = o.optInt("versionCode", 0)
        if (code <= 0) return@withContext null
        val hArr = o.optJSONArray("highlights")
        val hList = ArrayList<ReleaseHighlight>()
        if (hArr != null) {
            for (i in 0 until hArr.length()) {
                val h = hArr.optJSONObject(i) ?: continue
                val t = h.optString("title").trim()
                if (t.isNotEmpty()) {
                    hList.add(ReleaseHighlight(t, h.optString("desc").trim(), h.optString("icon", "spark").trim()))
                }
            }
        }
        val rel = RemoteRelease(
            versionCode = code,
            versionName = o.optString("versionName", BuildConfig.VERSION_NAME),
            apkUrl = o.optString("apkUrl", AppGuard.unlockWebUrl()),
            changelog = o.optString("changelog", ""),
            releasedAt = o.optString("releasedAt", ""),
            forceUpdate = o.optBoolean("forceUpdate", false),
            highlights = hList,
        )
        latestRelease.value = rel
        rel
    }

    /**
     * Initiates a signed 3-step ad unlock session with the backend.
     */
    suspend fun startUnlockSession(ctx: Context): UnlockStartResult = withContext(Dispatchers.IO) {
        if (AppGuard.isProxyActive()) {
            return@withContext UnlockStartResult(false, error = "Disable proxy/VPN interception and retry")
        }
        val dev = AppGuard.deviceHash(ctx)
        val nonce = AppGuard.randomHex(16)
        val ts = System.currentTimeMillis()
        val req = JSONObject().apply {
            put("deviceHash", dev)
            put("nonce", nonce)
            put("ts", ts)
            put("pkg", AppGuard.expectedPkg())
            put("sig", AppGuard.hmacSha256(AppGuard.signSeed(), "$dev|$nonce|$ts"))
        }
        val resp = httpPostJson(AppGuard.epStart(), req)
        if (resp != null && resp.optString("sessionId").isNotBlank()) {
            val sid = resp.optString("sessionId")
            val steps = ArrayList<Int>()
            resp.optJSONArray("stepDurations")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optInt(i, 0)
                    if (v in 5..180) steps.add(v)
                }
            }
            if (steps.isNotEmpty()) {
                AppPrefs.applyRemoteAdConfig(
                    enabled = AppPrefs.adEnabled.value,
                    url = resp.optString("url", AppPrefs.adUrl.value.ifBlank { AppGuard.unlockWebUrl() }),
                    steps = steps,
                    unlockMin = resp.optInt("unlockMinutes", AppPrefs.unlockMinutes.intValue),
                    syncMin = resp.optInt("syncIntervalMinutes", AppPrefs.syncIntervalMinutes.intValue),
                    nextAdAtMs = AppPrefs.nextAdAfterMs.longValue,
                    forceLock = AppPrefs.backendForceLock.value,
                )
            }
            val rawUrl = resp.optString("url").ifBlank { AppGuard.unlockWebUrl() }
            val sep = if (rawUrl.contains("?")) "&" else "?"
            val finalUrl = if (rawUrl.contains("sid=")) rawUrl else "$rawUrl${sep}sid=${Uri.encode(sid)}&d=${Uri.encode(dev)}"
            AppPrefs.setPendingSession(sid)
            return@withContext UnlockStartResult(true, sid, finalUrl, steps.ifEmpty { AppPrefs.stepDurations.toList() })
        }
        // Fail closed when server refuses or hasn't deployed /unlock/start yet (no fake local bypass!)
        val msg = resp?.optJSONObject("error")?.optString("message").orEmpty()
            .ifBlank { "Unlock server not ready yet — please try again shortly" }
        UnlockStartResult(false, error = msg)
    }

    /**
     * Verifies a completed 3-step ad unlock directly with the backend.
     * On success: adds exact backend unlockMinutes + fires Android status-bar notification!
     */
    suspend fun verifyUnlockSession(
        ctx: Context,
        sessionId: String,
        code: String = "",
    ): UnlockVerifyResult = withContext(Dispatchers.IO) {
        if (sessionId.isBlank()) return@withContext UnlockVerifyResult(false, message = "No active session")
        if (AppGuard.isProxyActive()) {
            return@withContext UnlockVerifyResult(false, message = "Disable proxy/VPN interception")
        }
        val dev = AppGuard.deviceHash(ctx)
        val ts = System.currentTimeMillis()
        val req = JSONObject().apply {
            put("sessionId", sessionId)
            put("deviceHash", dev)
            put("code", code)
            put("ts", ts)
            put("sig", AppGuard.hmacSha256(AppGuard.signSeed(), "$sessionId|$dev|$code|$ts"))
        }
        val resp = httpPostJson(AppGuard.epVerify(), req)
            ?: return@withContext UnlockVerifyResult(false, message = "Waiting for server verification…")

        if (resp.optBoolean("verified", false)) {
            val mins = resp.optInt("unlockMinutes", AppPrefs.unlockMinutes.intValue).coerceIn(5, 14400)
            val exp = resp.optLong("expiresAtMs", 0L)
            AppPrefs.grantVerifiedUnlock(mins, exp)
            postUnlockSuccessNotification(ctx, mins, AppPrefs.unlockedUntilMs.longValue)
            return@withContext UnlockVerifyResult(
                verified = true,
                unlockMinutes = mins,
                expiresAtMs = AppPrefs.unlockedUntilMs.longValue,
                message = "Unlocked ${AppPrefs.formatDuration(mins)}!",
            )
        }
        val msg = resp.optString("message").ifBlank {
            resp.optJSONObject("error")?.optString("message").orEmpty()
        }.ifBlank { "Complete all 3 ad steps in browser first" }
        UnlockVerifyResult(false, message = msg)
    }

    suspend fun syncNotifications(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val o = httpGetJson(AppGuard.epNotifs()) ?: return@withContext false
        val arr = o.optJSONArray("items") ?: return@withContext true
        val parsed = ArrayList<RemoteNotification>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i) ?: continue
            val id = n.optString("id").trim()
            val title = n.optString("title").trim()
            val body = n.optString("body").trim()
            if (id.isNotEmpty() && title.isNotEmpty()) {
                parsed.add(RemoteNotification(id, title, body, n.optString("url").trim()))
            }
        }
        announcements.clear()
        announcements.addAll(parsed)
        for (n in parsed) {
            if (!AppPrefs.seenNotifIds.contains(n.id)) {
                postNotification(ctx, n)
                AppPrefs.markNotifSeen(n.id)
            }
        }
        true
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PUSH, "Screen Translate Updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "App releases and backend announcements"
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_UNLOCK, "Unlock Status", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Alerts when 3-step ad verification completes and timer is added"
                },
            )
        }
    }

    fun postUnlockSuccessNotification(ctx: Context, addedMinutes: Int, expiresAtMs: Long) {
        runCatching {
            ensureChannel(ctx)
            val untilStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(expiresAtMs))
            val durStr = AppPrefs.formatDuration(addedMinutes)
            val body = "All 3 ad steps verified. +$durStr added (active until $untilStr)."
            val pi = PendingIntent.getActivity(
                ctx,
                9102,
                Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(ctx, CHANNEL_UNLOCK)
                .setSmallIcon(R.drawable.ic_notif_translate)
                .setContentTitle("Screen Translate Unlocked")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(9102, notif)
        }
    }

    private fun postNotification(ctx: Context, n: RemoteNotification) {
        runCatching {
            ensureChannel(ctx)
            val intent = if (n.url.startsWith("https://")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(n.url))
            } else {
                Intent(ctx, MainActivity::class.java)
            }
            val pi = PendingIntent.getActivity(
                ctx,
                n.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(ctx, CHANNEL_PUSH)
                .setSmallIcon(R.drawable.ic_notif_translate)
                .setContentTitle(n.title)
                .setContentText(n.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(n.id.hashCode(), notif)
        }
    }

    fun scheduleBackgroundSync(
        ctx: Context,
        intervalMinutes: Int = AppPrefs.syncIntervalMinutes.intValue,
        replace: Boolean = false,
    ) {
        runCatching {
            val safeMin = intervalMinutes.coerceIn(15, 1440).toLong()
            val req = PeriodicWorkRequestBuilder<ReleaseCheckWorker>(safeMin, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(
                "st_sync",
                if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        }
    }
}

class ReleaseCheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        AppGuard.verify(applicationContext)
        AppPrefs.init(applicationContext)
        return runCatching {
            kotlinx.coroutines.runBlocking { BackendClient.syncAll(applicationContext) }
            Result.success()
        }.getOrElse { Result.retry() }
    }
}
