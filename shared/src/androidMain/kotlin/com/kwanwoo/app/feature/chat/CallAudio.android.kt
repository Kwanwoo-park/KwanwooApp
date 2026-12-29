package com.kwanwoo.app.feature.chat

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import com.kwanwoo.app.core.network.ApiException
import org.webrtc.audio.JavaAudioDeviceModule

internal fun AudioManager.callMicrophones() = getDevices(AudioManager.GET_DEVICES_INPUTS).filter {
    it.type in setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
}

internal class CallInputs(private val manager: AudioManager, private val module: JavaAudioDeviceModule) {
    private var preferred: Int? = null

    fun choices(): List<CallAudioDevice> {
        val devices = manager.callMicrophones()
        val active = manager.activeRecordingConfigurations.firstOrNull {
            it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION
        }?.audioDevice?.id
        val selected = active ?: preferred
        return devices.mapIndexed { index, device ->
            val suffix = if (devices.count { it.label() == device.label() } > 1) " ${index + 1}" else ""
            CallAudioDevice("mic-${device.id}", device.label() + suffix, true, device.id == selected)
        }
    }

    fun select(id: String): Boolean {
        val device = manager.callMicrophones().firstOrNull { "mic-${it.id}" == id } ?: return false
        module.setPreferredInputDevice(device)
        preferred = device.id
        return true
    }
}

private fun AudioDeviceInfo.label(): String = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_MIC -> "내장 마이크"
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "수화기"
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "스피커"
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "유선 이어폰"
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "블루투스 · $productName"
    else -> productName.toString().ifBlank { "오디오 장치" }
}

@Suppress("DEPRECATION")
internal class CallAudio(private val manager: AudioManager, private val event: (CallEvent) -> Unit) {
    private val oldMode = manager.mode
    private val oldSpeaker = manager.isSpeakerphoneOn
    private val listener = AudioManager.OnAudioFocusChangeListener {
        if (it == AudioManager.AUDIOFOCUS_LOSS) event(CallEvent.Failure("다른 앱에서 오디오를 사용해 통화가 종료되었습니다."))
    }
    private val request = if (Build.VERSION.SDK_INT >= 26) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setOnAudioFocusChangeListener(listener)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
    } else null

    fun start() {
        val result = if (Build.VERSION.SDK_INT >= 26 && request != null) manager.requestAudioFocus(request)
        else manager.requestAudioFocus(listener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) throw ApiException("통화 오디오를 사용할 수 없습니다.")
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
    }

    fun useSpeakerForVideo(): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            return manager.communicationDevice?.type in listOf(
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            )
        }
        return !manager.isWiredHeadsetOn && !manager.isBluetoothScoOn && !manager.isBluetoothA2dpOn
    }

    fun speaker(enabled: Boolean): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            if (!enabled) {
                manager.clearCommunicationDevice()
                true
            } else {
                val speaker = manager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } ?: return false
                manager.setCommunicationDevice(speaker)
            }
        } else {
            manager.isSpeakerphoneOn = enabled
            true
        }
    }.getOrDefault(false)

    fun outputs(): List<CallAudioDevice> {
        if (Build.VERSION.SDK_INT >= 31) {
            val current = manager.communicationDevice?.id
            return manager.availableCommunicationDevices.map { device ->
                CallAudioDevice("out-${device.id}", device.label(), false, device.id == current)
            }
        }
        val route = when {
            manager.isBluetoothScoOn -> "블루투스"
            manager.isWiredHeadsetOn -> "유선 이어폰"
            else -> "수화기"
        }
        return listOf(
            CallAudioDevice("speaker", "스피커", false, manager.isSpeakerphoneOn),
            CallAudioDevice("system", route, false, !manager.isSpeakerphoneOn),
        )
    }

    fun output(id: String): Boolean {
        val selected = if (Build.VERSION.SDK_INT >= 31) {
            val device = manager.availableCommunicationDevices.firstOrNull { "out-${it.id}" == id } ?: return false
            manager.setCommunicationDevice(device)
        } else when (id) {
            "system", "speaker" -> speaker(id == "speaker")
            else -> false
        }
        if (selected) event(CallEvent.Output(manager.isSpeakerphoneOn))
        return selected
    }

    fun close() {
        if (Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice() else manager.isSpeakerphoneOn = oldSpeaker
        manager.mode = oldMode
        if (Build.VERSION.SDK_INT >= 26 && request != null) manager.abandonAudioFocusRequest(request)
        else manager.abandonAudioFocus(listener)
    }
}
