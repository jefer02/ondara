package app.ondara

import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.ThemeStore
import app.ondara.core.domain.CustomThemeArchive
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** Temas del usuario en el backup: se exportan como JSON y se validan todos antes de restaurar ninguno. O(t). */
@Singleton
class ThemeArchive @Inject constructor(private val store: ThemeStore) : CustomThemeArchive {
    override suspend fun exportThemes(): List<String> = store.themes.value.filter { it.custom }.map(ThemeJson::encode)

    override fun check(themes: List<String>) = themes.forEach { json ->
        val spec = try {
            ThemeJson.decode(json)
        } catch (e: Exception) {
            throw IllegalArgumentException("El backup trae un tema dañado", e)
        }
        ThemeStore.validate(spec)
    }

    override suspend fun importThemes(themes: List<String>) = themes.forEach { store.import(it) }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ThemeArchiveModule {
    @Binds abstract fun archive(impl: ThemeArchive): CustomThemeArchive
}
