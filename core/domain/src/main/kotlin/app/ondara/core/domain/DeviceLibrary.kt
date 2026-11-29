package app.ondara.core.domain

import app.ondara.core.model.Song
import kotlinx.coroutines.flow.Flow

data class DeviceTrack(val song: Song, val folder: String)

interface DeviceLibrary {
    val tracks: Flow<List<DeviceTrack>>
    suspend fun refresh()
    suspend fun addTree(uri: String)
}
