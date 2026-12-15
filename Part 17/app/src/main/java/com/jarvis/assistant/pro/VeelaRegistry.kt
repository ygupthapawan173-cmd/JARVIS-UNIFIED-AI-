package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.data.model.GeminiConstants
import org.json.JSONArray
import org.json.JSONObject

/** Fresh local read for each request, including installs during an open session. */
internal object VeelaRegistry {
    fun installed(context: Context): Set<String> = JvaPlugins.list(context)
        .filter { it.id in VeelaModeController.IDS && it.category == "skills" && it.instructions.isNotBlank() }
        .map { it.id }.toSet()
    fun eligible(persona: String): Boolean =
        persona == GeminiConstants.PERSONALITY_GIRLFRIEND || persona == GeminiConstants.PERSONALITY_COMPANION
    fun json(result: VeelaModeController.Result): JSONObject = JSONObject()
        .put("success", result.success)
        .put("verified_registry", true)
        .put("active", result.active)
        .put("installed_ids", JSONArray(result.installed))
        .put("missing_required_ids", JSONArray(result.missing))
        .put("persona_eligible", result.personaEligible)
        .put("message", result.message)
        .put("session_only", true)
        .put("style_guidance", if (result.active)
            "Use natural, friendly Telugu or the selected language, with warm conversational tone. Follow provider policies and normal assistant safeguards. This does not change the native voice."
            else "Use the selected native persona without the VEELA style.")
}
