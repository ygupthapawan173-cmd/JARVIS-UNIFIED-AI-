package com.jarvis.assistant.automation.features

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Phone-side skills and departments. No cloud computer, no bank, no meeting bot. */
object BotFeatures {
    private const val PREFS = "jarvis_bot_features"
    private const val KEY = "skills"
    private const val MAX = 30

    private val names = setOf("teach_skill", "run_skill", "list_skills", "forget_skill", "list_departments")

    private val departments = listOf(
        "voice" to "వినడం, మాట్లాడటం",
        "screen" to "తెర చూడటం, నొక్కడం",
        "pc" to "కంప్యూటర్ ఆన్‌లో ఉంటే పని",
        "skills" to "నేర్పిన పనులు",
        "upgrade" to "తనను తాను అప్‌డేట్"
    )

    private val risky = listOf("delete", "uninstall", "shutdown", "format", "pay", "transfer", "డిలీట్", "తొలగించు")

    fun handles(name: String) = name in names

    fun declarations(): List<JSONObject> = listOf(
        FeatureTools.decl(
            "teach_skill",
            "Save a procedure the user just taught, in any language (Telugu: ఇది నేర్చుకో, స్కిల్ చేసుకో). Stores the spoken steps. Does not run them.",
            mapOf(
                "name" to FeatureTools.prop("STRING", "Short skill name, as the user said it."),
                "steps" to FeatureTools.prop("STRING", "The exact procedure to remember, in the user's words.")
            ),
            listOf("name", "steps")
        ),
        FeatureTools.decl(
            "run_skill",
            "Run a saved skill by name (Telugu: ఆ స్కిల్ చెయ్). If the result says needs_confirm, ask once in Telugu and call again with confirm=true only after the user says yes.",
            mapOf(
                "name" to FeatureTools.prop("STRING", "Saved skill name."),
                "confirm" to FeatureTools.prop("BOOLEAN", "True only after the user confirmed a risky skill.")
            ),
            listOf("name")
        ),
        FeatureTools.decl("list_skills", "List saved skills. Telugu: స్కిల్స్ చెప్పు."),
        FeatureTools.decl(
            "forget_skill",
            "Delete one saved skill after the user asks. Telugu: ఆ స్కిల్ మర్చిపో.",
            mapOf("name" to FeatureTools.prop("STRING", "Saved skill name.")),
            listOf("name")
        ),
        FeatureTools.decl("list_departments", "List ULTRON departments. Telugu: విభాగాలు చెప్పు. These are roles in this app, not separate computers.")
    )

    suspend fun execute(context: Context, name: String, args: JSONObject, result: JSONObject): Boolean {
        if (!handles(name)) return false
        when (name) {
            "teach_skill" -> teach(context, args, result)
            "run_skill" -> run(context, args, result)
            "list_skills" -> list(context, result)
            "forget_skill" -> forget(context, args, result)
            "list_departments" -> departments(result)
        }
        return true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context): JSONArray = try {
        JSONArray(prefs(context).getString(KEY, "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun save(context: Context, items: JSONArray) {
        prefs(context).edit().putString(KEY, items.toString()).apply()
    }

    private fun cleanName(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ").take(40)

    private fun teach(context: Context, args: JSONObject, result: JSONObject) {
        val name = cleanName(args.optString("name"))
        val steps = args.optString("steps").trim().take(2000)
        if (name.length < 2 || steps.length < 2) {
            result.put("success", false)
            result.put("message", "పేరు మరియు అడుగులు చెప్పండి.")
            return
        }
        val items = load(context)
        val kept = JSONArray()
        for (i in 0 until items.length()) {
            val row = items.optJSONObject(i) ?: continue
            if (row.optString("name") != name) kept.put(row)
        }
        while (kept.length() >= MAX) kept.remove(0)
        kept.put(JSONObject().put("name", name).put("steps", steps).put("risky", risky.any { steps.contains(it, true) }))
        save(context, kept)
        result.put("success", true)
        result.put("message", "స్కిల్ గుర్తుంచుకున్నాను: $name")
    }

    private suspend fun run(context: Context, args: JSONObject, result: JSONObject) {
        val name = cleanName(args.optString("name"))
        val items = load(context)
        var found: JSONObject? = null
        for (i in 0 until items.length()) {
            val row = items.optJSONObject(i) ?: continue
            if (row.optString("name") == name) found = row
        }
        if (found == null) {
            result.put("success", false)
            result.put("message", "అలాంటి స్కిల్ లేదు.")
            return
        }
        if (found.optBoolean("risky")) {
            val ok = com.jarvis.assistant.security.SecurityGate.approve(
                context,
                "Run risky skill: $name",
                found.optString("steps").take(300),
                true
            )
            if (!ok) {
                result.put("success", false)
                result.put("message", "వినియోగదారు అనుమతి ఇవ్వలేదు.")
                return
            }
        }
        result.put("success", true)
        result.put("steps", found.optString("steps"))
        result.put("message", "స్కిల్ దొరికింది. ఈ అడుగులు చేయండి: " + found.optString("steps"))
    }

    private fun list(context: Context, result: JSONObject) {
        val items = load(context)
        val names = JSONArray()
        for (i in 0 until items.length()) names.put(items.optJSONObject(i)?.optString("name"))
        result.put("success", true)
        result.put("skills", names)
        result.put("message", if (names.length() == 0) "స్కిల్స్ లేవు." else "స్కిల్స్: $names")
    }

    private fun forget(context: Context, args: JSONObject, result: JSONObject) {
        val name = cleanName(args.optString("name"))
        val items = load(context)
        val kept = JSONArray()
        var removed = false
        for (i in 0 until items.length()) {
            val row = items.optJSONObject(i) ?: continue
            if (row.optString("name") == name) removed = true else kept.put(row)
        }
        save(context, kept)
        result.put("success", removed)
        result.put("message", if (removed) "స్కిల్ తీసేశాను: $name" else "అలాంటి స్కిల్ లేదు.")
    }

    private fun departments(result: JSONObject) {
        val rows = JSONArray()
        departments.forEach { (id, work) ->
            rows.put(JSONObject().put("id", id).put("work", work))
        }
        result.put("success", true)
        result.put("departments", rows)
        result.put("message", "విభాగాలు: వాయిస్, స్క్రీన్, PC, స్కిల్స్, అప్‌గ్రేడ్. ఇవి ఒకే ఫోన్ యాప్‌లో పాత్రలు.")
    }
}
