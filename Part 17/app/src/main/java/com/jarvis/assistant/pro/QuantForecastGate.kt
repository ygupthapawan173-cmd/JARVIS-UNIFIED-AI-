package com.jarvis.assistant.pro

/** Conservative research policy. Threshold is fixed, not optimized on the evaluation window. */
internal object QuantForecastGate {
    const val MIN_SAMPLES = 24
    const val MIN_RELATIVE_SKILL = 0.05
    data class Decision(val selectedEstimate:Double,val status:String,val relativeSkill:Double?)
    fun choose(lastClose:Double,modelEstimate:Double,mae:Double,persistenceMae:Double,samples:Int):Decision {
        require(lastClose.isFinite() && lastClose>0)
        val skill=if(mae.isFinite() && mae>=0 && persistenceMae.isFinite() && persistenceMae>0)
            (1-mae/persistenceMae).takeIf{it.isFinite()} else null
        val eligible=samples>=MIN_SAMPLES && skill!=null && skill>=MIN_RELATIVE_SKILL &&
            modelEstimate.isFinite() && modelEstimate>0
        return if(eligible)Decision(modelEstimate,"model_research_only",skill)
            else Decision(lastClose,"persistence_no_validated_edge",skill)
    }
}
