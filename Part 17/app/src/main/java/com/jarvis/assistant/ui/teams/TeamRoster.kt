package com.jarvis.assistant.ui.teams

import java.util.Locale

object TeamRoster {
    const val VIDEO = "Video"
    const val CODE = "Coding"
    const val ALL = "All"
    const val END = "End"

    data class Person(val name: String, val aliases: String, val voice: String, val role: String, val brief: String)
    data class Seat(val team: String, val person: Person) {
        val name get() = person.name
        val role get() = person.role
        val brief get() = person.brief
        val key get() = "$team / $role"
        val voice get() = person.voice
        val pitch get() = if (name == "Jarvis") 0.84f else 1f
        fun prompt() = "You are $name, the $key adviser at a JARVIS meeting. Your focus is $brief. " +
            "Respond only as yourself, in natural conversational Telugu. If given a question answer it directly in up to two sentences. " +
            "Otherwise give one specific suggestion in one sentence. Never invent progress or statistics. " +
            "Discussion only, no device actions, no tools. Videos are posted manually."
    }

    private fun group(team: String, vararg items: Person) = items.map { Seat(team, it) }

    val chairs = group("Management",
        Person("Jarvis", "జార్విస్|జార్వీస్", "Charon", "Master", "టీమ్ లక్ష్యం"), Person("Lia", "లియా|లియ", "Kore", "Meeting", "చర్చించాల్సిన అంశం"),
        Person("Maya", "మాయ|మాయా", "Achernar", "Memory", "గుర్తుంచుకోవాల్సిన నిర్ణయాలు"), Person("Arjun", "అర్జున్|అర్జున", "Iapetus", "Planning", "తదుపరి పని"))
    val video = group(VIDEO,
        Person("Vikram", "విక్రమ్|విక్రం", "Algenib", "Director", "రీల్ కాన్సెప్ట్"), Person("Tara", "తార|తారా", "Zephyr", "Trend", "ట్రెండ్ ఎంపిక"),
        Person("Aditya", "ఆదిత్య|ఆదిత్యా", "Charon", "Research", "వాస్తవాల తనిఖీ"), Person("Ananya", "అనన్య|అనన్యా", "Aoede", "Script", "తెలుగు స్క్రిప్ట్"),
        Person("Kiran", "కిరణ్|కిరణ", "Puck", "Hook", "మొదటి మూడు సెకన్లు"), Person("Ravi", "రవి", "Achird", "Collector", "ఓపెన్ వీడియోల సేకరణ"),
        Person("Meera", "మీరా|మీర", "Gacrux", "License", "లైసెన్స్, క్రెడిట్స్"), Person("Isha", "ఈషా|ఇషా|ఈశ", "Autonoe", "Vision", "దృశ్యాల విశ్లేషణ"),
        Person("Dev", "దేవ్|దేవ", "Umbriel", "Selection", "క్లిప్స్ ఎంపిక"), Person("Siri", "సిరి", "Despina", "Voice", "వాయిస్ ఓవర్"),
        Person("Rohan", "రోహన్|రోహన", "Algieba", "Music", "నేపథ్య సంగీతం"), Person("Ryan", "రయాన్|రాయన్|ర్యాన్", "Sadachbia", "Editor", "కట్స్, ట్రాన్సిషన్స్"),
        Person("Kavya", "కావ్య|కావ్యా", "Erinome", "Subtitle", "తెలుగు సబ్‌టైటిల్స్"), Person("Neel", "నీల్", "Schedar", "Quality", "వీడియో నాణ్యత"),
        Person("Riya", "రియా|రియ", "Laomedeia", "Marketing", "క్యాప్షన్, హ్యాష్‌ట్యాగ్స్"))
    val code = group(CODE,
        Person("Alex", "అలెక్స్|ఎలెక్స్|అలెక్స", "Orus", "Coding", "కోడ్ మార్పులు"), Person("Max", "మాక్స్|మ్యాక్స్", "Fenrir", "Debug", "లోపాల కారణం"),
        Person("Nisha", "నిషా|నిశా", "Leda", "Testing", "టెస్ట్ కేసులు"), Person("Ira", "ఇరా|ఐరా", "Callirrhoe", "Plugin", "ప్లగిన్ అనుసంధానం"),
        Person("Surya", "సూర్య|సూర్యా", "Enceladus", "Device", "ఫోన్‌లో పరీక్షలు"), Person("Sana", "సనా|సన", "Vindemiatrix", "Research", "ఓపెన్ సోర్స్ ప్రత్యామ్నాయాలు"),
        Person("Varun", "వరుణ్|వరుణ", "Sadaltager", "Architecture", "యాప్ నిర్మాణం"), Person("Ethan", "ఈథన్|ఈతన్|ఇథన్", "Zubenelgenubi", "GitHub", "కమిట్ తనిఖీ"),
        Person("Jay", "జే|జయ్", "Rasalgethi", "Build", "APK బిల్డ్"), Person("Rudra", "రుద్ర|రుద్రా", "Alnilam", "Code Review", "కోడ్ సమీక్ష"),
        Person("Diya", "దియా|దియ", "Pulcherrima", "UI/UX", "స్క్రీన్ డిజైన్"), Person("Sara", "సారా|సార", "Sulafat", "Release", "రిలీజ్ తనిఖీలు"))

