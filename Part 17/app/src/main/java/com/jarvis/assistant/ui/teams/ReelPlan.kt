package com.jarvis.assistant.ui.teams

/** All times in milliseconds. PCM is mono 24 kHz little endian signed 16 bit. */
internal object ReelPlan {
    // Never use a camera instruction as the subject of a stock search.
    fun cinematic(prompt:String)=Regex("""(?i)\b(cinematic|camera|text.to.video|ai video|moving clouds|dolly|tracking shot)\b|సినిమాటిక్|కెమెరా|కదిలే మేఘ""").containsMatchIn(prompt)

    fun footageTerms(prompt:String):List<String> {
        val raw=prompt.lowercase().trim()
        val first=raw.split(',', '.', ';', '\n').firstOrNull { it.isNotBlank() }.orEmpty()
        val cleaned=first.replace(Regex("""[^\p{L}\p{M}\p{N} ]""")," ")
            .split(Regex("""\s+""")).filter { it.isNotBlank() && it !in setOf(
                "a","the","an","of","on","with","cinematic","realistic","beautiful","4k","slow",
                "camera","movement","create","video","shot","make","moving","please","show","me") }
            .take(5).joinToString(" ")
        val words=cleaned.split(" ")
        val subjects=when {
            "హనుమ" in first || "ఆంజనేయ" in first -> listOf("Hanuman temple","Hanuman")
            "టెంపుల్" in first || "టెంపుల" in first || "గుడి" in first || "దేవాలయ" in first || "ఆలయం" in first ||
                ("temple" in words && ("indian" in words || "india" in words)) ->
                listOfNotNull(if("మౌంటైన్" in raw || "mountain" in raw || "కొండ" in raw) "mountain temple India" else null,"temple India")
            else -> listOf(cleaned.ifBlank { first.trim() })
        }
        return subjects.filter { it.isNotBlank() }.map { it.take(100) }.distinct()
    }

