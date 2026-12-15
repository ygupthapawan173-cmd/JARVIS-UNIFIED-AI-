package com.jarvis.assistant.nexus

import android.content.Context
import android.app.KeyguardManager
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import android.media.AudioManager

/** Single explicitly requested native action; no background or cross-app automation. */
class NexusNativeActions(private val context: Context) {
    enum class Outcome { REQUEST_ACCEPTED, BLOCKED, UNAVAILABLE, FAILED }

    fun execute(action: NexusRoutinePolicy.Action, userRequested: Boolean, foreground: Boolean): Outcome {
        if (!userRequested || !foreground) return Outcome.BLOCKED
        return try {
            val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (keyguard.isDeviceLocked) return Outcome.BLOCKED
            when (action) {
                NexusRoutinePolicy.Action.FLASHLIGHT_ON,
                NexusRoutinePolicy.Action.FLASHLIGHT_OFF -> {
                    val camera = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val id = camera.cameraIdList.firstOrNull {
                        camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    } ?: return Outcome.UNAVAILABLE
                    camera.setTorchMode(id, action == NexusRoutinePolicy.Action.FLASHLIGHT_ON)
                }
                NexusRoutinePolicy.Action.VOLUME_UP,
                NexusRoutinePolicy.Action.VOLUME_DOWN -> {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        if (action == NexusRoutinePolicy.Action.VOLUME_UP) AudioManager.ADJUST_RAISE
                        else AudioManager.ADJUST_LOWER, 0)
                }
            }
            Outcome.REQUEST_ACCEPTED
        } catch (_: SecurityException) {
            Outcome.BLOCKED
        } catch (_: Exception) {
            Outcome.FAILED
        }
    }
}
