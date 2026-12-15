package com.jarvis.assistant.pro

import java.util.Locale

/** Session-local conversational style; local registry is authoritative. */
internal class VeelaModeController {
    enum class Command { ON, OFF, STATUS }
    data class Result(val success: Boolean, val active: Boolean, val installed: List<String>,
        val missing: List<String>, val personaEligible: Boolean, val message: String)
    private var active = false

    @Synchronized fun reset() { active = false }
    @Synchronized fun apply(command: Command, installedIds: Set<String>, personaEligible: Boolean): Result {
        val installed = installedIds.intersect(IDS).sorted()
        val missing = REQUIRED.filterNot { it in installed }
        if (!personaEligible || missing.isNotEmpty()) active = false
        val message = when (command) {
            Command.OFF -> {
                active = false
                "VEELA mode is off for this voice session."
            }
            Command.ON -> when {
                missing.isNotEmpty() -> "Required VEELA skills missing: " + missing.joinToString() + ". Check Settings > Plugins."
                !personaEligible -> "Required VEELA skills are installed. Select Girlfriend (Pari) in Persona & Voice and start a new Live session."
                else -> {
                    active = true
                    "VEELA normal conversational mode is active for this voice session. Required skills are installed."
                }
            }
            Command.STATUS -> when {
                missing.isNotEmpty() -> "Required VEELA skills missing: " + missing.joinToString()
                !personaEligible -> "Required VEELA skills are installed; Girlfriend (Pari) persona is required for activation."
                active -> "Required VEELA skills are installed; VEELA mode is active."
                else -> "Required VEELA skills are installed; VEELA mode is off."
            }
        }
        return Result(command != Command.ON || active, active, installed, missing, personaEligible, message)
    }

    companion object {
        val IDS = setOf("veela_emotional_core", "veela_passion_x", "veela_roleplay_x", "veela_ultra_voice_x", "veela_unbound")
        val REQUIRED = listOf("veela_emotional_core", "veela_ultra_voice_x")
        private val on = setOf("veela mode on", "turn on veela mode", "activate veela", "activate veela mode",
            "veela mode on chey", "veela mode on cheyyi", "veela mode on చేయి", "veela mode on చెయ్",
            "వీలా మోడ్ ఆన్", "వీలా మోడ్ ఆన్ చేయి", "వీలా మోడ్ ఆన్ చెయ్", "వీలా మోడ్ ఆన్ చెయ్యి",
            "వీలా మోడ్ ఆన్ చేయండి", "వీల మోడ్ ఆన్ చెయ్", "వీలా మూడ్ ఆన్ చేయి", "వీలా మూడ్ ఆన్ చెయ్")
        private val off = setOf("veela mode off", "turn off veela mode", "deactivate veela", "deactivate veela mode",
            "వీలా మోడ్ ఆఫ్", "వీలా మోడ్ ఆఫ్ చేయి", "వీలా మోడ్ ఆఫ్ చెయ్", "వీలా మోడ్ ఆపు",
            "veela mode off chey", "veela mode off చేయి")
        private val status = setOf("veela status", "veela mode status", "veela plugin status", "check veela plugins",
            "వీలా స్టేటస్", "వీలా ప్లగిన్స్ చెక్ చేయి", "వీలా మోడ్ స్టేటస్")
        fun parse(text: String): Command? {
            val normalized = text.trim().lowercase(Locale.ROOT).trimEnd('.', '!', '?', ' ', '।')
                .replace(Regex("\\s+"), " ")
            return when (normalized) {
                in on -> Command.ON
                in off -> Command.OFF
                in status -> Command.STATUS
                else -> null
            }
        }
    }
}
