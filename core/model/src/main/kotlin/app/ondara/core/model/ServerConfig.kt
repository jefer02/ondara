package app.ondara.core.model

import kotlinx.serialization.Serializable

/**
 * Servidor o extensión configurada por el usuario. El secreto (contraseña, token o API key) **no** va aquí:
 * se guarda cifrado con Android Keystore (`SecretStore`) bajo la clave [secretKey] y se pasa aparte.
 */
@Serializable
data class ServerConfig(
    val id: String,
    val kind: ServerKind,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val enabled: Boolean = true,
    /** Última prueba de conexión correcta (versión/nombre del servidor). */
    val serverVersion: String? = null,
    /**
     * El usuario aceptó, con un segundo aviso, que Ondara envíe la contraseña tal cual (`p=enc:`) por `http://` a un
     * Subsonic que no admite token. Sin esto nunca se envía.
     */
    val plainPasswordOverHttp: Boolean = false,
) {
    val providerId: String get() = "srv.$id"
    val secretKey: String get() = "server.$id"
}

/**
 * - [SUBSONIC]: API Subsonic/OpenSubsonic. La hablan Navidrome, Gonic, Airsonic(-Advanced), Subsonic, Funkwhale y
 *   Ampache (su capa compatible `/rest`).
 * - [JELLYFIN]: API propia de Jellyfin (también Emby en su mayor parte).
 * - [ADDON]: extensión HTTP de terceros con el protocolo de addons (`manifest.json`, `/search`, `/stream`),
 *   compatible con el formato que usa Echo Music. Ondara no trae ninguna: el usuario añade la URL de una
 *   extensión a cuyo contenido tenga derecho.
 */
@Serializable
enum class ServerKind { SUBSONIC, JELLYFIN, ADDON }