    data class BoardScene(val line:String,val search:String,val move:Int)
    fun storyboard(json:String):List<BoardScene>{
        val scenes=org.json.JSONObject(json).getJSONArray("scenes")
        require(scenes.length() in 1..5){"Expected 1–5 storyboard scenes"}
        return List(scenes.length()){i->
            val scene=scenes.getJSONObject(i)
            val line=scene.getString("caption").trim()
            val search=scene.getString("search").trim()
            require(line.length in 1..140 && line.split(Regex("""\s+""")).size<=18 &&
                Regex("""[a-zA-Z0-9][a-zA-Z0-9 -]{0,64}""").matches(search)){"Invalid storyboard scene"}
            BoardScene(line,search,when(scene.optString("camera")){"pull"->2;"pan"->3;else->1})
        }
    }
    data class Order(val topic:String,val seconds:Int)
    fun clean(query:String):String = query.lowercase().replace(Regex("""[\u200c\u200d]"""),"")
        .replace(Regex("""[.,!।…]+""")," ").trim().replace(Regex("""\s+""")," ")
        .replaceFirst(Regex("""^(?:(?:hey|హే)\s*)?(?:jar\s*vis|జార్విస్|జార్వీస్|జార్విసూ|జార్విసు|జార్విస్స్)\s+"""),"")
        .replaceFirst(Regex("""^(?:విక్రమ్|విక్రం|vikram) """),"")
        .replace(Regex("""రీ\s+ల్"""),"రీల్").replace(Regex("""తయా\s+రు"""),"తయారు")
        .replace(Regex("""స్టూ\s+డియో"""),"స్టూడియో")
        .replace(Regex("""చే\s+యి"""),"చేయి")
    private val studio=Regex("""(?:(?:open|launch|start) (?:the )?(?:video|reel) (?:studio|editor)|(?:వీడియో|విడియో|video|రీల్|reel) (?:స్టూడియో|studio|ఎడిటర్|editor) (?:ఓపెన్|open|ఓపన్|స్టార్ట్)\s*(?:చేయి|చెయ్యి|చెయ్|చేయ్|చేయండి|చేసేయ్|chey|cheyyi))""")
    fun opensStudio(raw:String)=studio.matches(raw)
    private val flow=Regex("""(?i)(?:google[\s+.]*flow|flow\.google|labs\.google[^\s]*?/flow|గూగుల్\s*ఫ్లో|(?:^|[^\p{L}])flow\s+(?:ai|website)|ఫ్లో\s*ఏఐ)""")
    fun flowTarget(target:String):Boolean {
        val value=target.lowercase().replace("\\/","/").replace("%2f","/").replace("%20"," ")
        return flow.containsMatchIn(value) || value.trim()=="flow" || value.contains("\"flow\"")
    }
    fun explicitFlow(spoken:String):Boolean {
        val raw=clean(spoken)
        if(Regex("""వద్దు|వొద్దు|చేయొద్దు|without|don't|do not|instead of""").containsMatchIn(raw)) return false
        return flow.containsMatchIn(spoken) || raw in setOf("open flow","launch flow","ఫ్లో ఓపెన్ చేయి","ఫ్లో ఓపెన్ చెయ్")
    }
    fun blockFlow(spoken:String,target:String)=flowTarget(target) && !explicitFlow(spoken)
    private val simple=Regex("""^(?:నాకు\s+)?(?:ఒక\s+)?(?:(?:తెలుగు|telugu)\s+)?(?:రీల్స్|రీల్|వీడియో|విడియో|video|reels?)\s+(?:(?:తయారు|క్రియేట్|create|generate|జనరేట్)\s*)?(?:చేయి|చెయ్|చేయ్|చేయండి|చెయ్యి|చేసేయ్|chey|cheyyi)$|^(?:create|make|generate) (?:a )?(?:telugu )?(?:video|reel)$""")
    fun needsTopic(raw:String)=simple.matches(raw)
    fun local(query:String):Boolean {
        val raw=clean(query)
        return opensStudio(raw) || needsTopic(raw) || parse(raw)!=null
    }
    private val order=Regex("""^(?:(?:నాకు|ఒక|please)\s+)*(.+?)\s+(?:మీద|గురించి|పై)\s+(?:ఒక\s+)?(?:(\d{1,3})\s*(?:సెకండ్ల|సెకన్ల|సెకనులు|సెకన్లలో|సెకండ్స్|సెకండ్లలో|సెకన్లు|seconds?|sec)\s+)?(?:(?:తెలుగు|telugu)\s+)?(?:రీల్|రీల్స్|reels?|వీడియో|విడియో|video)\s+(?:తయారు\s*|క్రియేట్\s*|create\s*|మేక్\s*|జనరేట్\s*|generate\s*)?(?:చేయి|చేయండి|చెయ్|చేయ్|చెయ్యి|చేసేయ్|చెయ్యండి|చెయి|చేసేయి|చేసి ఇవ్వు|చేసి పెట్టు|chey|cheyyi)$""")
    fun parse(raw:String):Order? {
        val s=raw.trim().lowercase().replace(Regex("""\s+""")," ")
        if(s.length !in 5..220 || '?' in s || Regex("""^(?:search|find|google|look up|గూగుల్|వెతుకు|సెర్చ్)\s""").containsMatchIn(s)) return null
        if(explicitFlow(s) || Regex("""(?:do not|don't|ఎలా|ఎందుకు|runway|pika|canva|youtube|యూట్యూబ్|వద్దు|చేయొద్దు)""").containsMatchIn(s)) return null
        val line=s.replace(Regex("""(\d+)\s*సెకండ్స్\s*(?:ది|లో)\s+"""),"$1 సెకండ్స్ ")
            .replace(Regex("""(?:పదిహేను|fifteen)\s*(?=సెక|second)"""),"15 ")
            .replace(Regex("""(?:పది|ten)\s+(?=సెక|second)"""),"10 ")
            .replace(Regex("""(?:సెకనుల|సెకండ్స్|సెకండులు|సెకండ్ల|సెకన్స్|సెకన్లు|సెకన్ల)\s+"""),"సెకన్ల ")
            .replace(Regex("""(?:జెనరేట్|జెనరేటు|జనరేటు|జెనరేట్‌)"""),"జనరేట్")
            .replace(Regex("""(?:ముప్పై|ముప్పయి)\s+సెక"""),"30 సెక")

            .replace(Regex("""\s+(మీద|గురించి|పై)\s+ఒక్క\s+""")," $1 ")
            .replace(Regex("""\s+(meeda|mida|gurinchi)\s+""")," మీద ")
            .replace(Regex("""\s+రీలు\s+""")," రీల్ ")
        Regex("""^(?:make|create|generate) (?:an? )?(?:ai|wan) (?:video|reel) (?:of|about|on) (.+)$""")
            .matchEntire(line)?.let { return request("AI "+it.groupValues[1],"") }
        val normalized=line.replace(Regex("""^(.+?)\s+((?:\d+\s*(?:సెకన్ల|seconds?)\s+)?(?:వీడియో|విడియో|రీల్|video|reel)\s+(?:జనరేట్|క్రియేట్|తయారు|generate|create).+)$""")) { hit ->
            val subject=hit.groupValues[1]
            if(Regex("""(?:మీద|గురించి|పై|ఒక|తెలుగు|telugu|ఒక్క)$""").containsMatchIn(subject) ||
                subject in setOf("నాకు","ఒక","please") || Regex("""(?:ఎలా|how|why|ఎందుకు|can you|don't|do not|without|వద్దు|కాదు)""").containsMatchIn(subject)) hit.value
            else subject+" మీద "+hit.groupValues[2]
        }
        val m=order.matchEntire(line) ?: order.matchEntire(normalized) ?: Regex("""^(?:make|create|generate) (?:a )?(?:(\d{1,3})[ -](?:sec|seconds?) )?(?:telugu )?(?:reel|video) (?:on|about|of) (.+)$""").matchEntire(line)?.let {
            return request(it.groupValues[2],it.groupValues[1])
        } ?: return null
        return request(m.groupValues[1],m.groupValues[2])
    }
    private fun request(topic:String,duration:String):Order? {
        val seconds=duration.toIntOrNull() ?: 30
        return if(seconds in 3..180 && topic.length in 1..100) Order(topic,seconds) else null
    }

