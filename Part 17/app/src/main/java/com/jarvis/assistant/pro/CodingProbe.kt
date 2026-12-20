package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.ai.CodingEngine
import kotlinx.coroutines.*

/** Only a single arithmetic operator from the model can enter the test source. */
internal object CodingProbe {
    const val PATH = "test/pro/FeatureArithmeticProbeTest.kt"
    const val CREATE = "Complete Kotlin fun add(a: Int, b: Int) = a ? b. Return just the operator that implements addition."
    const val FIX = "Repair Kotlin fun add(a: Int, b: Int) = a - b. add(7, 2) returned 5, expected 9. Return just the replacement operator."
    fun operator(raw: String) = raw.trim().trim('`').trim().also {
        require(it in setOf("+","-","*")) { "Coding response was not a single arithmetic operator." }
    }
    private fun evaluate(op: String, a: Int, b: Int) = when (operator(op)) {
        "+" -> a+b
        "-" -> a-b
        else -> a*b
    }
    fun passes(op: String) = listOf(7 to 2, -3 to 9, 0 to -5).all { (a,b) -> evaluate(op,a,b) == a+b }
    fun source(op: String) = """package com.jarvis.assistant.pro

class FeatureArithmeticProbeTest {
    private fun add(a: Int, b: Int) = a ${operator(op)} b
    @org.junit.Test fun sum() {
        org.junit.Assert.assertEquals(9, add(7,2))
        org.junit.Assert.assertEquals(6, add(-3,9))
        org.junit.Assert.assertEquals(-5, add(0,-5))
    }
}
"""
    fun verifiedEdit(created: String, fixed: String): NativeCandidate.Edit {
        require(passes(created)) { "Generated function failed the baseline cases." }
        val broken = source("-")
        check(!passes("-"))
        val patch = NativeCandidate.Edit(PATH,NativeCandidate.sha(broken),"a - b","a " + operator(fixed) + " b")
        val repaired = NativeCandidate.applyEdit(patch,broken)
        require(passes(fixed) && repaired == source(created)) { "Repair failed regression checks." }
        val edit = NativeCandidate.Edit(PATH,"","",repaired)
        check(NativeCandidate.applyEdit(edit,null) == repaired)
        return edit
    }

    suspend fun live(c: Context, progress: (String) -> Unit): String {
        val token = NativeCandidate.savedAutomationToken(c) ?: return "Set up GitHub test access first."
        if (!CodingEngine.hasConfigured(c)) return "Configure a coding provider first."
        suspend fun ask(prompt: String): String {
            val answer = CodingEngine.generate(c,"Reply with exactly one symbol: +, - or *.",prompt)
            check(answer.ok) { "Provider request failed. Check provider status." }
            return operator(answer.text.orEmpty())
        }
        progress("Generating a Kotlin function…")
        val created = ask(CREATE)
        check(passes(created)) { "Initial generation failed." }
        progress("Testing an injected subtraction error and repairing it…")
        val attempt = ask(FIX)
        val fixed = if (passes(attempt)) attempt else {
            progress("First repair failed. Retrying with the observed result…")
            ask("Last implementation returned " + evaluate(attempt,7,2) +
                " for 7 and 2. Expected 9. Compute the sum of two integers, including negative inputs. " + CREATE)
        }
        val edit = verifiedEdit(created,fixed)
        val base = withContext(Dispatchers.IO) { NativeCandidate.mainHead() }
        val draft = NativeCandidate.draftFromEdits(base,listOf(edit))
        check(NativeCandidate.savedAutomationToken(c) == token)
        progress("Generated and repaired. Checking temporary test " + draft.id)
        val run = NativeCandidate.testStatus(draft)
        if (run == null) {
            val accepted = NativeCandidate.dispatch(draft,token)
            if (!accepted.startsWith("GitHub accepted candidate ")) return accepted
        }
        return withTimeoutOrNull(25 * 60_000L) {
            var status = run
            while (status?.finished != true) {
                delay(20000L)
                status = NativeCandidate.testStatus(draft)
                progress(status?.describe() ?: "Waiting for GitHub Actions…")
            }
            if (status?.verifiedGreen == true) "Coding + repair verified · " + status?.describe()
            else "Verification failed · " + status?.describe()
        } ?: "Verification pending. Check Actions for " + draft.id
    }
}
