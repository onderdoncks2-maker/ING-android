package nl.daglog.recorder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

data class SelectedMicInfo(
    val label: String,
    val isHeadset: Boolean,
    val device: AudioDeviceInfo? = null
)

class AudioDeviceHelper(
    private val context: Context,
    private val onActiveMicChanged: (SelectedMicInfo) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var scoStarted = false
    private var currentMode = "auto"
    private var callbackRegistered = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val info = applyPreferredInput(currentMode)
            onActiveMicChanged(info)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val info = applyPreferredInput(currentMode)
            onActiveMicChanged(info)
        }
    }

    fun startMonitoring(mode: String): SelectedMicInfo {
        currentMode = mode
        if (!callbackRegistered) {
            runCatching {
                audioManager.registerAudioDeviceCallback(
                    deviceCallback,
                    Handler(Looper.getMainLooper())
                )
                callbackRegistered = true
            }
        }
        val selected = applyPreferredInput(mode)
        onActiveMicChanged(selected)
        return selected
    }

    fun stopMonitoring() {
        if (callbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            callbackRegistered = false
        }
        clearRouting()
    }

    fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun rankDevice(device: AudioDeviceInfo): Int {
        return when (device.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET -> 100
            AudioDeviceInfo.TYPE_USB_DEVICE -> 95
            AudioDeviceInfo.TYPE_BLE_HEADSET -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 90 else 0
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> 82
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 78
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> 20
            else -> 0
        }
    }

    private fun isHeadsetType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    }

    private fun friendlyName(device: AudioDeviceInfo): String {
        val raw = device.productName?.toString()?.trim().orEmpty()
        val typeLabel = when (device.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-microfoon"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE oortjes"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth-oortjes"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Bedrade headset"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Telefoonmicrofoon"
            else -> "Microfoon"
        }
        return if (raw.isNotEmpty() && !raw.equals("android", ignoreCase = true) && raw.length <= 36) {
            raw
        } else {
            typeLabel
        }
    }

    fun resolveBestMic(mode: String): SelectedMicInfo {
        val inputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
        }.getOrDefault(emptyList())

        val canUseBt = hasBluetoothConnectPermission()
        val usable = inputs.filter { device ->
            val rank = rankDevice(device)
            if (rank <= 0) return@filter false
            val isBt = device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            !isBt || canUseBt
        }

        val chosen = when (mode) {
            "builtin", "device" -> usable.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                ?: usable.maxByOrNull { rankDevice(it) }
            "headset" -> usable.filter { isHeadsetType(it.type) }.maxByOrNull { rankDevice(it) }
                ?: usable.maxByOrNull { rankDevice(it) }
            else -> usable.maxByOrNull { rankDevice(it) }
        }

        return if (chosen != null) {
            SelectedMicInfo(
                label = friendlyName(chosen),
                isHeadset = isHeadsetType(chosen.type),
                device = chosen
            )
        } else {
            SelectedMicInfo(label = "Telefoonmicrofoon", isHeadset = false, device = null)
        }
    }

    private fun applyPreferredInput(mode: String): SelectedMicInfo {
        val selected = resolveBestMic(mode)
        val dev = selected.device

        if (dev == null) {
            clearRouting()
            return selected
        }

        val isBt = dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                if (isBt) {
                    val commDevices = audioManager.availableCommunicationDevices
                    val match = commDevices.firstOrNull { it.id == dev.id || it.type == dev.type }
                    if (match != null) {
                        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                        audioManager.setCommunicationDevice(match)
                    } else {
                        audioManager.clearCommunicationDevice()
                        audioManager.mode = AudioManager.MODE_NORMAL
                    }
                } else {
                    audioManager.clearCommunicationDevice()
                    audioManager.mode = AudioManager.MODE_NORMAL
                }
            }
        } else {
            runCatching {
                if (isBt) {
                    @Suppress("DEPRECATION")
                    if (!scoStarted) {
                        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                        audioManager.startBluetoothSco()
                        audioManager.isBluetoothScoOn = true
                        scoStarted = true
                    }
                } else if (scoStarted) {
                    @Suppress("DEPRECATION")
                    audioManager.stopBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = false
                    audioManager.mode = AudioManager.MODE_NORMAL
                    scoStarted = false
                }
            }
        }
        return selected
    }

    fun resetToNormalMode() {
        clearRouting()
    }

    private fun clearRouting() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else if (scoStarted) {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                scoStarted = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }
}
