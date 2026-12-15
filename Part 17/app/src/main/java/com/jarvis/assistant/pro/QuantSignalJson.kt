package com.jarvis.assistant.pro
import org.json.JSONArray
import org.json.JSONObject
internal object QuantSignalJson {
    fun scenario(s: QuantSignalResearch.Scenario): JSONObject = JSONObject()
        .put("status",s.status).put("reference",s.reference).put("support",s.support)
        .put("resistance",s.resistance).put("atr14_simple",s.atr)
        .put("direction",s.direction ?: JSONObject.NULL)
        .put("entry_low",s.entryLow ?: JSONObject.NULL).put("entry_high",s.entryHigh ?: JSONObject.NULL)
        .put("stop",s.stop ?: JSONObject.NULL).put("targets",JSONArray(s.targets))
        .put("target_basis","1R_2R_3R_from_conservative_entry").put("live_signal_verified",false)
    fun forecast(f: QuantSignalResearch.Forecast): JSONObject {
        val gate=QuantForecastGate.choose(f.referenceClose,f.nextEstimate,f.mae,f.persistenceMae,f.samples)
        return JSONObject()
        .put("status","historical_ridge_ar3_unvalidated").put("next_bar_estimate",f.nextEstimate)
        .put("empirical_residual_low",f.intervalLow).put("empirical_residual_high",f.intervalHigh)
        .put("samples",f.samples).put("mae",f.mae).put("persistence_mae",f.persistenceMae)
        .put("direction_accuracy",f.directionAccuracy).put("inference_backend",f.inferenceBackend)
        .put("calibration_verified",false)
        .put("quality_gate",JSONObject().put("status",gate.status)
            .put("selected_estimate",gate.selectedEstimate)
            .put("reference_close",f.referenceClose)
            .put("relative_skill",gate.relativeSkill ?: JSONObject.NULL)
            .put("minimum_relative_skill",QuantForecastGate.MIN_RELATIVE_SKILL)
            .put("minimum_samples",QuantForecastGate.MIN_SAMPLES)
            .put("prospective_accuracy_verified",false)
            .put("raw_model_estimate_research_only",true))
    }
}
