package com.jarvis.assistant.pro
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
class QuantDailyCsvTest {
    private val now=Instant.parse("2026-12-15T10:00:00Z").toEpochMilli()
    private fun csv(symbol:String="NIFTY50",volume:Boolean=false,end:LocalDate=LocalDate.parse("2026-12-14")):String {
        val lines=(0..59).map { i ->
            val d=end.minusDays((59-i).toLong())
            "$d,100,102,99,101"+if(volume)",1000" else ""
        }
        return "NSE,$symbol,INR,Authorized history\ndate,open,high,low,close"+(if(volume)",volume" else "")+"\n"+lines.joinToString("\n")
    }
    @Test fun dateOnlyIndexAndStock() {
        val index=QuantLocalMarketData.parse(csv(),now)
        assertTrue(index.sessionDatesOnly)
        assertTrue(QuantLocalMarketData.isIndex(index))
        assertEquals(0.0,index.bars.last().volume,0.0)
        assertEquals(Instant.parse("2026-12-13T18:30:00Z").toEpochMilli(),index.bars.last().at)
        assertEquals(1000.0,QuantLocalMarketData.parse(csv("SBIN",true),now).bars.last().volume,0.0)
    }
    @Test fun rejectsTodayAndMissingStockVolume() {
        assertTrue(runCatching{QuantLocalMarketData.parse(csv(end=LocalDate.parse("2026-12-15")),now)}.isFailure)
        assertTrue(runCatching{QuantLocalMarketData.parse(csv("SBIN"),now)}.isFailure)
    }
}
