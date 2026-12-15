package com.jarvis.assistant.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** Synthetic Android integration fixtures; no claim of live exchange data or speech testing. */
@RunWith(AndroidJUnit4::class)
class QuantKeylessImportIntegrationTest {
    @Test fun importedStockAndIndexReachSameResearchRouteWithoutCredentials() = runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=AppPreferences(c)
        val before=prefs.personality
        val store=c.getSharedPreferences("quant_authorized_local_v1",0)
        val ids=listOf("NSE:NIFTY50","BSE:QOXTEST")
        val previous=ids.associateWith { store.getString("report:$it",null) to
            (if(store.contains("time:$it")) store.getLong("time:$it",0L) else null) }
        val end=LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(2)
        fun csv(market:String,symbol:String,volume:Boolean):String {
            val header="date,open,high,low,close"+(if(volume)",volume" else "")
            val rows=(0..59).map { i ->
                val date=end.minusDays((59-i).toLong())
                val price=100+i*.1
                "$date,$price,${price+1},${price-1},$price"+(if(volume)",1000" else "")
            }
            return "$market,$symbol,INR,Synthetic integration fixture\n$header\n"+rows.joinToString("\n")
        }
        try {
            prefs.personality=GeminiConstants.PERSONALITY_ASSISTANT
            for(id in ids)store.edit().remove("report:$id").remove("time:$id").commit()
            assertNotNull(QuantLocalMarketStore.importCsv(c,csv("NSE","NIFTY50",false)))
            assertNotNull(QuantLocalMarketStore.importCsv(c,csv("BSE","QOXTEST",true)))
            for((market,symbol) in listOf("NSE" to "Nifty 50","BSE" to "QOXTEST")) {
                val result=requireNotNull(QuantBackendClient.analyzeEvidence(c,market,symbol))
                assertEquals("user_supplied_csv_unverified",result.getString("source_route"))
                assertEquals(end.toString(),result.getString("session_date"))
                assertEquals("session_date_only",result.getString("observation_time_precision"))
                assertTrue(result.getBoolean("as_of_is_ordering_marker"))
                assertFalse(result.getBoolean("live_feed_verified"))
                assertFalse(result.getBoolean("orders_enabled"))
                assertTrue(result.getJSONObject("model_forecast").has("quality_gate"))
            }
        } finally {
            val edit=store.edit()
            for((id,old) in previous) {
                if(old.first==null)edit.remove("report:$id") else edit.putString("report:$id",old.first)
                val time=old.second
                if(time==null)edit.remove("time:$id") else edit.putLong("time:$id",time)
            }
            edit.commit()
            prefs.personality=before
        }
    }

    @Test fun missingMarketDataAndPersonaRestrictionsAreExplicit() = runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=AppPreferences(c)
        val before=prefs.personality
        try {
            prefs.personality=GeminiConstants.PERSONALITY_ASSISTANT
            val result=requireNotNull(QuantBackendClient.analyzeEvidence(c,"NSE","QOX_MISSING_FIXTURE"))
            assertEquals("research_unavailable",result.getString("status"))
            assertFalse(result.has("metrics"))
            assertFalse(result.getBoolean("live_feed_verified"))
            assertFalse(QuantBackendClient.quote(c,"NSE","QOX_MISSING_FIXTURE"))
            prefs.personality="Quant integration non-assistant fixture"
            assertNull(QuantBackendClient.analyzeEvidence(c,"NSE","QOX_MISSING_FIXTURE"))
        } finally {
            prefs.personality=before
        }
    }
}
