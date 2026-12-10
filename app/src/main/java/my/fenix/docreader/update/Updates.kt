package my.fenix.docreader.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import my.fenix.docreader.appGraph
import my.fenix.docreader.domain.ApkVerdict
import my.fenix.docreader.domain.ApkVerifier
import my.fenix.docreader.domain.Fingerprints
import my.fenix.docreader.domain.ReleaseFeed
import my.fenix.docreader.domain.ReleaseInfo
import my.fenix.docreader.domain.UpdateErrors
import my.fenix.docreader.domain.UpdateFailure
import my.fenix.docreader.domain.UpdateSource
import my.fenix.docreader.domain.UpdateUrls
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

class UpdateCheckException(val failure: UpdateFailure) : IOException(failure.name)

/** The app's only network code: anonymous reads of this repository's GitHub Releases. No token, no analytics. */
object ReleaseClient {
    fun list(): List<ReleaseInfo> {
        val conn = try {
            URL(UpdateSource.RELEASES_API).openConnection() as HttpsURLConnection
        } catch (e: Exception) {
            throw UpdateCheckException(UpdateFailure.NETWORK)
        }
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "DocReader")
            val code = try {
                conn.responseCode
            } catch (e: IOException) {
                throw UpdateCheckException(UpdateFailure.NETWORK)
            }
            if (code != 200) throw UpdateCheckException(UpdateErrors.classify(code))
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return ReleaseFeed.parse(body)
        } finally {
            conn.disconnect()
        }
    }

    /** Downloads to [dest] following GitHub redirects; every hop must be a trusted https host. Returns SHA-256 hex. */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit): String {
        var current = url
        repeat(6) {
            if (!UpdateUrls.isTrusted(current)) throw IOException("untrusted")
            val conn = URL(current).openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "DocReader")
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location") ?: throw IOException("redirect")
                    current = URL(URL(current), next).toString()
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) throw IOException("http $code")
                val length = conn.contentLengthLong
                if (length > UpdateSource.MAX_APK_BYTES) throw IOException("too_large")
                dest.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                conn.inputStream.use { input ->
                    dest.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > UpdateSource.MAX_APK_BYTES) throw IOException("too_large")
                            digest.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                            onProgress(total, length)
                        }
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("redirect")
    }
}

/** Checks a downloaded APK and hands it to PackageInstaller. Android also refuses a different signer. */
object UpdateInstaller {
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun verify(context: Context, apk: File): ApkVerdict {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk)
        val installed = installedInfo(pm, context.packageName)
        return ApkVerifier.verify(
            expectedPackage = UpdateSource.PACKAGE_NAME,
            installedVersionCode = installed?.longVersionCode ?: Long.MAX_VALUE,
            installedCerts = certsOf(installed),
            apkPackage = archive?.packageName,
            apkVersionCode = archive?.longVersionCode,
            apkCerts = certsOf(archive),
        )
    }

    fun installedFingerprint(context: Context): String? {
        val info = installedInfo(context.packageManager, context.packageName) ?: return null
        return certsOf(info).firstOrNull()?.let { Fingerprints.pretty(it) }
    }

    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("docreader-update.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, InstallResultReceiver::class.java).setAction(InstallResultReceiver.ACTION)
            val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, packageName: String): PackageInfo? = try {
        pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (_: Exception) {
        null
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? = try {
        pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (_: Exception) {
        null
    }

    private fun certsOf(info: PackageInfo?): Set<String> {
        val signing = info?.signingInfo ?: return emptySet()
        val signers = signing.apkContentsSigners ?: return emptySet()
        return signers.map { Fingerprints.sha256Hex(it.toByteArray()) }.toSet()
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                context.appGraph().settings.lastInstallError = ("$status $message").trim()
            }
        }
    }

    companion object {
        const val ACTION = "my.fenix.docreader.INSTALL_RESULT"
    }
}