    fun seats(scope: String) = when (scope) {
        VIDEO -> video
        CODE -> code
        else -> chairs + video + code
    }

    private fun tokens(text: String) = text.lowercase(Locale.ROOT)
        .replace("\u200C","").replace("\u200D","")
        .split(Regex("""[^\p{L}\p{M}\p{N}]+""")).filter { it.isNotBlank() }

    fun addressed(text: String, members: List<Seat>): Seat? {
        val words = tokens(text)
        // A wake word before another participant is not a request to the chair.
        val candidates = members.associateBy { it.name.lowercase(Locale.ROOT) }.toMutableMap()
        for (seat in members) seat.person.aliases.split('|').forEach { candidates[it] = seat }
        val matches = words.mapNotNull { candidates[it] }
        return matches.firstOrNull { it.name != "Jarvis" } ?: matches.firstOrNull()
    }

    // Live audio can deliver half a word per packet. Match the whole request including
    // the imperative, without trusting word boundaries introduced by the recognizer.
    private val join = Regex("""^(?:(?:hey|హే|హాయ్)?(?:jarvis|జార్విస్ూ|జార్విసు|జార్విస్|జార్వీస్|జార్విస|జార్విసూ))?(?:please|ఇప్పుడు|నాకు|మన|ఒక|దయచేసి)*(?:(coding|కోడింగ్|కోడింగు|video|వీడియో|విడియో|all|అందరి)(?:team|టీమ్|టీం|టీము|డిపార్ట్మెంట్|department)?(?:తో|తోటి|కి|ను|ని)?)?(?:team|టీమ్|టీం)?(?:meeting|మీటింగ్|మీటింగు|మీటింగ్స్)(?:room|రూమ్|రూం|రూము|రూమ)?(?:నే|ని|ను|లోకి|కు|కి|లో)?(?:open|ఓపెన్|ఓపెన|ఓపన్|ఆన్|on|స్టార్ట్|start|రెడీ|ready|ఏర్పాటు|మొదలు|ప్రారంభించు|పెట్టు|పెట్టండి)(?:చేయి|చెయ్|చెయ్యి|చేయ్|చెయి|చేసేయి|చేసేయ్|చేసేయండి|చెయ్యండి|చేయండి|పెట్టు|పెట్టండి|chey|cheyi|cheyyi|cheyandi|cheya)?(?:ప్లీజ్|please)?$""")
    private val englishJoin = Regex("""^(?:hey)?(?:jarvis)?(?:please)?(?:open|launch|start|join|enter|ఓపెన్|స్టార్ట్)(?:the|a|my)?(coding|video|all|కోడింగ్|వీడియో)?(?:team)?(?:meeting|మీటింగ్)(?:room|రూమ్|రూం)?(?:please)?$""")
    private fun fromAudio(raw: String): String? {
        if (raw.length !in 5..180) return null
        val line = tokens(raw).joinToString("")
        val m = join.matchEntire(line) ?: englishJoin.matchEntire(line) ?: return null
        return when (m.groupValues[1]) {
            "coding", "కోడింగ్", "కోడింగు" -> CODE
            "video", "వీడియో", "విడియో" -> VIDEO
            else -> ALL
        }
    }

