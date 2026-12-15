package com.jarvis.assistant.pro

import kotlin.math.abs

/** Fixed historical scenarios, not live signals or execution. */
internal object QuantSignalResearch {
    data class Bar(val at: Long, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double)
    data class Scenario(val status: String, val reference: Double, val support: Double, val resistance: Double,
                        val atr: Double, val direction: String? = null, val entryLow: Double? = null,
                        val entryHigh: Double? = null, val stop: Double? = null, val targets: List<Double> = emptyList())
    data class Forecast(val nextEstimate: Double, val intervalLow: Double, val intervalHigh: Double,
                        val samples: Int, val mae: Double, val persistenceMae: Double, val directionAccuracy: Double,
                        val inferenceBackend: String = "kotlin_ridge",
                        val referenceClose: Double = nextEstimate)
    fun validate(bars: List<Bar>) {
        require(bars.size in 60..300)
        require(bars.zipWithNext().all { (a,b) -> a.at < b.at })
        require(bars.all { b -> b.at > 0 && listOf(b.open,b.high,b.low,b.close).all { it.isFinite() && it > 0 } &&
            b.high >= maxOf(b.open,b.close) && b.low <= minOf(b.open,b.close) && b.volume.isFinite() && b.volume >= 0 })
    }
    fun scenario(bars: List<Bar>): Scenario {
        validate(bars)
        val close=bars.last().close
        val recent=bars.takeLast(20)
        val support=recent.minOf { it.low }; val resistance=recent.maxOf { it.high }
        val atr=bars.takeLast(15).zipWithNext { a,b -> maxOf(b.high-b.low,abs(b.high-a.close),abs(b.low-a.close)) }.average()
        val no=Scenario("no_historical_setup",close,support,resistance,atr)
        if (!atr.isFinite() || atr <= close*0.000001 || atr/close > .10) return no
        val fast=recent.map { it.close }.average(); val slow=bars.takeLast(50).map { it.close }.average()
        val side=when {
            fast > slow + .25*atr && close >= fast -> "LONG"
            fast < slow - .25*atr && close <= fast -> "SHORT"
            else -> return no
        }
        val lo=close-.25*atr; val hi=close+.25*atr
        val stop=if(side=="LONG") lo-atr else hi+atr
        val risk=if(side=="LONG") hi-stop else stop-lo
        val targets=(1..3).map { if(side=="LONG") hi+it*risk else lo-it*risk }
        if (listOf(lo,hi,stop).plus(targets).any { !it.isFinite() || it <= 0 }) return no
        return Scenario("historical_scenario_unvalidated",close,support,resistance,atr,side,lo,hi,stop,targets)
    }
    private data class Fit(val features:DoubleArray,val weights:DoubleArray,val bias:Double)
    private fun fit(closes: List<Double>, target: Int): Fit {
        val from=maxOf(1,target-121)
        val r=(from until target).map { (closes[it]/closes[it-1]-1).coerceIn(-.25,.25) }
        require(r.size >= 20)
        val x=Array(3){DoubleArray(3)}; val y=DoubleArray(3)
        val mean=r.average()
        for(i in 3 until r.size) {
            val features=DoubleArray(3){j->r[i-j-1]-mean}
            for(j in 0..2){y[j]+=features[j]*(r[i]-mean); for(k in 0..2)x[j][k]+=features[j]*features[k]}
        }
        for(j in 0..2)x[j][j]+=.001
        for(j in 0..2){
            val pivot=x[j][j]; require(pivot.isFinite() && pivot>0)
            for(k in j..2)x[j][k]/=pivot
            y[j]/=pivot
            for(i in 0..2)if(i!=j){val factor=x[i][j]; for(k in j..2)x[i][k]-=factor*x[j][k]; y[i]-=factor*y[j]}
        }
        return Fit(DoubleArray(3){j->r[r.size-1-j]-mean},y,mean)
    }
    private fun score(f:Fit)=f.bias+(0..2).sumOf{j->f.weights[j]*f.features[j]}
    private fun estimate(closes:List<Double>,target:Int)=closes[target-1]*(1+score(fit(closes,target)).coerceIn(-.05,.05))
    fun forecast(closes: List<Double>, scorer: ((DoubleArray,DoubleArray,Double)->Double?)? = null): Forecast {
        require(closes.size in 60..300 && closes.all { it.isFinite() && it>0 })
        val errors=mutableListOf<Double>(); var base=0.0; var correct=0
        for(i in closes.size-24 until closes.size){
            val pred=estimate(closes,i); val prev=closes[i-1]; val actual=closes[i]
            errors.add(actual-pred); base+=abs(actual-prev)
            if(pred.compareTo(prev)==actual.compareTo(prev))correct++
        }
        val fit=fit(closes,closes.size)
        val reference=score(fit)
        val candidate=scorer?.invoke(fit.features,fit.weights,fit.bias)
        val verified=candidate!=null && candidate.isFinite() && abs(candidate-reference)<=1e-6
        val next=closes.last()*(1+(if(verified) candidate!! else reference).coerceIn(-.05,.05))
        val sorted=errors.sorted()
        val lo=maxOf(next*.000001,next+sorted[2]); val hi=maxOf(lo,next+sorted[21])
        require(listOf(next,lo,hi,base).all{it.isFinite()})
        return Forecast(next,lo,hi,24,errors.map(::abs).average(),base/24,correct/24.0,
            if(verified) "onnx_cpu_ridge_parity_checked" else "kotlin_ridge",closes.last())
    }
}
