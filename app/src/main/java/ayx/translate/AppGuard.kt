package ayx.translate

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.os.Process
import android.provider.Settings
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Runtime integrity, anti-tamper, proxy guard & string-hiding vault.
 * All backend endpoints and security constants stay XOR-masked in bytecode.
 */
internal object AppGuard {
    private val API_BASE = intArrayOf(50, 13, 236, 199, 165, 207, 59, 28, 59, 28, 241, 214, 182, 195, 101, 69, 101, 8, 248, 206, 233, 132, 125, 91, 46, 0, 244, 250) // k=0x5A
    private val UNLOCK_WEB = intArrayOf(84, 47, 14, 233, 203, 237, 217, 58, 93, 62, 19, 232, 200, 225, 135, 99, 3, 63, 24, 232, 198, 180, 138, 100, 80, 38) // k=0x3C
    private val PKG_NAME = intArrayOf(16, 233, 215, 224, 153, 126, 74, 36, 26, 228, 198, 178, 128) // k=0x71
    private val EP_CONFIG = intArrayOf(6, 43, 8, 232, 195, 173, 132) // k=0x29
    private val EP_RELEASE = intArrayOf(107, 17, 231, 205, 165, 190, 141, 120) // k=0x44
    private val EP_NOTIFS = intArrayOf(76, 236, 206, 180, 182, 152, 116, 95, 58, 14, 240, 215, 185, 133) // k=0x63
    private val EP_START = intArrayOf(48, 75, 51, 16, 244, 217, 178, 215, 100, 66, 52, 6, 231) // k=0x1F
    private val EP_VERIFY = intArrayOf(125, 4, 254, 195, 161, 142, 103, 4, 60, 12, 250, 206, 160, 156) // k=0x52
    private val EP_STATUS = intArrayOf(66, 249, 197, 166, 134, 107, 76, 105, 22, 240, 194, 182, 148, 115) // k=0x6D
    private val EP_DEV_SYNC = intArrayOf(1, 41, 9, 253, 195, 170, 141, 40, 85, 60, 10, 224) // k=0x2E
    private val SCHEME = intArrayOf(52, 5, 247, 193, 166, 140, 117, 82, 94, 48, 14, 240, 218, 174, 156) // k=0x47
    private val SIGN_SEED = intArrayOf(96, 6, 46, 217, 226, 143, 180, 84, 116, 28, 88, 215, 224, 147, 164, 86, 103, 29, 42, 197, 198, 225, 239, 204, 41, 12) // k=0x33

    private fun d(data: IntArray, key: Int): String {
        val out = ByteArray(data.size)
        for (i in data.indices) {
            out[i] = ((data[i] xor ((key + i * 31) and 0xFF)) and 0xFF).toByte()
        }
        return String(out, Charsets.UTF_8)
    }

    fun apiBase(): String = d(API_BASE, 0x5A)
    fun unlockWebUrl(): String = d(UNLOCK_WEB, 0x3C)
    fun expectedPkg(): String = d(PKG_NAME, 0x71)
    fun epConfig(): String = d(EP_CONFIG, 0x29)
    fun epRelease(): String = d(EP_RELEASE, 0x44)
    fun epNotifs(): String = d(EP_NOTIFS, 0x63)
    fun epStart(): String = d(EP_START, 0x1F)
    fun epVerify(): String = d(EP_VERIFY, 0x52)
    fun epStatus(): String = d(EP_STATUS, 0x6D)
    fun epDevSync(): String = d(EP_DEV_SYNC, 0x2E)
    fun unlockScheme(): String = d(SCHEME, 0x47)
    fun signSeed(): String = d(SIGN_SEED, 0x33)

    private val rng = SecureRandom()

    fun randomHex(bytes: Int = 16): String {
        val b = ByteArray(bytes)
        rng.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(input: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }

    fun hmacSha256(key: String, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun deviceHash(ctx: Context): String {
        val aid = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        return sha256Hex("${aid}:${ctx.packageName}:${signSeed()}".toByteArray(Charsets.UTF_8)).take(32)
    }

    fun isProxyActive(): Boolean {
        val h1 = System.getProperty("http.proxyHost").orEmpty()
        val h2 = System.getProperty("https.proxyHost").orEmpty()
        return h1.isNotBlank() || h2.isNotBlank()
    }

    private fun decodeSigPin(): String {
        val masked = BuildConfig.SIG_PIN
        if (masked.length != 128) return ""
        val sb = StringBuilder(64)
        for (i in 0 until 64) {
            val v = masked.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return ""
            sb.append((v xor ((0x4D + i * 19) and 0xFF)).toChar())
        }
        return sb.toString()
    }

    private fun constantTimeEq(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    @Suppress("DEPRECATION")
    private fun currentSignerSha256(ctx: Context): String {
        return runCatching {
            val pm = ctx.packageManager
            val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo
                val sigs = if (si != null && si.hasMultipleSigners()) si.apkContentsSigners else si?.signingCertificateHistory
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return@runCatching ""
            sha256Hex(bytes)
        }.getOrDefault("")
    }

    private fun hasTracerOrHooks(): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        val tracerHit = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("TracerPid:") }
                    ?.substringAfter(":")
                    ?.trim()
                    ?.toIntOrNull()
                    ?.let { it != 0 } ?: false
            }
        }.getOrDefault(false)
        if (tracerHit) return true

        val needles = arrayOf("frida", "xposed", "lsposed", "edxposed", "substrate", "libinject")
        return runCatching {
            File("/proc/self/maps").useLines { lines ->
                lines.any { line ->
                    val l = line.lowercase()
                    needles.any { l.contains(it) }
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Enforces bank/UPI-grade anti-tamper on release builds:
     * - Package name lock (blocks cloning/repackaging)
     * - CI-injected signing certificate SHA-256 pin (crashes any resigned/modded APK)
     * - Debuggable flag / active debugger / ptrace / Frida / Xposed / LSPosed detection
     */
    fun verify(ctx: Context) {
        if (BuildConfig.DEBUG) return
        val pkgBad = ctx.packageName != expectedPkg()
        val dbgFlag = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val pin = decodeSigPin()
        val sigBad = pin.isNotEmpty() && !constantTimeEq(currentSignerSha256(ctx), pin)
        val hookBad = hasTracerOrHooks()
        if (pkgBad || dbgFlag || sigBad || hookBad) {
            failClosed()
        }
    }

    private fun failClosed(): Nothing {
        runCatching { Process.killProcess(Process.myPid()) }
        runCatching { Runtime.getRuntime().halt(1) }
        throw SecurityException()
    }
}
