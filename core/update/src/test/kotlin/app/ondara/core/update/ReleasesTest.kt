package app.ondara.core.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReleasesTest {
    private fun release(tag: String = "v0.2.0", flags: String = "", url: String = "https://github.com/jefer02/ondara/releases/download/$tag/Ondara-${tag.removePrefix("v")}.apk") =
        """{"tag_name":"$tag",$flags"assets":[{"name":"Ondara-${tag.removePrefix("v")}.apk","browser_download_url":"$url"}]}"""

    @Test fun newerStableReleaseOffersOfficialApk() {
        assertEquals("0.2.0", parseAppUpdate(release(), 1000)?.version)
        assertEquals("0.10.0", parseAppUpdate(release("v0.10.0"), 9000)?.version)
    }

    @Test fun installedAndOlderVersionsAreIgnored() {
        assertNull(parseAppUpdate(release(), 2000))
        assertNull(parseAppUpdate(release(), 3000))
    }

    @Test fun unpublishedAndPrereleaseVersionsAreIgnored() {
        assertNull(parseAppUpdate(release(flags = "\"draft\":true,"), 1000))
        assertNull(parseAppUpdate(release(flags = "\"prerelease\":true,"), 1000))
        assertNull(parseAppUpdate(release("v0.3.0-beta"), 1000))
        assertNull(parseAppUpdate(release("v0.1000.0"), 1000))
    }

    @Test fun missingOrUntrustedApkIsIgnored() {
        assertNull(parseAppUpdate("""{"tag_name":"v0.2.0"}""", 1000))
        assertNull(parseAppUpdate(release(url = "https://example.com/app.apk"), 1000))
    }

    @Test fun manualCheckDistinguishesAvailableCurrentAndFailed() {
        assertEquals(UpdateCheck.Available(parseAppUpdate(release(), 1000)!!), parseUpdateCheck(200, release(), 1000))
        assertEquals(UpdateCheck.Current, parseUpdateCheck(200, release(), 2000))
        assertEquals(UpdateCheck.Current, parseUpdateCheck(404, null, 2000))
        for (code in listOf(403, 429, 500)) {
            assertEquals(UpdateCheck.Failed, parseUpdateCheck(code, release(), 1000))
        }
        assertEquals(UpdateCheck.Failed, parseUpdateCheck(200, null, 1000))
        assertEquals(UpdateCheck.Failed, parseUpdateCheck(200, "invalid JSON", 1000))
    }

    @Test fun checksumOfTheApkIsFound() {
        val hash = "a".repeat(64)
        val sums = "${"b".repeat(64)}  otro.apk\n$hash  Ondara-0.2.0.apk\n"
        assertEquals(hash, expectedSha256(sums, "Ondara-0.2.0.apk"))
        assertEquals(hash, expectedSha256("${hash.uppercase()} *Ondara-0.2.0.apk", "Ondara-0.2.0.apk"))
        assertNull(expectedSha256("nohash  Ondara-0.2.0.apk", "Ondara-0.2.0.apk"))
        assertNull(expectedSha256(sums, "Ondara-0.3.0.apk"))
    }

    @Test fun releaseBodyBulletsBecomeUpdateNotes() {
        val body = "## Novedades\n\n- **Reloj**: controles\n* Portada `nueva`\nTexto suelto\n\n**Full Changelog**: enlace"
        assertEquals(listOf("Reloj: controles", "Portada nueva"), releaseHighlights(body))
        assertEquals(emptyList<String>(), releaseHighlights(null))
        val notes = """{"tag_name":"v0.2.0","body":"- Uno","assets":[{"name":"Ondara-0.2.0.apk","browser_download_url":"https://github.com/jefer02/ondara/releases/download/v0.2.0/Ondara-0.2.0.apk"}]}"""
        assertEquals(listOf("Uno"), parseAppUpdate(notes, 1000)?.notes)
    }

    private val both = """{"tag_name":"v0.4.0","assets":[
        {"name":"Ondara-0.4.0.apk","browser_download_url":"https://github.com/jefer02/ondara/releases/download/v0.4.0/Ondara-0.4.0.apk"},
        {"name":"Ondara-TV-0.4.0.apk","browser_download_url":"https://github.com/jefer02/ondara/releases/download/v0.4.0/Ondara-TV-0.4.0.apk"},
        {"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/jefer02/ondara/releases/download/v0.4.0/SHA256SUMS.txt"}]}"""

    @Test fun cadaAppDescargaSuPropioApkDelMismoRelease() {
        val phone = parseAppUpdate(both, 3025, ApkFlavor.PHONE)!!
        val tv = parseAppUpdate(both, 3025, ApkFlavor.TV)!!
        assertEquals("Ondara-0.4.0.apk", phone.fileName)
        assertEquals("Ondara-TV-0.4.0.apk", tv.fileName)
        assertEquals("https://github.com/jefer02/ondara/releases/download/v0.4.0/Ondara-TV-0.4.0.apk", tv.downloadUrl)
        assertEquals(phone.checksumUrl, tv.checksumUrl)
    }

    @Test fun laTvNoOfreceElApkDelTelefono() {
        // Un release sin APK de TV (como los anteriores a Ondara TV) no ofrece nada a la TV.
        assertNull(parseAppUpdate(release("v0.4.0"), 3025, ApkFlavor.TV))
        assertEquals(UpdateCheck.Current, parseUpdateCheck(200, release("v0.4.0"), 3025, ApkFlavor.TV))
    }

    @Test fun elHashDeLaTvNoSeConfundeConElDelTelefono() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val sums = "$a  Ondara-0.4.0.apk\n$b  Ondara-TV-0.4.0.apk"
        assertEquals(a, expectedSha256(sums, "Ondara-0.4.0.apk"))
        assertEquals(b, expectedSha256(sums, "Ondara-TV-0.4.0.apk"))
    }
}
