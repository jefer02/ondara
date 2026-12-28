package app.ondara.tv.accounts

import app.ondara.core.model.AccountsState
import app.ondara.core.model.SpotifyAccount
import app.ondara.core.model.SyncProgress
import app.ondara.core.model.YouTubeAccount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvAccountsLogicTest {
    private val ana = YouTubeAccount("@ana", "Ana")
    private val beto = YouTubeAccount("@beto", "Beto")
    private val now = 1_800_000_000_000L

    @Test fun sinCuentasSoloHayIniciarSesion() {
        val rows = TvAccountKeys.rows(AccountsState())
        assertEquals(listOf(TvAccountKeys.YT_LOGIN, TvAccountKeys.SP_LOGIN), rows)
        assertEquals("Sin conectar", youTubeStatus(AccountsState()))
    }

    @Test fun cambiarDeCuentaSoloConDosOMas() {
        val one = AccountsState(listOf(ana), "@ana")
        assertEquals(listOf(TvAccountKeys.YT_ADD, TvAccountKeys.YT_LOGOUT, TvAccountKeys.SP_LOGIN, TvAccountKeys.SYNC), TvAccountKeys.rows(one))
        assertEquals("Conectada como Ana", youTubeStatus(one))
        val two = AccountsState(listOf(ana, beto), "@beto", SpotifyAccount("sp", "Carla", experimental = true))
        assertEquals(TvAccountKeys.YT_SWITCH, TvAccountKeys.rows(two).first())
        assertTrue(TvAccountKeys.SP_LOGOUT in TvAccountKeys.rows(two))
        assertEquals("Conectada como Beto · 2 cuentas en este televisor", youTubeStatus(two))
        assertEquals("Conectada como Carla", spotifyStatus(two))
    }

    @Test fun soloSpotifyTambienSincroniza() {
        val rows = TvAccountKeys.rows(AccountsState(spotify = SpotifyAccount("sp", "Carla")))
        assertEquals(listOf(TvAccountKeys.YT_LOGIN, TvAccountKeys.SP_LOGOUT, TvAccountKeys.SYNC), rows)
    }

    @Test fun tiempoRelativoEnEspañol() {
        assertEquals("hace un momento", relativeTime(now, now - 20_000))
        assertEquals("hace 5 min", relativeTime(now, now - 5 * 60_000))
        assertEquals("hace 3 h", relativeTime(now, now - 3 * 3_600_000))
        assertEquals("hace 1 día", relativeTime(now, now - 25 * 3_600_000L))
        assertEquals("hace 4 días", relativeTime(now, now - 4 * 86_400_000L))
        // Un reloj que retrocede no da «hace -3 min».
        assertEquals("hace un momento", relativeTime(now, now + 180_000))
    }

    @Test fun lineaDeSincronizacion() {
        val connected = TvAccountsState(AccountsState(listOf(ana), "@ana"))
        assertEquals("Todavía no se ha sincronizado. Se repite sola cada 12 horas.", syncLine(connected, now))
        assertEquals(
            "Última sincronización: hace 5 min. Se repite sola cada 12 horas.",
            syncLine(connected.copy(lastSyncAt = now - 5 * 60_000), now),
        )
        val running = connected.copy(sync = SyncProgress(running = true, message = "Importando playlist de YouTube Music…", done = 2, total = 7))
        assertEquals("Importando playlist de YouTube Music… (2 de 7)", syncLine(running, now))
        assertEquals("En cola: empieza en cuanto el televisor tenga conexión.", syncLine(connected.copy(syncQueued = true), now))
        val failed = connected.copy(sync = SyncProgress(error = "La sesión de YouTube Music caducó. Vuelve a iniciar sesión."), lastSyncAt = now)
        assertEquals("La sesión de YouTube Music caducó. Vuelve a iniciar sesión.", syncLine(failed, now))
    }

    @Test fun laSesionDeYouTubeSeReconoceAlVolverAYouTubeMusicConSapisid() {
        val cookies = "VISITOR_INFO1_LIVE=x; SAPISID=abc/def; HSID=h"
        assertEquals(cookies, TvWebLogin.session(TvLoginService.YOUTUBE, "https://music.youtube.com/", cookies))
        // Aún en la página de Google, o sin SAPISID, o vacío: todavía no.
        assertNull(TvWebLogin.session(TvLoginService.YOUTUBE, "https://accounts.google.com/signin", cookies))
        assertNull(TvWebLogin.session(TvLoginService.YOUTUBE, "https://music.youtube.com/", "VISITOR_INFO1_LIVE=x"))
        assertNull(TvWebLogin.session(TvLoginService.YOUTUBE, "https://music.youtube.com/", "SAPISID="))
        assertNull(TvWebLogin.session(TvLoginService.YOUTUBE, "http://music.youtube.com/", cookies))
        assertNull(TvWebLogin.session(TvLoginService.YOUTUBE, "https://music.youtube.com.evil.example/", cookies))
    }

    @Test fun deSpotifySoloSeGuardaSpDc() {
        val cookies = "sp_t=1; sp_dc=SECRETO; sp_key=2"
        assertEquals("SECRETO", TvWebLogin.session(TvLoginService.SPOTIFY, "https://open.spotify.com/", cookies))
        assertNull(TvWebLogin.session(TvLoginService.SPOTIFY, "https://accounts.spotify.com/login", cookies))
        assertNull(TvWebLogin.session(TvLoginService.SPOTIFY, "https://open.spotify.com/", "sp_t=1"))
        assertNull(TvWebLogin.session(TvLoginService.SPOTIFY, "https://open.spotify.com/", null))
    }

    @Test fun laPaginaSoloNavegaPorHttps() {
        assertTrue(TvWebLogin.allowed("https://accounts.google.com/x"))
        assertFalse(TvWebLogin.allowed("http://accounts.google.com/x"))
        assertFalse(TvWebLogin.allowed("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(TvWebLogin.allowed("market://details?id=x"))
        assertFalse(TvWebLogin.allowed("no es una url"))
    }

    @Test fun avisaDeUnWebViewAntiguo() {
        assertEquals(74, TvWebLogin.webViewMajor("74.0.3729.186"))
        assertTrue(TvWebLogin.isOld("74.0.3729.186"))
        assertFalse(TvWebLogin.isOld("131.0.6778.135"))
        assertFalse(TvWebLogin.isOld(null))
        assertFalse(TvWebLogin.isOld("desconocida"))
    }
}
