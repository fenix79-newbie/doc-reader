package my.fenix.docreader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    private val base = "https://github.com/fenix79-newbie/doc-reader/releases/download/"
    private fun rel(tag: String, pre: Boolean, url: String = base + tag + "/DocReader-" + tag + "-release.apk") =
        ReleaseInfo(tag, "", pre, "DocReader-release.apk", url, 1000, null)

    @Test fun semver() {
        assertTrue(SemVer.parse("v1.2.3")!! > SemVer.parse("1.2.2")!!)
        assertTrue(SemVer.parse("1.0.0")!! > SemVer.parse("1.0.0-beta")!!)
        assertTrue(SemVer.parse("1.0.0-beta.2")!! > SemVer.parse("1.0.0-beta.1")!!)
        assertTrue(SemVer.parse("1.0.0-rc")!! > SemVer.parse("1.0.0-beta")!!)
        assertEquals(SemVer(1, 2, 0), SemVer.parse("v1.2"))
        assertNull(SemVer.parse("latest"))
    }

    @Test fun newer() {
        assertFalse(isNewerRelease("v0.1.0-beta", "0.1.0"))
        assertTrue(isNewerRelease("v0.1.1-beta", "0.1.0"))
        assertTrue(isNewerRelease("v0.2.0", "0.1.0"))
        assertFalse(isNewerRelease("v0.0.9", "0.1.0"))
        assertTrue(isNewerRelease("v0.1.0", "0.1.0-beta"))
        assertFalse(isNewerRelease("garbage", "0.1.0"))
    }

    @Test fun policy() {
        val list = listOf(rel("v0.3.0-beta", true), rel("v0.2.0", false), rel("v0.1.0-beta", true))
        assertEquals("v0.2.0", UpdatePolicy.pick(list, "0.1.0", includePrerelease = false)?.tag)
        assertEquals("v0.3.0-beta", UpdatePolicy.pick(list, "0.1.0", includePrerelease = true)?.tag)
        assertNull(UpdatePolicy.pick(list, "0.3.0", includePrerelease = true))
        val foreign = listOf(rel("v9.0.0", false, "https://github.com/someone/else/releases/download/v9.0.0/x.apk"))
        assertNull(UpdatePolicy.pick(foreign, "0.1.0", includePrerelease = true))
    }

    @Test fun feed() {
        val json = """[
          {"tag_name":"v0.2.0","body":"notes","prerelease":false,"assets":[
            {"name":"DocReader-v0.2.0-debug.apk","browser_download_url":"${base}v0.2.0/d.apk","size":5},
            {"name":"DocReader-v0.2.0-release.apk","browser_download_url":"${base}v0.2.0/r.apk","size":1234,"digest":"sha256:ab"}]},
          {"tag_name":"v0.1.0","prerelease":false,"assets":[{"name":"notes.txt","browser_download_url":"x","size":1}]}
        ]""".replace("${base}", base)
        val list = ReleaseFeed.parse(json)
        assertEquals(1, list.size)
        assertEquals("v0.2.0", list[0].tag)
        assertTrue(list[0].apkName.contains("release"))
        assertEquals(1234L, list[0].sizeBytes)
        assertEquals("sha256:ab", list[0].digest)
        assertTrue(ReleaseFeed.parse("not json").isEmpty())
    }

    @Test fun errors() {
        assertEquals(UpdateFailure.PRIVATE_OR_MISSING, UpdateErrors.classify(404))
        assertEquals(UpdateFailure.PRIVATE_OR_MISSING, UpdateErrors.classify(401))
        assertEquals(UpdateFailure.RATE_LIMITED, UpdateErrors.classify(403))
        assertEquals(UpdateFailure.NETWORK, UpdateErrors.classify(502))
        assertTrue(UpdateErrors.message(UpdateFailure.PRIVATE_OR_MISSING).contains("私有"))
    }

    @Test fun urls() {
        assertTrue(UpdateUrls.isTrusted("https://github.com/fenix79-newbie/doc-reader/releases"))
        assertTrue(UpdateUrls.isTrusted("https://objects.githubusercontent.com/x"))
        assertFalse(UpdateUrls.isTrusted("http://github.com/x"))
        assertFalse(UpdateUrls.isTrusted("https://github.com.evil.com/x"))
        assertTrue(UpdateUrls.isReleaseAssetOfThisRepo(base + "v1/a.apk"))
        assertFalse(UpdateUrls.isReleaseAssetOfThisRepo("https://github.com/fenix79-newbie/call-guard/releases/download/v1/a.apk"))
    }

    @Test fun digestAndCert() {
        val hex = Fingerprints.sha256Hex("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)
        assertTrue(DigestCheck.matches("sha256:" + hex.uppercase(), hex))
        assertFalse(DigestCheck.matches("sha256:00", hex))
        assertTrue(DigestCheck.matches(null, hex))
        val cert = "9B:0F:AE:7A:12:62:94:8F:15:F1:25:17:56:BE:B9:2E:3D:CF:BB:C1:F2:63:FB:31:93:CB:3C:78:75:8B:C1:57"
        val certLower = Fingerprints.normalize(cert)
        val pkg = UpdateSource.PACKAGE_NAME
        assertEquals(ApkVerdict.OK, ApkVerifier.verify(pkg, 1, setOf(cert), pkg, 2, setOf(certLower)))
        assertEquals(ApkVerdict.WRONG_PACKAGE, ApkVerifier.verify(pkg, 1, setOf(cert), "x.y", 2, setOf(cert)))
        assertEquals(ApkVerdict.NOT_NEWER, ApkVerifier.verify(pkg, 2, setOf(cert), pkg, 2, setOf(cert)))
        assertEquals(ApkVerdict.CERT_MISMATCH, ApkVerifier.verify(pkg, 1, setOf(cert), pkg, 2, setOf("00")))
        assertEquals(ApkVerdict.UNREADABLE, ApkVerifier.verify(pkg, 1, setOf(cert), null, null, emptySet()))
        assertEquals(cert, Fingerprints.pretty(certLower))
    }

    @Test fun searchIndex() {
        val idx = TextSearchIndex.build("Abc abc ABC x", "abc")
        assertEquals(3, idx.count)
        assertEquals(listOf(4), idx.inRange(1, 6))
    }
}
