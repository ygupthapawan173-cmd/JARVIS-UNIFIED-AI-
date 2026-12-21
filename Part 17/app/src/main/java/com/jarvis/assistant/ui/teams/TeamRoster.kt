package com.jarvis.assistant.ui.teams

import java.util.Locale

object TeamRoster {
    const val VIDEO = "Video"
    const val CODE = "Coding"
    const val ALL = "All"
    const val END = "End"

    data class Seat(val team: String, val role: String, val brief: String) {
        val key get() = "$team / $role"
        fun prompt() = "For this one reply only, speak as the $key adviser at our JARVIS meeting. " +
            "Say your role then give ONE short natural Telugu recommendation about $brief. " +
            "Use the latest discussion topic if available. No invented progress, no actions or tool calls. " +
            "Videos are for manual posting. Stop after your sentence."
    }

    private fun group(team: String, vararg items: Pair<String,String>) =
        items.map { Seat(team, it.first, it.second) }

    val chairs = group("Management",
        "Master" to "టీమ్ లక్ష్యం", "Meeting" to "చర్చించాల్సిన అంశం",
        "Memory" to "గుర్తుంచుకోవాల్సిన నిర్ణయాలు", "Planning" to "తదుపరి పని")
    val video = group(VIDEO,
        "Director" to "రీల్ కాన్సెప్ట్", "Trend" to "ట్రెండ్ ఎంపిక",
        "Research" to "వాస్తవాల తనిఖీ", "Script" to "తెలుగు స్క్రిప్ట్",
        "Hook" to "మొదటి మూడు సెకన్లు", "Collector" to "ఓపెన్ వీడియోల సేకరణ",
        "License" to "లైసెన్స్, క్రెడిట్స్", "Vision" to "దృశ్యాల విశ్లేషణ",
        "Selection" to "క్లిప్స్ ఎంపిక", "Voice" to "వాయిస్ ఓవర్",
        "Music" to "నేపథ్య సంగీతం", "Editor" to "కట్స్, ట్రాన్సిషన్స్",
        "Subtitle" to "తెలుగు సబ్‌టైటిల్స్", "Quality" to "వీడియో నాణ్యత",
        "Marketing" to "క్యాప్షన్, హ్యాష్‌ట్యాగ్స్")
    val code = group(CODE,
        "Coding" to "కోడ్ మార్పులు", "Debug" to "లోపాల కారణం",
        "Testing" to "టెస్ట్ కేసులు", "Plugin" to "ప్లగిన్ అనుసంధానం",
        "Device" to "ఫోన్‌లో పరీక్షలు", "Research" to "ఓపెన్ సోర్స్ ప్రత్యామ్నాయాలు",
        "Architecture" to "యాప్ నిర్మాణం", "GitHub" to "కమిట్ తనిఖీ",
        "Build" to "APK బిల్డ్", "Code Review" to "కోడ్ సమీక్ష",
        "UI/UX" to "స్క్రీన్ డిజైన్", "Release" to "రిలీజ్ తనిఖీలు")

    fun seats(scope: String) = when (scope) {
        VIDEO -> video
        CODE -> code
        else -> chairs + video + code
    }

    // Match entire requests. Do not trigger on questions, negations or scheduling.
    fun command(raw: String): String? {
        val s = raw.lowercase(Locale.ROOT).replace("\u200C", "").replace("\u200D", "").replace(Regex("""[.,!?।…]+"""), " ")
            .trim().replace(Regex("""\s+"""), " ")
            .replaceFirst(Regex("""^(?:(?:hey |హే )?(?:jarvis|జార్విస్|జార్వీస్) )?(?:please |ఇప్పుడు )?"""), "")
            .replace("మీటింగు", "meeting").replace("మీటింగ్", "meeting")
            .replace("వీడియో", "video").replace("కోడింగ్", "coding").replace("టీమ్", "team")
            .replace("టీం", "team").replace("స్టార్ట్", "start")
        if (s in setOf("end meeting","end the meeting","stop meeting","close meeting",
                "meeting ఆపు","meeting ముగించు","meeting ముగించండి","meeting end చేయి")) return END
        if (s in setOf("assemble everyone","call all agents",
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
