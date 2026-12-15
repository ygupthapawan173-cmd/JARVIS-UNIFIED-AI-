package com.jarvis.assistant.pro
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Explicit user-supplied historical observations, not a verified feed. */
internal object QuantLocalMarketData {
    data class Dataset(val market:String,val symbol:String,val currency:String,val source:String,
        val bars:List<QuantSignalResearch.Bar>,val nft:List<NftBar>,val sessionDatesOnly:Boolean=false)
    data class NftBar(val at:Long,val floor:Double,val volume:Double,val sales:Long)
    data class NftMetrics(val floor:Double,val volume:Double,val sales:Long,val floorChange:Double,val observedAt:Long)
    fun parse(text:String,now:Long):Dataset {
        require(text.length<=256000)
        val lines=text.lineSequence().map{it.trim()}.filter{it.isNotEmpty()}.toList()
        require(lines.size in 4..302)
        val meta=lines[0].split(',').map{it.trim()}
        require(meta.size==4)
        val (market,symbol,currency,source)=meta
        require(market in setOf("NSE","BSE","NFT") && Regex("[A-Z0-9._&-]{1,24}").matches(symbol) && symbol !in setOf(".",".."))
        require(if(market=="NFT") Regex("[A-Z0-9]{2,10}").matches(currency) else currency=="INR")
        require(Regex("[A-Za-z0-9 ._-]{1,80}").matches(source))
        val daily=market!="NFT" && lines[1] in setOf("date,open,high,low,close,volume","date,open,high,low,close")
        val noVolume=daily && lines[1]=="date,open,high,low,close"
        require(!noVolume || (market=="NSE" && symbol in setOf("NIFTY50","BANKNIFTY")))
        require(daily || lines[1]==if(market=="NFT") "timestamp,floor_price,volume,sales" else "timestamp,open,high,low,close,volume")
        val zone=ZoneId.of("Asia/Kolkata")
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var last=0L
        val bars=mutableListOf<QuantSignalResearch.Bar>(); val nft=mutableListOf<NftBar>()
        for(line in lines.drop(2)){
            val v=line.split(',').map{it.trim()}
            require(v.size==if(market=="NFT") 4 else if(noVolume) 5 else 6)
            val at=if(daily) {
                val date=LocalDate.parse(v[0])
                require(date.isBefore(today))
                // Midnight is an internal ordering marker, not an observed quote time.
                date.atStartOfDay(zone).toInstant().toEpochMilli()
            } else Instant.parse(v[0]).toEpochMilli()
            require(at>last && at<=now); last=at
            if(market=="NFT"){
                val floor=v[1].toDouble(); val volume=v[2].toDouble(); val sales=v[3].toLong()
                require(floor.isFinite() && floor>0 && volume.isFinite() && volume>=0 && sales>=0)
                nft.add(NftBar(at,floor,volume,sales))
            } else bars.add(QuantSignalResearch.Bar(at,v[1].toDouble(),v[2].toDouble(),v[3].toDouble(),v[4].toDouble(),if(noVolume) 0.0 else v[5].toDouble()))
        }
        if(market=="NFT") require(nft.size in 2..300) else QuantSignalResearch.validate(bars)
        return Dataset(market,symbol,currency,source,bars,nft,daily)
    }
    fun nftMetrics(d:Dataset):NftMetrics {
        require(d.market=="NFT" && d.nft.size>=2)
        val last=d.nft.last(); val first=d.nft[maxOf(0,d.nft.size-8)]
        val change=last.floor/first.floor-1
        require(change.isFinite())
        return NftMetrics(last.floor,last.volume,last.sales,change,last.at)
    }
    fun isIndex(d:Dataset)=d.market=="NSE" && d.symbol in setOf("NIFTY50","BANKNIFTY")
}
