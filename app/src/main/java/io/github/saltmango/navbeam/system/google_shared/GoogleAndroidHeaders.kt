package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import android.content.pm.PackageManager
import io.github.saltmango.navbeam.core.AppLog
import java.security.MessageDigest
import java.util.Locale

/**
 * Android package and uppercase SHA-1 signing certificate headers (`X-Android-Package` /
 * `X-Android-Cert`) sent on Google Web Service requests so keys restricted to Android apps
 * in Google Cloud Console work for routing as well as the Maps/Places SDKs.
 */
data class GoogleAndroidAppIdentity(
    val packageName: String,
    val sha1Hex: String,
)

object GoogleAndroidHeaders {
    private const val TAG = "GoogleAndroidHeaders"

    @Volatile
    private var cached: GoogleAndroidAppIdentity? = null

    @Volatile
    private var resolved = false

    fun resolve(context: Context): GoogleAndroidAppIdentity? {
        if (resolved) return cached
        val identity = computeIdentity(context.applicationContext ?: context)
        cached = identity
        resolved = true
        return identity
    }

    internal fun computeIdentity(context: Context): GoogleAndroidAppIdentity? {
        val packageName = context.packageName.takeIf { it.isNotBlank() } ?: return null
        return try {
            val pkgInfo = context.packageManager.getPackageInfo(
                packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            val signingInfo = pkgInfo.signingInfo ?: return null
            val signers = signingInfo.apkContentsSigners
                ?.takeIf { it.isNotEmpty() }
                ?: signingInfo.signingCertificateHistory
            val certBytes = signers?.firstOrNull()?.toByteArray() ?: return null
            val sha1 = sha1HexUppercase(certBytes)
            GoogleAndroidAppIdentity(packageName = packageName, sha1Hex = sha1)
        } catch (e: Exception) {
            AppLog.w(TAG, "Unable to resolve signing certificate for Google API headers: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun sha1HexUppercase(certBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.ROOT, "%02X", b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
