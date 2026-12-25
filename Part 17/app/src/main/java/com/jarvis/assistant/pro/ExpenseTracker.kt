package com.jarvis.assistant.pro

import com.jarvis.assistant.automation.features.ProductivityStore
import org.json.JSONObject
import java.util.Locale

/**
 * Local, private Expense & UPI SMS Tracker built on ProductivityStore.EXPENSE.
 * Everything stays strictly on-device; nothing is uploaded externally.
 */
object ExpenseTracker {

    data class ParsedExpense(val amount: Double, val category: String, val note: String)

    private val CATEGORY_RULES = listOf(
        "Food" to listOf("swiggy", "zomato", "food", "lunch", "dinner", "breakfast", "coffee", "tea", "hotel", "restaurant", "biryani", "milk", "grocer"),
        "Travel" to listOf("uber", "ola", "rapido", "metro", "bus", "train", "irctc", "petrol", "diesel", "fuel", "auto", "cab", "flight", "ticket"),
        "Bills" to listOf("electricity", "power", "water", "wifi", "broadband", "jio", "airtel", "vi ", "recharge", "dth", "gas", "rent", "emi", "bill"),
        "Medical" to listOf("pharmacy", "apollo", "medplus", "doctor", "hospital", "clinic", "medicine", "tablet", "lab"),
        "Shopping" to listOf("amazon", "flipkart", "myntra", "meesho", "mart", "store", "shop", "mall")
    )

    fun inferCategory(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        for ((cat, words) in CATEGORY_RULES) {
            if (words.any { lower.contains(it) }) return cat
        }
        return "Other"
    }

    /** Extracts amount and merchant/category from a UPI/bank debit SMS or note, or null if not an expense. */
    fun parseFromText(raw: String): ParsedExpense? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val lower = clean.lowercase(Locale.ROOT)
        // Require a debit/spend indicator if text looks like a longer message
        val hasSpendSignal = Regex("(?:rs\\.?|inr|₹|debited|paid|spent|sent|txn|upi)").containsMatchIn(lower)
        if (!hasSpendSignal) return null
        if (lower.contains("credited to") && !lower.contains("debited")) return null

        val match = Regex("(?:rs\\.?|inr|₹)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE).find(clean)
            ?: Regex("(?:debited|paid|spent|sent)\\s+(?:rs\\.?|inr|₹)?\\s*([0-9,]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE).find(clean)
            ?: return null
        val amount = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount > 10_000_000.0) return null

        val cat = inferCategory(clean)
        val note = clean.replace(Regex("\\s+"), " ").take(120)
        return ParsedExpense(amount, cat, note)
    }

    fun add(amount: Double, category: String, note: String, currency: String = "INR") {
        val item = JSONObject()
            .put("text", note.trim().ifBlank { category })
            .put("amount", amount)
            .put("currency", currency.trim().ifBlank { "INR" }.uppercase(Locale.ROOT))
            .put("category", category.trim().ifBlank { inferCategory(note) })
        ProductivityStore.add(ProductivityStore.EXPENSE, item)
    }

    fun summaryJson(days: Int = 30, nowMs: Long = System.currentTimeMillis()): JSONObject {
        val arr = ProductivityStore.load(ProductivityStore.EXPENSE)
        val dayCutoff = nowMs - 86_400_000L
        val periodCutoff = nowMs - days.coerceIn(1, 365) * 86_400_000L
        var todayTotal = 0.0
        var periodTotal = 0.0
        var count = 0
        val byCat = LinkedHashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ts = o.optLong("ts", 0L)
            val amt = o.optDouble("amount", 0.0)
            if (amt <= 0.0 || amt.isNaN()) continue
            if (ts == 0L || ts >= periodCutoff) {
                periodTotal += amt
                count++
                val cat = o.optString("category", "Other").ifBlank { "Other" }
                byCat[cat] = (byCat[cat] ?: 0.0) + amt
            }
            if (ts >= dayCutoff) todayTotal += amt
        }
        val cats = JSONObject()
        byCat.forEach { (k, v) -> cats.put(k, String.format(Locale.US, "%.2f", v).toDouble()) }
        return JSONObject()
            .put("days", days)
            .put("count", count)
            .put("today_total", String.format(Locale.US, "%.2f", todayTotal).toDouble())
            .put("period_total", String.format(Locale.US, "%.2f", periodTotal).toDouble())
            .put("by_category", cats)
    }
}
