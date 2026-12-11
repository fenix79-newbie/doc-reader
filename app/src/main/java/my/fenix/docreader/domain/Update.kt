package my.fenix.docreader.domain

import java.security.MessageDigest

data class ReleaseInfo(
    val tag: String,
    val notes: String,
    val prerelease: Boolean,
    val apkName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val digest: String?,
)

object UpdateSource {
    const val OWNER = "fenix79-newbie"
    const val REPO = "doc-reader"
    const val PACKAGE_NAME = "my.fenix.docreader"
    const val MAX_APK_BYTES = 80L * 1024L * 1024L
    const val RELEASES_API = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=15"
    const val RELEASES_PAGE = "https://github.com/$OWNER/$REPO/releases"
}

/** major.minor.patch with an optional pre-release tag. 1.0.0-beta sorts before 1.0.0. */
data class SemVer(val major: Int, val minor: Int, val patch: Int, val pre: String = "") : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        if (pre == other.pre) return 0
        if (pre.isEmpty()) return 1
        if (other.pre.isEmpty()) return -1
        return comparePre(pre, other.pre)
    }

    companion object {
        private val pattern = Regex("""^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.\-]+))?(?:\+.*)?$""")

        fun parse(raw: String): SemVer? {
            val m = pattern.matchEntire(raw.trim()) ?: return null
            val major = m.groupValues[1].toIntOrNull() ?: return null
            val minor = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            val patch = m.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null
            return SemVer(major, minor, patch, m.groupValues[4].lowercase())
        }

        private fun comparePre(a: String, b: String): Int {
            val pa = a.split('.')
            val pb = b.split('.')
            for (i in 0 until maxOf(pa.size, pb.size)) {
                if (i >= pa.size) return -1
                if (i >= pb.size) return 1
                val na = pa[i].toIntOrNull()
                val nb = pb[i].toIntOrNull()
                val c = when {
                    na != null && nb != null -> na.compareTo(nb)
                    na != null -> -1
                    nb != null -> 1
                    else -> pa[i].compareTo(pb[i])
                }
                if (c != 0) return c
            }
            return 0
        }
    }
}

/**
 * The installed build reports its versionName without a pre-release tag (0.1.0), while the
 * release that carried it is v0.1.0-beta. So a release counts as newer only when its numbers
 * are higher; a pre-release tag of the same numbers is the build already installed.
 */
fun isNewerRelease(tag: String, installedVersionName: String): Boolean {
    val release = SemVer.parse(tag) ?: return false
    val installed = SemVer.parse(installedVersionName) ?: return false
    val r = release.copy(pre = "")
    val i = installed.copy(pre = "")
    if (r != i) return r > i
    // Same numbers: only a stable release replaces an installed pre-release build.
    return installed.pre.isNotEmpty() && release.pre.isEmpty()
}

object ReleaseFeed {
    /** Parses GET /repos/{owner}/{repo}/releases. Drafts and releases without a usable APK are dropped. */
    fun parse(body: String): List<ReleaseInfo> {
        val root = try {
            JsonMini.parse(body) as? List<*>
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return root.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            if (JsonMini.bool(obj, "draft")) return@mapNotNull null
            val tag = JsonMini.str(obj, "tag_name") ?: return@mapNotNull null
            val asset = pickApk(JsonMini.array(obj, "assets").orEmpty()) ?: return@mapNotNull null
            ReleaseInfo(
                tag = tag,
                notes = JsonMini.str(obj, "body").orEmpty(),
                prerelease = JsonMini.bool(obj, "prerelease"),
                apkName = asset.name,
                apkUrl = asset.url,
                sizeBytes = asset.size,
                digest = asset.digest,
            )
        }
    }

    private data class Asset(val name: String, val url: String, val size: Long, val digest: String?)

    private fun pickApk(assets: List<Any?>): Asset? {
        val apks = assets.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            @Suppress("UNCHECKED_CAST")
            val obj = map as Map<String, Any?>
            val name = JsonMini.str(obj, "name") ?: return@mapNotNull null
            if (!name.endsWith(".apk", ignoreCase = true)) return@mapNotNull null
            val url = JsonMini.str(obj, "browser_download_url") ?: return@mapNotNull null
            Asset(name, url, JsonMini.long(obj, "size") ?: 0L, JsonMini.str(obj, "digest"))
        }
        return apks.firstOrNull { it.name.contains("release", ignoreCase = true) }
            ?: apks.firstOrNull { !it.name.contains("debug", ignoreCase = true) }
    }
}

