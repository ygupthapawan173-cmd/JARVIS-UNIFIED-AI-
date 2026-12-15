package com.jarvis.assistant.nexus

/** Validates explicit native-device routine requests; does not execute actions. */
object NexusRoutinePolicy {
    enum class Action { FLASHLIGHT_ON, FLASHLIGHT_OFF, VOLUME_UP, VOLUME_DOWN }
    enum class Result { READY, NOT_REQUESTED, UNAVAILABLE, INVALID_LENGTH }
    fun validate(actions: List<Action>, userRequested: Boolean, available: Boolean): Result =
        when {
            !userRequested -> Result.NOT_REQUESTED
            !available -> Result.UNAVAILABLE
            actions.size !in 1..5 -> Result.INVALID_LENGTH
            else -> Result.READY
        }
}
