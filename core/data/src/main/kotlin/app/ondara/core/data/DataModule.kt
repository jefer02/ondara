package app.ondara.core.data

import android.media.MediaCodecList
import app.ondara.core.domain.SongEquivalenceIndex
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.model.SearchFilter
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.BackupRepository
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PersonalRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.orderedProviders
import app.ondara.core.model.UserSettings
import app.ondara.core.network.HttpClientFactory
import app.ondara.source.innertube.InnerTubeClient
import app.ondara.source.innertube.InnerTubeConfig
import app.ondara.source.innertube.YouTubeClient
import app.ondara.source.lyrics.KuGouProvider
import app.ondara.source.lyrics.LrcLibProvider
import app.ondara.source.lyrics.LyricsAggregator
import app.ondara.source.lyrics.PlainTextProvider
import app.ondara.source.resolver.ExtensionStrategy
import app.ondara.source.resolver.InnerTubeClientStrategy
import app.ondara.source.resolver.NewPipeStrategy
import app.ondara.source.resolver.ResolvedStreamCache
import app.ondara.source.resolver.StreamProbe
import app.ondara.source.resolver.StreamResolver
import app.ondara.source.spotify.PkceAuthProvider
import app.ondara.source.spotify.SpotifyClient
import app.ondara.source.spotify.WebCookieAuthProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import okhttp3.OkHttpClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** Último valor conocido de los ajustes, legible de forma síncrona desde código no suspendido. */
@Singleton
class SettingsCache @Inject constructor(repository: SettingsRepository, @ApplicationScope scope: CoroutineScope) {
    val state: StateFlow<UserSettings> = repository.settings.stateIn(scope, SharingStarted.Eagerly, UserSettings())
    val value: UserSettings get() = state.value
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds abstract fun deviceLibrary(impl: LocalLibraryScanner): app.ondara.core.domain.DeviceLibrary

    @Binds abstract fun providers(impl: ProviderRegistryImpl): app.ondara.core.domain.provider.ProviderRegistry

    @Binds abstract fun catalog(impl: CatalogRepositoryImpl): CatalogRepository

    @Binds abstract fun library(impl: LibraryRepositoryImpl): LibraryRepository

    @Binds abstract fun lyrics(impl: LyricsRepositoryImpl): LyricsRepository

    @Binds abstract fun imports(impl: ImportRepositoryImpl): ImportRepository

    @Binds abstract fun backup(impl: BackupRepositoryImpl): BackupRepository

    @Binds abstract fun personal(impl: PersonalRepositoryImpl): PersonalRepository

    @Binds abstract fun accounts(impl: AccountRepositoryImpl): AccountRepository

    @Binds abstract fun sync(impl: SyncRepositoryImpl): SyncRepository

    companion object {
        @Provides
        @Singleton
        @ApplicationScope
        fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Provides @Singleton fun okHttp(): OkHttpClient = HttpClientFactory.okHttp()

        @Provides @Singleton fun httpClient(okHttp: OkHttpClient): HttpClient = HttpClientFactory.create(okHttp)

        @Provides
        @Singleton
        fun innerTube(http: HttpClient, settings: SettingsCache, accounts: AccountStore): InnerTubeClient = InnerTubeClient(http) {
            val s = settings.value
            // La sesión sale del almacén cifrado (cuenta activa), no de los ajustes.
            InnerTubeConfig(s.contentLanguage, s.contentCountry, accounts.activeCookie)
        }

        @Provides
        @Singleton
        fun spotifyPkce(http: HttpClient, secrets: SecretStore, settings: SettingsCache): PkceAuthProvider =
            PkceAuthProvider(http, secrets, clientId = { settings.value.spotifyClientId.trim() })

        @Provides
        @Singleton
        fun spotifyWebCookie(http: HttpClient, secrets: SecretStore): WebCookieAuthProvider = WebCookieAuthProvider(http, secrets)

        @Provides
        @Singleton
        fun spotifyClient(http: HttpClient, session: dagger.Lazy<SpotifySession>): SpotifyClient = SpotifyClient(http) { session.get().provider }

        @Provides @Singleton fun newPipe(okHttp: OkHttpClient) = NewPipeStrategy(okHttp)

        /** Prioridad de las respuestas dentro de la ventana de gracia. */
        @Provides
        @Singleton
        fun streamResolver(
            newPipe: NewPipeStrategy, http: HttpClient, innerTube: InnerTubeClient, settings: SettingsCache, okHttp: OkHttpClient,
        ): StreamResolver {
            val decoderMimes by lazy {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.asSequence()
                    .filterNot { it.isEncoder }.flatMap { it.supportedTypes.asSequence() }
                    .map { it.lowercase() }.toSet()
            }
            return StreamResolver(
                // NewPipe antes que los clientes directos: sin PO token, YouTube sirve de sus URLs solo el
                // primer fragmento y responde 403 al resto (la canción se cortaba a los pocos segundos).
                strategies = listOf(
                    ExtensionStrategy(http) { settings.value.extensionEndpoint },
                    newPipe,
                ) + YouTubeClient.PLAYER_ROTATION.map { identity ->
                    InnerTubeClientStrategy(innerTube, listOf(identity), "innertube/${identity.name}")
                },
                cache = ResolvedStreamCache(capacity = 128),
                graceMs = 350,
                // El primer descifrado de NewPipe (base.js + Rhino) puede pasar de 8 s con datos móviles.
                timeoutMs = 15_000,
                // Vídeo solo por NewPipe: las URLs de vídeo del cliente IOS dan 403 con rangos abiertos.
                videoStrategies = listOf(newPipe),
                youtubeFirst = { settings.value.orderedProviders(listOf("extension", "youtube")).first() == "youtube" },
                validate = StreamProbe(okHttp)::validate,
                supportsDecoder = { mime -> mime == "audio/raw" || mime in decoderMimes },
                findCounterpart = { song ->
                    if (!song.isMusicVideo()) null else {
                        val page = innerTube.search("${song.title} ${song.artistLine}", SearchFilter.SONGS)
                        SongEquivalenceIndex(page.items).equivalent(song)?.id
                    }
                },
            )
        }

        @Provides
        @Singleton
        fun lyricsAggregator(http: HttpClient, innerTube: InnerTubeClient): LyricsAggregator = LyricsAggregator(
            listOf(
                KuGouProvider(http),
                LrcLibProvider(http),
                PlainTextProvider("YouTube Music") { videoId -> innerTube.lyrics(videoId) },
            ),
        )
    }
}
