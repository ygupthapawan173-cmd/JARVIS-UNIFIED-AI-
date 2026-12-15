package com.jarvis.assistant.pro
import org.junit.Test
class QuantBatch2SmokeTest {
    @Test fun smoke(){
        val start=java.time.Instant.parse("2025-01-01T00:00:00Z")
        val end=start.plusSeconds(86400L*100).toEpochMilli()
        val stock="NSE,NIFTY50,INR,Authorized sample\ntimestamp,open,high,low,close,volume\n"+(0 until 80).joinToString("\n"){i->"${start.plusSeconds(i*86400L)},100,102,98,101,10"}
        val d=QuantLocalMarketData.parse(stock,end)
        check(QuantLocalMarketData.isIndex(d) && d.bars.size==80)
        check(QuantSignalResearch.scenario(d.bars).status=="no_historical_setup")
        check(QuantLocalMarketData.isIndex(QuantLocalMarketData.parse(stock.replace("NIFTY50","BANKNIFTY"),end)))
        val nft="NFT,TEST_COLLECTION,ETH,Authorized sample\ntimestamp,floor_price,volume,sales\n${start},1.0,2,3\n${start.plusSeconds(86400)},1.2,3,4"
        val m=QuantLocalMarketData.nftMetrics(QuantLocalMarketData.parse(nft,end))
        check(m.floor==1.2 && m.sales==4L && kotlin.math.abs(m.floorChange-.2)<1e-9)
        check(runCatching{QuantLocalMarketData.parse(stock.replace("INR","USD"),end)}.isFailure)
        check(runCatching{QuantLocalMarketData.parse(nft.replace("1.2,3,4","-1.2,3,4"),end)}.isFailure)
        check(runCatching{QuantLocalMarketData.parse(nft,start.toEpochMilli())}.isFailure)
    }
}