object UpdatePolicy {
    /** The newest release strictly newer than the installed version, or null. Pre-releases need the beta switch. */
    fun pick(releases: List<ReleaseInfo>, installedVersionName: String, includePrerelease: Boolean): ReleaseInfo? =
        releases
            .filter { includePrerelease || !it.prerelease }
            .filter { UpdateUrls.isReleaseAssetOfThisRepo(it.apkUrl) }
            .filter { it.sizeBytes in 1..UpdateSource.MAX_APK_BYTES }
            .filter { isNewerRelease(it.tag, installedVersionName) }
            .mapNotNull { release -> SemVer.parse(release.tag)?.let { it to release } }
            .maxByOrNull { it.first }
            ?.second
}

enum class UpdateFailure { PRIVATE_OR_MISSING, RATE_LIMITED, NETWORK, BAD_RESPONSE }

object UpdateErrors {
    /** GitHub answers 404 for a private repository when no token is sent, which this app never does. */
    fun classify(httpStatus: Int): UpdateFailure = when (httpStatus) {
        404, 401 -> UpdateFailure.PRIVATE_OR_MISSING
        403, 429 -> UpdateFailure.RATE_LIMITED
        in 500..599 -> UpdateFailure.NETWORK
        else -> UpdateFailure.BAD_RESPONSE
    }

    fun message(failure: UpdateFailure): String = when (failure) {
        UpdateFailure.PRIVATE_OR_MISSING ->
            "暂时无法检查更新：仓库目前是私有的（或还没有发布），GitHub 不允许匿名读取。仓库公开后这里就能正常检查更新。"
        UpdateFailure.RATE_LIMITED -> "GitHub 暂时限制了访问次数，请过一会儿再试。"
        UpdateFailure.NETWORK -> "网络连接失败，请检查网络后再试。"
        UpdateFailure.BAD_RESPONSE -> "GitHub 返回了无法识别的内容，请稍后再试。"
    }
}

object UpdateUrls {
    private val hosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

    /** Only https downloads from GitHub's own hosts. */
    fun isTrusted(url: String): Boolean {
        val uri = try {
            java.net.URI(url.trim())
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (uri.userInfo != null) return false
        return host in hosts || host.endsWith(".githubusercontent.com")
    }

    fun isReleaseAssetOfThisRepo(url: String): Boolean {
        val uri = try {
            java.net.URI(url.trim())
        } catch (_: Exception) {
            return false
        }
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("github.com", ignoreCase = true) &&
            uri.userInfo == null &&
            (uri.path ?: "").startsWith("/${UpdateSource.OWNER}/${UpdateSource.REPO}/releases/download/")
    }
}

object Fingerprints {
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 9B:0F:AE:... form, as apksigner prints it. */
    fun pretty(hex: String): String = hex.uppercase().chunked(2).joinToString(":")

    fun normalize(raw: String): String = raw.filter { it.isLetterOrDigit() }.lowercase()
}

object DigestCheck {
    /** GitHub lists asset digests as sha256:<hex>. A missing digest is allowed; the signature check still decides. */
    fun matches(expected: String?, actualHex: String): Boolean {
        val raw = expected?.trim().orEmpty()
        if (raw.isEmpty()) return true
        if (!raw.startsWith("sha256:", ignoreCase = true)) return true
        return raw.substringAfter(':').trim().equals(actualHex, ignoreCase = true)
    }
}

enum class ApkVerdict { OK, UNREADABLE, WRONG_PACKAGE, NOT_NEWER, CERT_MISMATCH }

object ApkVerifier {
    /** The downloaded file must be this app, newer than the running copy, and signed by the same certificate. */
    fun verify(
        expectedPackage: String,
        installedVersionCode: Long,
        installedCerts: Set<String>,
        apkPackage: String?,
        apkVersionCode: Long?,
        apkCerts: Set<String>,
    ): ApkVerdict {
        if (apkPackage == null || apkVersionCode == null) return ApkVerdict.UNREADABLE
        if (apkPackage != expectedPackage) return ApkVerdict.WRONG_PACKAGE
        if (apkVersionCode <= installedVersionCode) return ApkVerdict.NOT_NEWER
        val installed = installedCerts.map { Fingerprints.normalize(it) }.toSet()
        val candidate = apkCerts.map { Fingerprints.normalize(it) }.toSet()
        if (installed.isEmpty() || candidate.isEmpty() || installed != candidate) return ApkVerdict.CERT_MISMATCH
        return ApkVerdict.OK
    }

    fun message(verdict: ApkVerdict): String = when (verdict) {
        ApkVerdict.OK -> "校验通过"
        ApkVerdict.UNREADABLE -> "下载的文件不是有效的安装包。"
        ApkVerdict.WRONG_PACKAGE -> "下载的安装包不是本应用，已拒绝安装。"
        ApkVerdict.NOT_NEWER -> "下载的版本不比已安装的新，已取消。"
        ApkVerdict.CERT_MISMATCH -> "安装包的签名证书和已安装的不一致，已拒绝安装。"
    }
}
