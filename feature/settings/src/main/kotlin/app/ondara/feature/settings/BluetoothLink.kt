// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · playback/audio/BluetoothCodecs.kt
package app.ondara.feature.settings

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.content.*
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

/** Android publica la configuración negociada al cambiar de códec. Se descartan eventos de otros enlaces. */
@RequiresApi(33)
@SuppressLint("MissingPermission")
internal fun observeBluetoothCodec(context: Context) = callbackFlow<String> {
    val audio = context.getSystemService(AudioManager::class.java)
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            val devices = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            if (devices.singleOrNull()?.address != device.address) return
            val config = intent.getParcelableExtra(BluetoothCodecStatus.EXTRA_CODEC_STATUS, BluetoothCodecStatus::class.java)?.codecConfig ?: return
            val name = if (Build.VERSION.SDK_INT >= 35) config.extendedCodecType?.codecName else null
            val codec = name ?: listOf("SBC", "AAC", "aptX", "aptX HD", "LDAC", "LC3", "Opus").getOrNull(config.codecType) ?: "Códec desconocido"
            val rate = mapOf(1 to 44100, 2 to 48000, 4 to 88200, 8 to 96000, 16 to 176400, 32 to 192000)[config.sampleRate]
            val bits = mapOf(1 to 16, 2 to 24, 4 to 32)[config.bitsPerSample]
            trySend(listOf(codec, rate?.let { "$it Hz" } ?: "Frecuencia desconocida", bits?.let { "$it bits" } ?: "Bits desconocidos").joinToString(" · "))
        }
    }
    ContextCompat.registerReceiver(context, receiver, IntentFilter("android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"),
        Manifest.permission.BLUETOOTH_PRIVILEGED, null, ContextCompat.RECEIVER_EXPORTED)
    awaitClose { context.unregisterReceiver(receiver) }
}
