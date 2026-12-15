package com.jarvis.assistant.pro

import android.content.Context
import android.content.Intent
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ui.part12.QuantTerminalActivity
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Validate actual current user speech, not a model-generated argument. */
object QuantOpenIntent {
    internal fun matches(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.isEmpty() || t.length > 220) return false
        if (listOf("don't", "don’t", "do not", "not open", "never open", "without opening", "వద్దు", "తెరవకు", "చూపించకు", "చేయకు", "ఓపెన్ చేయొద్దు", "ఓపెన్ చెయ్యకు").any(t::contains)) return false
        val subject = listOf("trading terminal", "trading dashboard", "sovereign terminal", "quant terminal", "market dashboard",
            "ట్రేడింగ్ టెర్మినల్", "ట్రేడింగ్ టర్మినల్", "ట్రేడింగ్ డాష్", "ట్రేడింగ్ డ్యాష్", "సావరిన్ టెర్మినల్",
            "sovereign dashboard", "trading screen", "ట్రేడింగ్ స్క్రీన్").any(t::contains)
        val verb = Regex("\\b(open|show|display)\\b").containsMatchIn(t) ||
            listOf("చూపించు", "చూపించండి", "చూపించమ", "తెరువు", "తెరవు", "ఓపెన్", "ఓపెన్ చెయ్").any(t::contains)
        return subject && verb
    }
    suspend fun openFromSpeech(context: Context, transcript: String): Boolean {
        if (!matches(transcript) || !QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID)) return false
        return withContext(Dispatchers.Main) {
            if (!JarvisApp.isAppForeground.value || !QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID)) false
            else {
                context.startActivity(Intent(context, QuantTerminalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                true
            }
        }
    }
}
