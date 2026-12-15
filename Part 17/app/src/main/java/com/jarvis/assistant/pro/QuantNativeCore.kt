package com.jarvis.assistant.pro

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.math.sqrt

/** Lightweight historical research, not an upstream Python engine or live prediction. */
internal object QuantNativeCore {
    data class Bar(val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double, val at: Long)
    private val intervals = mapOf("15m" to 900_000L, "1h" to 3_600_000L, "1d" to 86_400_000L)

    fun parse(raw: String, interval: String, now: Long): List<Bar> {
        val step = requireNotNull(intervals[interval])
        val data = JSONArray(raw)
        require(data.length() in 60..300)
        val bars = ArrayList<Bar>()
        var previous: Long? = null
        for (i in 0 until data.length()) {
            val a = data.getJSONArray(i)
            val start = a.getLong(0)
            val end = a.getLong(6)
            require(start > 0 && end >= start && end - start == step - 1)
            require(previous == null || start == previous + 1)
            previous = end
            val o = a.getDouble(1); val h = a.getDouble(2); val l = a.getDouble(3)
            val c = a.getDouble(4); val v = a.getDouble(5)
            require(listOf(o,h,l,c).all { it.isFinite() && it > 0 } &&
                v.isFinite() && v >= 0 && h >= maxOf(o,c) && l <= minOf(o,c))
            require(start <= now && (end < now || i == data.length()-1))
            if (end < now) bars.add(Bar(o,h,l,c,v,end))
        }
        require(bars.size >= 60 && now - bars.last().at <= 3 * step)
        return bars
    }

    /** Retrospective one-step comparison; each estimate uses prior closes only. */
    fun forecastBenchmark(closes: List<Double>): JSONObject {
        require(closes.size in 60..300 && closes.all { it.isFinite() && it > 0 })
        val first = closes.size - 24
        var error = 0.0; var baselineError = 0.0; var correct = 0
        for (i in first until closes.size) {
            val prior = closes[i-1]
            val drift = closes.subList(i-21,i).zipWithNext { a,b -> b/a-1 }.average()
            val estimate = prior * (1 + drift.coerceIn(-0.05,0.05))
            val actual = closes[i]
            error += kotlin.math.abs(estimate-actual)
            baselineError += kotlin.math.abs(prior-actual)
            if (estimate.compareTo(prior) == actual.compareTo(prior)) correct++
        }
        return JSONObject().put("method","rolling_mean_return20")
            .put("status","retrospective_baseline_not_ai")
            .put("samples",24).put("mae",error/24).put("persistence_mae",baselineError/24)
            .put("direction_accuracy",correct/24.0)
    }

    fun report(symbol: String, bars: List<Bar>, interval: String,
               scorer: ((DoubleArray,DoubleArray,Double)->Double?)? = null): JSONObject {
        require(Regex("[A-Z0-9]{1,24}").matches(symbol))
        val step = requireNotNull(intervals[interval])
        require(bars.size in 60..300 && bars.zipWithNext().all { (a,b) -> b.at-a.at == step })
        require(bars.all { b -> b.at > 0 && listOf(b.open,b.high,b.low,b.close).all { it.isFinite() && it > 0 } &&
            b.volume.isFinite() && b.volume >= 0 && b.high >= maxOf(b.open,b.close) && b.low <= minOf(b.open,b.close) })
        val c = bars.map { it.close }
        val changes = c.takeLast(15).zipWithNext { a,b -> b-a }
        val gains = changes.sumOf { maxOf(it,0.0) } / 14
        val losses = changes.sumOf { maxOf(-it,0.0) } / 14
        val rsi = if (gains == 0.0 && losses == 0.0) 50.0 else if (losses == 0.0) 100.0 else 100 - 100/(1+gains/losses)
        val returns = c.takeLast(21).zipWithNext { a,b -> b/a-1 }
        val mean = returns.average()
        val volatility = sqrt(returns.sumOf { (it-mean)*(it-mean) } / 19)
        val cost = .001
        var cash = 1.0; var units = 0.0; var peak = 1.0; var drawdown = 0.0; var events = 0
        for (i in 50 until bars.size) {
            val rising = c.subList(i-20,i).average() > c.subList(i-50,i).average()
            val b = bars[i]
            if (rising && units == 0.0) { units = cash*(1-cost)/b.open; cash = 0.0; events++ }
            else if (!rising && units > 0.0) { cash = units*b.open*(1-cost); units = 0.0; events++ }
            val equity = cash+units*b.close
            peak = maxOf(peak,equity)
            drawdown = maxOf(drawdown,1-equity/peak)
        }
        val metrics = JSONObject().put("as_of",Instant.ofEpochMilli(bars.last().at).toString())
            .put("last_close",c.last()).put("sma20",c.takeLast(20).average())
            .put("sma50",c.takeLast(50).average()).put("rsi14_simple",rsi)
            .put("return_volatility20_per_bar",volatility)
        val benchmark = JSONObject().put("paper_return",cash+units*c.last()*(1-cost)-1)
            .put("buy_hold_net",c.last()/bars[50].open*(1-cost)*(1-cost)-1)
            .put("max_drawdown_mark_to_market",drawdown).put("trade_events",events)
            .put("evaluation_bars",bars.size-50).put("cost_bps_each_side",10)
        val researchBars = bars.map { QuantSignalResearch.Bar(it.at,it.open,it.high,it.low,it.close,it.volume) }
        return JSONObject().put("schema",1).put("status","historical_research")
            .put("market","CRYPTO").put("symbol",symbol).put("metrics",metrics)
            .put("paper_benchmark",benchmark).put("forecast_benchmark",forecastBenchmark(c))
            .put("historical_scenario",QuantSignalJson.scenario(QuantSignalResearch.scenario(researchBars)))
            .put("scenario_evaluation",QuantScenarioEvaluation.evaluate(researchBars))
            .put("model_forecast",QuantSignalJson.forecast(QuantSignalResearch.forecast(c,scorer)))
            .put("evidence",JSONArray()).put("orders_enabled",false)
    }
}