    fun cuts(available:List<Long>,target:Long):List<Long> {
        require(available.isNotEmpty() && available.all { it>=1500L } && target>=1500L)
        require(available.sum()>=target) { "Only "+available.sum()/1000+"s available • add clips or shorten reel" }
        val count=available.indices.first { available.take(it+1).sum()>=target }+1
        val result=available.take(count).toMutableList()
        var excess=result.sum()-target
        while(excess>0) {
            val longest=result.indices.maxByOrNull { result[it] }!!
            val take=minOf(excess, maxOf(1L,excess/count),result[longest]-1500L)
            require(take>0) { "Clips too short for this timing" }
            result[longest]-=take
            excess-=take
        }
        return result
    }

    fun levels(pcm:ByteArray):List<Int> = List((pcm.size+959)/960) { frame ->
        var sum=0
        val from=frame*960
        val end=minOf(pcm.size,from+960)
        for(i in from until end-1 step 2)
            sum+=kotlin.math.abs((pcm[i+1].toInt() shl 8) or (pcm[i].toInt() and 255))
        sum/maxOf(1,(end-from)/2)
    }

    data class Word(val text:String,val start:Long,val end:Long)
    // Approximate word timing weighted by base letters, skipping quiet windows.
    fun words(text:String,start:Long,end:Long,levels:List<Int>):List<Word> {
        val parts=text.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if(parts.isEmpty() || end<=start) return emptyList()
        val threshold=maxOf(60,(levels.maxOrNull() ?: 0)/35)
        val voiced=levels.indices.filter { it*20L in start until end && levels[it]>=threshold }
        val weights=parts.map { it.count { ch->ch.isLetterOrDigit() }.coerceIn(2,10) }
        val total=weights.sum()
        var n=0
        return parts.mapIndexed { i,word ->
            val first=n
            n+=weights[i]
            if(voiced.size<parts.size) Word(word,start+(end-start)*first/total,start+(end-start)*n/total)
            else {
                val a=voiced[voiced.size*first/total]*20L
                val b=voiced[(voiced.size*n/total-1).coerceAtLeast(voiced.size*first/total)]*20L+20
                Word(word,a,minOf(b,end))
            }
        }
    }
}
