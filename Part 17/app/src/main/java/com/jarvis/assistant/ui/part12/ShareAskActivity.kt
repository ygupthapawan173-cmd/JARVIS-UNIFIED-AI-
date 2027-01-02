package com.jarvis.assistant.ui.part12

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ai.AiClient
import com.jarvis.assistant.ai.AiMessage
import com.jarvis.assistant.automation.features.ProductivityStore
import com.jarvis.assistant.pro.ExpenseTracker
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URI

/**
 * Share target ("Ask ULTRON"): receive shared text/links/messages from any app for instant
 * Telugu/English summary, reply drafting, phishing/scam URL check, or local note/expense saving.
 */
class ShareAskActivity : AppCompatActivity() {

    companion object {
        private val SCAM_WORDS = listOf(
            "kyc", "suspended", "blocked", "verify immediately", "claim prize", "lottery",
            "won", "urgent update", "upi pin", "refund link", "click here", "apk"
        )

        fun inspectUrlSafety(text: String): List<String> {
            val findings = mutableListOf<String>()
            val urls = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(text).map { it.value }.toList()
            for (raw in urls) {
                val host = runCatching { URI(raw).host?.lowercase().orEmpty() }.getOrDefault("")
                if (raw.startsWith("http://", ignoreCase = true)) findings.add("Insecure HTTP link: $host")
                if (host.startsWith("xn--")) findings.add("Punycode (homograph risk) domain: $host")
                if (Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$").matches(host)) findings.add("Raw IP URL (suspicious): $host")
                if (host in setOf("bit.ly", "tinyurl.com", "t.co", "rb.gy", "is.gd")) findings.add("Shortened URL hides final destination: $host")
                if (raw.endsWith(".apk", ignoreCase = true)) findings.add("Direct .apk download link detected")
            }
            val lower = text.lowercase()
            val hits = SCAM_WORDS.filter { lower.contains(it) }
            if (hits.isNotEmpty()) findings.add("Social-engineering keywords: ${hits.joinToString(", ")}")
            return findings.distinct()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (com.jarvis.assistant.updates.StartupGuard.recovering) {
            super.onCreate(null)
            startActivity(Intent(this, com.jarvis.assistant.updates.RecoveryActivity::class.java))
            finish()
            return
        }
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val col = UiKit.page(this, "Ask ULTRON")
        val shared = (intent?.getStringExtra(Intent.EXTRA_TEXT) ?: intent?.getStringExtra(Intent.EXTRA_SUBJECT) ?: "").trim()
        if (shared.isBlank()) {
            col.addView(UiKit.label(this, "No text or link was shared.", 14f))
            return
        }

        val previewCard = UiKit.card(this)
        previewCard.addView(UiKit.label(this, "Shared content", 14f, bold = true))
        previewCard.addView(UiKit.label(this, shared.take(700), 12f, muted = true))
        col.addView(previewCard)

        val safetyCard = UiKit.card(this)
        safetyCard.addView(UiKit.label(this, "Instant Safety & Scam Check", 14f, bold = true))
        val alerts = inspectUrlSafety(shared)
        val safetyText = if (alerts.isEmpty()) "No obvious scam or phishing patterns found locally." else alerts.joinToString("\n• ", prefix = "• ")
        safetyCard.addView(UiKit.label(this, safetyText, 12f))
        col.addView(safetyCard)

        val outputCard = UiKit.card(this)
        val resultView = TextView(this).apply {
            text = "Choose an action below."
            textSize = 13f
            setTextColor(UiKit.primary(this@ShareAskActivity))
        }
        outputCard.addView(resultView)
        col.addView(outputCard)

        fun ask(prompt: String) {
            resultView.text = "Thinking..."
            lifecycleScope.launch {
                val r = AiClient.chat(this@ShareAskActivity, "You are ULTRON, a helpful bilingual Telugu & English assistant.", listOf(AiMessage("user", "$prompt\n\nContent:\n$shared")))
                resultView.text = if (r.ok) r.text else "AI error: ${r.error}"
            }
        }

        val actions = UiKit.card(this)
        actions.addView(UiKit.button(this, "Summarize (Telugu & English)") {
            ask("Summarize this clearly in simple Telugu first, then 2 short English bullet points.")
        })
        actions.addView(UiKit.button(this, "Draft polite reply") {
            ask("Write 2 short reply options (1 English, 1 polite Telugu/English) to this message.")
        })
        actions.addView(UiKit.button(this, "Deep Scam / Fact Check") {
            ask("Analyze if this message or link has phishing, fake job, loan/KYC scam, or misinformation signs.")
        })
        actions.addView(UiKit.button(this, "Save as Note") {
            ProductivityStore.add(ProductivityStore.NOTE, JSONObject().put("text", shared.take(500)))
            Toast.makeText(this, "Saved to Notes", Toast.LENGTH_SHORT).show()
        })
        val parsedExpense = ExpenseTracker.parseFromText(shared)
        if (parsedExpense != null) {
            actions.addView(UiKit.button(this, "Save Detected Expense (₹${parsedExpense.amount})") {
                ExpenseTracker.add(parsedExpense.amount, parsedExpense.category, parsedExpense.note, "INR")
                Toast.makeText(this, "Expense saved", Toast.LENGTH_SHORT).show()
            })
        }
        col.addView(actions)
    }
}
