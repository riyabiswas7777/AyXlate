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

/**
 * Syncs AyXlate ad-watch schedule, APK release info, and remote push announcements
 * from https://api.imayx.in/api/ayxlate/... (safe offline degradation when backend is unreachable).
 */
object BackendClient {
    const val API_BASE = "https://api.imayx.in/api/ayxlate"
    private const val CHANNEL_PUSH = "ayxlate_push"

    val latestRelease = mutableStateOf<RemoteRelease?>(null)
    val announcements = mutableStateListOf<RemoteNotification>()

    private fun httpGetJson(url: String): JSONObject? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ScreenTranslate/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    suspend fun syncAll(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val cfg = httpGetJson("$API_BASE/config")
        if (cfg != null) {
            AppPrefs.applyRemoteAdConfig(
                enabled = cfg.optBoolean("adEnabled", AppPrefs.adEnabled.value),
                url = cfg.optString("adUrl", AppPrefs.adUrl.value),
                watchSec = cfg.optInt("adWatchSec", AppPrefs.adWatchSeconds.intValue),
                unlockMin = cfg.optInt("unlockMinutes", AppPrefs.unlockMinutes.intValue),
                nextAdAtMs = cfg.optLong("nextAdAtMs", 0L),
                forceLock = cfg.optBoolean("forceLock", false),
            )
        }
        val rel = fetchRelease()
        val notifOk = syncNotifications(ctx)
        cfg != null || rel != null || notifOk
    }

    suspend fun fetchRelease(): RemoteRelease? = withContext(Dispatchers.IO) {
        val o = httpGetJson("$API_BASE/release") ?: return@withContext null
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
            apkUrl = o.optString("apkUrl", "https://imayx.in/ayxlate"),
            changelog = o.optString("changelog", ""),
            releasedAt = o.optString("releasedAt", ""),
            forceUpdate = o.optBoolean("forceUpdate", false),
            highlights = hList,
        )
        latestRelease.value = rel
        rel
    }

    suspend fun syncNotifications(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val o = httpGetJson("$API_BASE/notifications") ?: return@withContext false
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
            val ch = NotificationChannel(CHANNEL_PUSH, "Screen Translate Updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "App releases and backend announcements"
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun postNotification(ctx: Context, n: RemoteNotification) {
        runCatching {
            ensureChannel(ctx)
            val intent = if (n.url.startsWith("http")) {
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
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(n.title)
                .setContentText(n.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(n.id.hashCode(), notif)
        }
    }

    fun scheduleBackgroundSync(ctx: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<ReleaseCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(
                "ayxlate_sync",
                ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        }
    }
}

class ReleaseCheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        AppPrefs.init(applicationContext)
        return runCatching {
            kotlinx.coroutines.runBlocking { BackendClient.syncAll(applicationContext) }
            Result.success()
        }.getOrElse { Result.retry() }
    }
}
