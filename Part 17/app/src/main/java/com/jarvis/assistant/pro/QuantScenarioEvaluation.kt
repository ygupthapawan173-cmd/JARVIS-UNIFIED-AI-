package com.jarvis.assistant.pro

import org.json.JSONObject

/** Non-overlapping historical observations, not simulated fills or prospective performance. */
internal object QuantScenarioEvaluation {
    internal fun outcome(s: QuantSignalResearch.Scenario, next: List<QuantSignalResearch.Bar>): String {
        if (s.direction !in setOf("LONG","SHORT")) return "no_setup"
        val low = s.entryLow ?: return "no_setup"
        val high = s.entryHigh ?: return "no_setup"
        val stop = s.stop ?: return "no_setup"
        val target = s.targets.firstOrNull() ?: return "no_setup"
        val long = s.direction == "LONG"
        var observedEntry = false
        for (bar in next) {
            val touchesEntry = bar.high >= low && bar.low <= high
            val touchesStop = if (long) bar.low <= stop else bar.high >= stop
            val touchesTarget = if (long) bar.high >= target else bar.low <= target
            if (!observedEntry) {
                if (!touchesEntry) continue
                observedEntry = true
                // Intrabar ordering is unknown; never infer entry then target/stop.
                if (touchesStop || touchesTarget) return "ambiguous"
                continue
            }
            if (touchesStop && touchesTarget) return "ambiguous"
            if (touchesStop) return "stop_observed"
            if (touchesTarget) return "target_observed"
        }
        return if (observedEntry) "unresolved" else "entry_not_observed"
    }
    fun evaluate(bars: List<QuantSignalResearch.Bar>): JSONObject {
        QuantSignalResearch.validate(bars)
        val counts = linkedMapOf("no_setup" to 0,"entry_not_observed" to 0,
            "ambiguous" to 0,"stop_observed" to 0,"target_observed" to 0,"unresolved" to 0)
        val horizon = 6
        var i = 60
        while (i + horizon <= bars.size) {
            val scenario = QuantSignalResearch.scenario(bars.subList(0,i))
            val result = outcome(scenario,bars.subList(i,i+horizon))
            counts[result] = counts.getValue(result)+1
            i += horizon
        }
        val total = counts.values.sum()
        val resolved = counts.getValue("target_observed")+counts.getValue("stop_observed")
        return JSONObject().put("status","historical_touch_evaluation_only")
            .put("windows",total).put("horizon_bars",horizon)
            .put("counts",JSONObject(counts)).put("resolved_windows",resolved)
            .put("target_fraction_among_resolved",if(resolved==0) JSONObject.NULL else counts.getValue("target_observed").toDouble()/resolved)
            .put("execution_verified",false).put("prospective_accuracy_verified",false)
    }
}