    // Match entire requests. Do not trigger on questions, negations or scheduling.
    fun command(raw: String): String? {
        fromAudio(raw)?.let { return it }
        val s = raw.lowercase(Locale.ROOT).replace("\u200C", "").replace("\u200D", "").replace(Regex("""[.,!?।…]+"""), " ")
            .trim().replace(Regex("""\s+"""), " ")
            .replaceFirst(Regex("""^(?:(?:hey |హే )?(?:jarvis|జార్విస్|జార్వీస్) )?(?:please |ఇప్పుడు )?"""), "")
            .replace("మీటింగు", "meeting").replace("మీటింగ్", "meeting")
            .replace("వీడియో", "video").replace("కోడింగ్", "coding").replace("టీమ్", "team")
            .replace("టీం", "team").replace("స్టార్ట్", "start")
        val clean = s.replace(Regex("""(?:team|టీమ|టీము|డిపార్ట్మెంట్|డిపార్టుమెంట్)\s*(?:తోటి|తో|ని|ను|కి|కు)"""), "team ")
            .replace("టీముతో","team").replace("డిపార్ట్మెంట్","team")
            .replace("meeting room","meeting").replace("meeting రూమ్","meeting")
            .replace("meetingని","meeting").replace("meetingను","meeting")
            .replace("ఓపెన్","open").replace("ఆన్","on").replace("మొదలు","start")
            .replace(Regex("""\s+""")," ").trim()
            .replaceFirst(Regex("""^(?:నాకు |మన |ఒక |ఇప్పుడు |దయచేసి |please )+"""), "")
            .removeSuffix(" please").removeSuffix(" ప్లీజ్")
        if (clean in setOf("meeting end చేయండి","meeting ఆపండి","meeting ముగించేయ్","meeting క్లోజ్ చేయి",
                "end team meeting","stop team meeting","meeting కట్ చేయి")) return END
        val verb = """(?:చేయండి|చెయ్యండి|చేయి|చెయ్యి|చెయ్|చేయ్|చెయి|చేసేయ్|చేసేయి|చేసేయండి|పెట్టు|పెట్టండి|chey|cheyyi|cheya|cheyandi)"""
        val group = """(?:(video|coding|all) )?(?:team )?"""
        val named = Regex("""$group(?:తో )?meeting (?:(?:on|start|open|రెడీ|ఏర్పాటు|కనెక్ట్|సెట్|కాల్)(?: ?$verb)?|ప్రారంభించండి|ప్రారంభించు|పెట్టు|పెట్టండి|మొదలుపెట్టు)""").matchEntire(clean)
            ?: Regex("""(?:start|open|call|join|begin|launch|turn on) (?:a |the )?$group(?:meeting)""").matchEntire(clean)
            ?: Regex("""(?:start|call|open) (?:a |the )?meeting with (?:the )?(coding|video) team""").matchEntire(clean)
        if (named != null) return when(named.groupValues[1]) {
            "coding" -> CODE
            "video" -> VIDEO
            else -> ALL
        }
        if (s in setOf("end meeting","end the meeting","stop meeting","close meeting",
                "meeting ఆపు","meeting ముగించు","meeting ముగించండి","meeting end చేయి")) return END
        if (s in setOf("meeting on","meeting ఆన్","meeting ఆన్ చేయ్","meeting ఆన్ చేయి","meeting ఆన్ చెయ్","meeting ఆన్ చెయ్యి",
                "meeting మొదలు పెట్టు","meeting స్టార్ట్ చేయ్","meeting start చేయ్","start the meeting",
                "assemble everyone","call all agents",
                "అందరినీ meeting కి పిలువు","అందరినీ meetingకి పిలువు","meeting కి అందరినీ పిలువు",
                "meetingకి రమ్మను","meeting కి రమ్మను","meetingకి అందరినీ పిలువు","meetingకి అందరూ రండి","meeting కి అందరూ రండి","meeting కి అందరినీ రమ్మను","meetingకి అందరినీ రమ్మను","meeting కి అందరినీ పిలవండి","meetingకి రమ్మని చెప్పు","meeting కి రండి","meetingకి రండి","మీటింగ్కి అందరినీ పిలువు",
                "అందరూ అసెంబుల్ అవ్వండి")) return ALL
        val prefix = Regex("""(?:start|call|open|begin|join) (?:a |the )?(?:(video|coding|all) )?(?:team )?meeting""")
        val suffix = Regex("""(?:(video|coding|all) )?(?:team )?meeting (?:ప్రారంభించు|పెట్టు|పిలువు|మొదలుపెట్టు|start(?: ?(?:చేయి|చెయ్|చెయ్యి|చేయండి|chey|cheyyi|cheya))?)""")
        val match = prefix.matchEntire(s) ?: suffix.matchEntire(s) ?: return null
        return when(match.groupValues[1]) {
            "video" -> VIDEO
            "coding" -> CODE
            else -> ALL
        }
    }
}
