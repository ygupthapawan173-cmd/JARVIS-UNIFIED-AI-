package com.jarvis.assistant.pro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeCandidateTest {
    @Test fun exactPublicSourceReadingDoesNotGrantWriteAccess() {
        val manifest = "Part 17/app/src/main/AndroidManifest.xml"
        assertEquals(manifest, NativeCandidate.publicSourcePath(manifest))
        assertEquals("repo/" + manifest, NativeCandidate.voicePath(manifest, true))
        assertEquals(".github/workflows/build-apk.yml", NativeCandidate.publicSourcePath(".github/workflows/build-apk.yml"))
        assertEquals("Part 17/app/build.gradle.kts", NativeCandidate.publicSourcePath("Part 17/app/build.gradle.kts"))
        assertNull(NativeCandidate.publicSourcePath("../secret.kt"))
        assertNull(NativeCandidate.publicSourcePath("Part 17/../secret.kt"))
        assertNull(NativeCandidate.publicSourcePath("Part 17/local.properties"))
        assertNull(NativeCandidate.publicSourcePath("Part 17/signing.jks"))
        assertNull(NativeCandidate.publicSourcePath("file.kt?token=secret"))
        assertNull(NativeCandidate.publicSourcePath(".git/config"))
        assertNull(NativeCandidate.voicePath(manifest))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("repo/" + manifest))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("repo/.github/workflows/build-apk.yml"))
        assertEquals(listOf("repo/" + manifest), NativeCandidate.referenceSelection(listOf("repo/" + manifest)))
        assertEquals(emptyList<String>(), NativeCandidate.referenceSelection(listOf("repo/../secret.kt", "repo/local.properties")))
        assertEquals("util/ThemeManager.kt", NativeCandidate.voicePath("Part 17/app/src/main/java/com/jarvis/assistant/util/ThemeManager.kt"))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("data/model/ConversationState.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("repo/" + manifest))
        assertEquals(8, NativeCandidate.MAX_FILES)
        assertEquals(64, NativeCandidate.MAX_TOTAL_FILES)
        assertEquals(1_048_576, NativeCandidate.MAX_CANDIDATE_BYTES)
    }

    @Test fun editableAndReferenceSelectionRemainSeparate() {
        val editable = "ui/settings/ThemeSelectionBottomSheet.kt"
        val reference = "background/JarvisConversationService.kt"
        val selection = listOf(editable, reference, editable, "../unknown.kt")
        assertEquals(listOf(editable), NativeCandidate.editableSelection(selection))
        assertEquals(listOf(reference), NativeCandidate.referenceSelection(selection))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable(reference))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("res/layout/bottom_sheet_theme_selection.xml"))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("res/layout/item_memory.xml"))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("res/layout/item_naira_chat_message.xml"))
        org.junit.Assert.assertTrue(NativeCandidate.suggestPaths("change app theme").contains(editable))
    }

    @Test fun plansAllSupportedMatchesWithoutDroppingFiles() {
        val request = "theme personality dashboard internet model routing command parser accessibility chat memory offline calculator currency planner"
        val all = NativeCandidate.suggestAllPaths(request)
        val batches = NativeCandidate.planBatches(all + all + "pro/NativeCandidate.kt")
        org.junit.Assert.assertTrue(all.size > NativeCandidate.MAX_FILES)
        assertEquals(all, batches.flatten())
        org.junit.Assert.assertTrue(batches.all { it.size in 1..NativeCandidate.MAX_FILES })
        assertEquals(all.take(NativeCandidate.MAX_FILES), NativeCandidate.suggestPaths(request))
    }

    @Test fun combinedCandidateKeepsEveryBatchAndRejectsOverlap() {
        val base = "a".repeat(40)
        val paths = NativeCandidate.paths.take(9)
        val edits = paths.map { NativeCandidate.Edit(it, "b".repeat(64), "old", "new") }
        val first = NativeCandidate.draftFromEdits(base, edits.take(8))
        val second = NativeCandidate.draftFromEdits(base, edits.drop(8))
        val combined = NativeCandidate.combineDrafts(base, listOf(first, second))
        assertEquals(paths, combined.targets)
        assertEquals(NativeCandidate.sha(combined.json).take(16), combined.id)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.combineDrafts(base, listOf(first, first)) }.isFailure)
        val stale = NativeCandidate.draftFromEdits("c".repeat(40), edits.drop(8))
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.combineDrafts(base, listOf(first, stale)) }.isFailure)
        val sized = NativeCandidate.sizedBatches(paths, paths.associateWith { 50_000 })
        assertEquals(paths, sized.flatten())
        org.junit.Assert.assertTrue(sized.all { it.size <= 2 })
        val large = NativeCandidate.draftFromEdits(base, edits.map { it.copy(after = "x".repeat(20_000)) })
        org.junit.Assert.assertTrue(large.json.toByteArray(Charsets.UTF_8).size > 60_000)
        org.junit.Assert.assertTrue(runCatching {
            NativeCandidate.draftFromEdits(base, edits.map { it.copy(after = "x".repeat(120_000)) })
        }.isFailure)
    }

    @Test fun independentBatchesRunInBoundedWavesAndDependenciesStaySerial() {
        val a = "util/Alpha.kt"
        val b = "pro/Beta.kt"
        val c = "data/model/Gamma.kt"
        val batches = listOf(listOf(a), listOf(b), listOf(c))
        val separate = mapOf(a to "class Alpha", b to "class Beta", c to "class Gamma")
        assertEquals(listOf(batches.take(2), batches.drop(2)), NativeCandidate.executionWaves(batches, separate, 2))
        assertEquals(batches.map { listOf(it) }, NativeCandidate.executionWaves(batches, separate, 1))
        val linked = separate + (b to "class Beta : Alpha()")
        org.junit.Assert.assertFalse(NativeCandidate.independentBatches(listOf(a), listOf(b), linked))
        org.junit.Assert.assertFalse(NativeCandidate.independentBatches(listOf(a), listOf(b), separate + (b to null)))
        org.junit.Assert.assertFalse(NativeCandidate.independentBatches(listOf(a), listOf("util/Other.kt"), separate + ("util/Other.kt" to "class Other")))
        org.junit.Assert.assertFalse(NativeCandidate.independentBatches(listOf(a), listOf(a), separate))
        org.junit.Assert.assertFalse(NativeCandidate.independentBatches(listOf(a), listOf("res/values/colors.xml"), separate))
    }

    @Test fun partialCheckpointIsBoundToExactRequestRevisionAndBatchOrder() {
        val base = "a".repeat(40)
        val paths = NativeCandidate.paths.take(2)
        val batches = paths.map { listOf(it) }
        val first = NativeCandidate.draftFromEdits(base, listOf(NativeCandidate.Edit(paths.first(), "b".repeat(64), "old", "new")))
        val identity = NativeCandidate.checkpointIdentity(base, batches, "upgrade", emptyList())
        val raw = NativeCandidate.encodeCheckpoint(identity, listOf(first))
        assertEquals(listOf(first), NativeCandidate.decodeCheckpoint(raw, identity, base, batches))
        val changed = NativeCandidate.checkpointIdentity(base, batches, "different", emptyList())
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.decodeCheckpoint(raw, changed, base, batches) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.decodeCheckpoint(raw, identity, "c".repeat(40), batches) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.decodeCheckpoint(raw, identity, base, batches.reversed()) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.decodeCheckpoint(raw, identity, base, batches.take(1)) }.isFailure)
        org.junit.Assert.assertTrue(identity != NativeCandidate.checkpointIdentity(base, batches, "upgrade", listOf("reference")))
    }

    @Test fun targetedRepairUsesExactDiagnosticPathsAndFailsBackToFullScope() {
        val a = "util/MathSolver.kt"
        val b = "util/ThemeManager.kt"
        val targets = listOf(a, b)
        val full = NativeCandidate.repoPath(a)
        assertEquals(listOf(a), NativeCandidate.targetedRepairPaths(targets, full + ":42 Unresolved reference"))
        assertEquals(listOf(a), NativeCandidate.targetedRepairPaths(targets, "e: file:///home/runner/work/repo/" + full + ": (42, 5): Error"))
        assertEquals(listOf(a), NativeCandidate.targetedRepairPaths(targets, full.removePrefix("Part 17/") + ":42 Error"))
        assertEquals(targets, NativeCandidate.targetedRepairPaths(targets, "Compilation failed"))
        assertEquals(targets, NativeCandidate.targetedRepairPaths(targets, full + ":42 Error\napp/src/main/java/com/jarvis/assistant/Other.kt:9 Error"))
        assertEquals(targets, NativeCandidate.targetedRepairPaths(targets, "MathSolver.kt:42 Error"))
    }

    @Test fun persistentQueueRoundTripsInOrderAndRejectsDuplicatesOrUnsafeTasks() {
        val targets = listOf("util/MathSolver.kt")
        val first = NativeCandidate.queuedTask(" Improve math ", targets, emptyList())
        val second = NativeCandidate.queuedTask("Improve math again", targets, emptyList())
        assertEquals("Improve math", first.request)
        assertEquals(listOf(first, second), NativeCandidate.decodeQueue(NativeCandidate.encodeQueue(listOf(first, second))))
        assertEquals(emptyList<NativeCandidate.QueuedTask>(), NativeCandidate.decodeQueue("[]"))
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.encodeQueue(listOf(first, first)) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.queuedTask("ghp_fakecredential", targets, emptyList()) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.queuedTask("upgrade", listOf("pro/NativeCandidate.kt"), emptyList()) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.decodeQueue(NativeCandidate.encodeQueue(listOf(first)).replace(first.id, "0".repeat(64))) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.encodeQueue((1..9).map { NativeCandidate.queuedTask("task " + it, targets, emptyList()) }) }.isFailure)
    }

    @Test fun sourceOutlineIgnoresCommentsAndStringsAndFindsRelevantDeclaration() {
        val source = "package com.example\n" +
            "// class Fake\n/* outer /* fun Hidden */ class HiddenToo */\n" +
            "val message = \"class NotReal\"\n" +
            "class Actual\n" + "\n".repeat(3800) + "fun calculateTotal(): Int = 42\n"
        val symbols = NativeCandidate.sourceSymbols(source)
        assertEquals(listOf("message", "Actual", "calculateTotal"), symbols.map { it.name })
        val excerpt = NativeCandidate.planningExcerpt("util/Example.kt", source, "fix calculateTotal")
        org.junit.Assert.assertTrue(excerpt.contains("fun calculateTotal(): Int = 42"))
        org.junit.Assert.assertTrue(excerpt.length <= 3500)
        assertEquals("short", NativeCandidate.planningExcerpt("util/Example.kt", "short", "fix"))
        assertEquals(listOf("Actual"), NativeCandidate.sourceSymbols("/* class Fake */ class Actual").map { it.name })
    }

    @Test fun developmentTimingCountsRetriesAndOnlyEvaluatesVerifiedCompletion() {
        val timing = NativeCandidate.DevelopmentTiming(1_000L)
        timing.record("Planning", 5_000L)
        timing.record("Candidate CI", 120_000L)
        timing.record("Candidate CI", 180_000L)
        timing.record("Repair + reviews", 60_000L)
        val partial = timing.report(600_000L)
        org.junit.Assert.assertTrue(partial.contains("Candidate CI: 5m 0s"))
        org.junit.Assert.assertTrue(partial.contains("Partial session; target not evaluated"))
        org.junit.Assert.assertTrue(timing.report(901_000L, true).contains("15-minute target met"))
        org.junit.Assert.assertTrue(timing.report(901_001L, true).contains("15-minute target exceeded"))
        org.junit.Assert.assertTrue(runCatching { timing.record("Candidate CI", -1L) }.isFailure)
        assertEquals(0L, timing.elapsed(0L))
    }

    @Test fun compilerSymbolIndexRequiresExactSourceHashAndValidOffsets() {
        val source = "package com.example\n" + "\n".repeat(3600) + "fun String.calculateTotal() = length"
        val offset = source.indexOf("calculateTotal")
        val symbols = org.json.JSONArray().put(org.json.JSONObject().put("kind", "fun")
            .put("name", "calculateTotal").put("offset", offset))
        val index = org.json.JSONObject().put("schema", 1)
            .put("files", org.json.JSONObject().put(NativeCandidate.sha(source), symbols))
        val result = NativeCandidate.indexedSymbols(index, source)
        assertEquals(listOf(NativeCandidate.SourceSymbol("fun", "calculateTotal", offset)), result)
        val excerpt = NativeCandidate.planningExcerpt("util/Example.kt", source, "calculateTotal", result)
        org.junit.Assert.assertTrue(excerpt.contains("exact-source Kotlin PSI index"))
        org.junit.Assert.assertTrue(excerpt.contains("fun String.calculateTotal()"))
        assertNull(NativeCandidate.indexedSymbols(index, source + "\n"))
        symbols.getJSONObject(0).put("offset", -1)
        assertNull(NativeCandidate.indexedSymbols(index, source))
    }

    @Test fun sourcePlanUsesOnlyPinnedExistingSupportedTargets() {
        val path = "util/MathSolver.kt"
        val catalog = NativeCandidate.SourceCatalog("a".repeat(40), listOf(NativeCandidate.repoPath(path),
            NativeCandidate.repoPath("pro/NativeCandidate.kt")))
        assertEquals(listOf(path), NativeCandidate.rankExistingTargets("calculator math", catalog))
        fun payload(vararg targets: String): String = org.json.JSONObject()
            .put("targets", org.json.JSONArray(targets.toList())).put("blueprint", "Improve calculation formatting").toString()
        val plan = NativeCandidate.parseSourcePlan(payload(path), catalog)
        assertEquals(catalog.base, plan.base)
        assertEquals(listOf(path), plan.targets)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseSourcePlan(payload(path, path), catalog) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseSourcePlan(payload("pro/NativeCandidate.kt"), catalog) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseSourcePlan(payload("util/MathHistory.kt"), catalog) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseSourcePlan(payload("../outside.kt"), catalog) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseSourcePlan(payload(), catalog) }.isFailure)
    }

    @Test fun catalogRejectsNonSourceAndSymlinks() {
        fun entry(path: String, mode: String = "100644", type: String = "blob") =
            org.json.JSONObject().put("path", path).put("mode", mode).put("type", type)
        val rows = org.json.JSONArray().put(entry("Part 17/app/build.gradle.kts"))
            .put(entry(".github/workflows/build-apk.yml")).put(entry("local.properties"))
            .put(entry("signing.jks")).put(entry("link.kt", "120000"))
            .put(entry("../bad.kt")).put(entry("folder.kt", "040000", "tree"))
        assertEquals(listOf(".github/workflows/build-apk.yml", "Part 17/app/build.gradle.kts"), NativeCandidate.catalogPaths(rows))
    }

    @Test fun featureDiscoveryAndSelectionAreStableAndReadOnly() {
        val paths = listOf("util/MathHistory.kt", "ui/math/MathActivity.kt", "util/MathSolver.kt",
            "ui/chat/ChatAdapter.kt", "ui/chat/ChatHistoryBottomSheet.kt", "ui/chat/MarkdownRenderer.kt")
        val catalog = NativeCandidate.SourceCatalog("a".repeat(40), paths.map(NativeCandidate::repoPath))
        val ideas = NativeCandidate.availableFeatureIdeas(catalog)
        assertEquals(listOf(2, 4), ideas.map { it.id })
        assertEquals(listOf(2, 4), NativeCandidate.parseFeatureIds("2, 4,2"))
        assertEquals(paths, NativeCandidate.planBatches(ideas.flatMap { it.files }).flatten())
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseFeatureIds("99") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.parseFeatureIds("2;4") }.isFailure)
        org.junit.Assert.assertFalse("discover_features" in NativeCandidate.voiceOperations)
        org.junit.Assert.assertFalse("plan_features" in NativeCandidate.voiceOperations)
    }

    @Test fun spokenFeatureAddRequiresMatchingExplicitIds() {
        val selected = NativeCandidate.explicitFeatureSelection("రెండోది నాలుగోది యాడ్ చెయ్ జార్విస్", "2,4")
        assertEquals(listOf(2,4), selected.ids)
        assertEquals(6, selected.targets.size)
        org.junit.Assert.assertTrue(selected.request.contains("Calculator history improvements"))
        org.junit.Assert.assertTrue(selected.request.contains("Chat readability"))
        assertEquals(selected, NativeCandidate.explicitFeatureSelection("Add second and fourth", "2,4"))
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.explicitFeatureSelection("Add second", "2,4") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.explicitFeatureSelection("Second and fourth", "2,4") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.explicitFeatureSelection("Do not add second", "2") }.isFailure)
        org.junit.Assert.assertFalse("prepare_features" in NativeCandidate.voiceOperations)
    }

    @Test fun automaticPaletteScopeIsLiteralAndDecorativeOnly() {
        val source = "<resources>\n<color name=\"primary_cyan\">#2563EB</color>\n<color name=\"status_red\">#EF4444</color>\n</resources>"
        org.junit.Assert.assertTrue(NativeCandidate.isDecorativePaletteOnly(source, source.replace("#2563EB", "#123ABC")))
        org.junit.Assert.assertFalse(NativeCandidate.isDecorativePaletteOnly(source, source))
        org.junit.Assert.assertFalse(NativeCandidate.isDecorativePaletteOnly(source, source.replace("#EF4444", "#123ABC")))
        org.junit.Assert.assertFalse(NativeCandidate.isDecorativePaletteOnly(source, source.replace("#2563EB", "@color/status_red")))
        org.junit.Assert.assertFalse(NativeCandidate.isDecorativePaletteOnly(source, source.replace("primary_cyan", "neon_blue")))
        org.junit.Assert.assertFalse(NativeCandidate.isDecorativePaletteOnly(source, source + "<!-- extra -->"))
    }

    @Test fun releaseMonitoringRequiresExactCommitAndAssets() {
        val commit = "a".repeat(40)
        val promotion = NativeCandidate.Promotion(commit, "v8.0.17", true)
        val run = org.json.JSONObject().put("head_sha", commit).put("head_branch", "main")
            .put("event", "push").put("path", ".github/workflows/build-apk.yml")
        org.junit.Assert.assertTrue(NativeCandidate.matchesMainBuild(run, commit))
        org.junit.Assert.assertFalse(NativeCandidate.matchesMainBuild(run.put("event", "workflow_dispatch"), commit))
        val release = org.json.JSONObject().put("draft", false).put("prerelease", false)
            .put("tag_name", promotion.tag).put("target_commitish", commit)
            .put("assets", org.json.JSONArray()
                .put(org.json.JSONObject().put("name", "update-manifest.json"))
                .put(org.json.JSONObject().put("name", "JARVIS-UNIFIED-v8.0.17-signed.apk")))
        org.junit.Assert.assertTrue(NativeCandidate.matchesPublishedRelease(release, promotion))
        org.junit.Assert.assertFalse(NativeCandidate.matchesPublishedRelease(release, promotion.copy(confirmed = false)))
        org.junit.Assert.assertFalse(NativeCandidate.matchesPublishedRelease(release.put("target_commitish", "main"), promotion))
        org.junit.Assert.assertFalse(NativeCandidate.matchesPublishedRelease(release.put("target_commitish", commit)
            .put("assets", org.json.JSONArray()), promotion))
    }

    @Test fun exactReviewVerdictAndRedaction() {
        val id = "0123456789abcdef"
        val verdict = org.json.JSONObject().put("candidate_id", id).put("verdict", "PASS").put("reason", "")
        org.junit.Assert.assertTrue(NativeCandidate.reviewPassed(verdict.toString(), id))
        org.junit.Assert.assertFalse(NativeCandidate.reviewPassed(verdict.toString(), "different"))
        org.junit.Assert.assertFalse(NativeCandidate.reviewPassed(verdict.put("verdict", "FAIL").toString(), id))
        org.junit.Assert.assertFalse(NativeCandidate.reviewPassed("PASS", id))
        org.junit.Assert.assertFalse(NativeCandidate.reviewPassed(verdict.put("verdict", "PASS").put("extra", true).toString(), id))
        assertEquals("error [REDACTED]", NativeCandidate.safeRepairDiagnostics("error github_pat_example123"))
        val rejected = org.json.JSONObject().put("candidate_id", id).put("verdict", "FAIL")
            .put("reason", "Missing import")
        assertEquals(NativeCandidate.ReviewVerdict(false, "Missing import"), NativeCandidate.parseReview(rejected.toString(), id))
        assertNull(NativeCandidate.parseReview(rejected.put("reason", "").toString(), id))
        assertNull(NativeCandidate.parseReview(rejected.put("verdict", "PASS").put("reason", "not empty").toString(), id))
        assertNull(NativeCandidate.parseReview(rejected.put("reason", "").toString() + " trailing", id))
        org.junit.Assert.assertTrue(NativeCandidate.reviewPassed(rejected.toString(), id))
    }

    @Test fun scopedTokenFormatAndActualTestJobVerification() {
        org.junit.Assert.assertTrue(NativeCandidate.validAutomationToken("github_pat_1234567890abcdefghij"))
        org.junit.Assert.assertFalse(NativeCandidate.validAutomationToken("ghp_1234567890abcdefghij"))
        org.junit.Assert.assertFalse(NativeCandidate.validAutomationToken("github_pat_abc defghijklmnop"))
        fun jobs(job: String, step: String) = org.json.JSONArray().put(org.json.JSONObject()
            .put("conclusion", job).put("steps", org.json.JSONArray().put(org.json.JSONObject()
                .put("name", "Test and compile candidate without signing credentials").put("conclusion", step))))
        org.junit.Assert.assertTrue(NativeCandidate.successfulTestJob(jobs("success", "success")))
        org.junit.Assert.assertFalse(NativeCandidate.successfulTestJob(jobs("success", "skipped")))
        org.junit.Assert.assertFalse(NativeCandidate.successfulTestJob(jobs("failure", "success")))
        org.junit.Assert.assertFalse(NativeCandidate.successfulTestJob(org.json.JSONArray()))
    }

    @Test fun uniqueExactReplacement() {
        assertEquals("val n = 2\n", NativeCandidate.replaceUnique("val n = 1\n", "n = 1", "n = 2"))
    }

    @Test fun ambiguousMissingAndNoOpRejected() {
        assertNull(NativeCandidate.replaceUnique("aaa", "aa", "b"))
        assertNull(NativeCandidate.replaceUnique("abc", "x", "y"))
        assertNull(NativeCandidate.replaceUnique("abc", "a", "a"))
        assertNull(NativeCandidate.replaceUnique("abc", "", "x"))
    }

    @Test fun versionIncrementPreservesOtherText() {
        val source = "android {\n    versionCode = 161\n    versionName = \"8.0.8\"\n}\n"
        assertEquals("android {\n    versionCode = 162\n    versionName = \"8.0.9\"\n}\n", NativeCandidate.nextVersion(source))
    }

    @Test fun voiceOperationsUseExistingAllowlist() {
        assertEquals(setOf("read_source", "self_upgrade", "self_repair", "add_feature"), NativeCandidate.voiceOperations)
        assertEquals("util/MathSolver.kt", NativeCandidate.voicePath("MathSolver.kt"))
        assertEquals("pro/Planner.kt", NativeCandidate.voicePath("PRO/PLANNER.KT"))
        assertNull(NativeCandidate.voicePath("../MathSolver.kt"))
        assertNull(NativeCandidate.voicePath("network/GeminiLiveWebSocket.kt"))
        assertNull(NativeCandidate.voicePath(""))
    }

    @Test fun expandedPathsAndProtectedCore() {
        assertEquals("util/WebSearchEngine.kt", NativeCandidate.voicePath("WebSearchEngine.kt"))
        assertEquals("network/GeminiLiveWebSocket.kt", NativeCandidate.voicePath("GeminiLiveWebSocket.kt", true))
        assertNull(NativeCandidate.voicePath("GeminiLiveWebSocket.kt"))
        org.junit.Assert.assertTrue(NativeCandidate.suggestPaths("improve personality").contains("data/CustomPersonas.kt"))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("pro/FeatureDemo.kt"))
        org.junit.Assert.assertTrue(NativeCandidate.isEditable("test/pro/FeatureDemoTest.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("pro/NativeCandidate.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("../FeatureDemo.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("ai/SecureStore.kt"))
    }
    @Test fun exactEditAndNewFileRules() {
        val original = "val n = 1"
        val e = NativeCandidate.Edit("util/MathSolver.kt", NativeCandidate.sha(original), "n = 1", "n = 2")
        assertEquals("val n = 2", NativeCandidate.applyEdit(e, original))
        val fresh = "package com.jarvis.assistant.pro\nclass FeatureDemo"
        assertEquals(fresh, NativeCandidate.applyEdit(NativeCandidate.Edit("pro/FeatureDemo.kt", "", "", fresh), null))
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.applyEdit(e.copy(path = "pro/NativeCandidate.kt"), original) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.applyEdit(e.copy(sha256 = "bad"), original) }.isFailure)
    }

    @Test fun generatedFeatureFilesCanBePlannedCreatedAndExplicitlyRemoved() {
        val path = "util/FeatureDemo.kt"
        val source = "package com.jarvis.assistant.util\nclass FeatureDemo"
        val catalog = NativeCandidate.SourceCatalog("a".repeat(40), listOf(NativeCandidate.repoPath("util/MathSolver.kt")))
        val plan = org.json.JSONObject().put("targets", org.json.JSONArray(listOf(path, "test/util/FeatureDemoTest.kt")))
            .put("blueprint", "Add a modular feature and test").toString()
        assertEquals(listOf(path, "test/util/FeatureDemoTest.kt"), NativeCandidate.parseSourcePlan(plan, catalog).targets)
        assertEquals(path, NativeCandidate.voicePath(NativeCandidate.repoPath(path)))
        assertEquals(source, NativeCandidate.applyEdit(NativeCandidate.Edit(path, "", "", source), null))
        org.junit.Assert.assertTrue(NativeCandidate.canCreateFeatureFile("data/model/FeatureDemo.kt"))
        org.junit.Assert.assertTrue(NativeCandidate.canCreateFeatureFile("ui/widget/FeatureDemo.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.canCreateFeatureFile("security/FeatureDemo.kt"))
        org.junit.Assert.assertFalse(NativeCandidate.canCreateFeatureFile("util/../pro/FeatureDemo.kt"))
        org.junit.Assert.assertTrue(runCatching {
            NativeCandidate.applyEdit(NativeCandidate.Edit(path, "", "", source.replace(".util", ".pro")), null)
        }.isFailure)
        val deletion = NativeCandidate.Edit(path, NativeCandidate.sha(source), source, "")
        org.junit.Assert.assertTrue(NativeCandidate.isFeatureFileDeletion(deletion))
        org.junit.Assert.assertTrue(NativeCandidate.deletionRequested("delete FeatureDemo.kt", path))
        org.junit.Assert.assertFalse(NativeCandidate.deletionRequested("do not delete FeatureDemo.kt", path))
        org.junit.Assert.assertFalse(NativeCandidate.deletionRequested("improve FeatureDemo.kt", path))
        assertEquals("", NativeCandidate.applyEdit(deletion, source))
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.applyEdit(deletion, source + " ") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { NativeCandidate.applyEdit(deletion.copy(path = "util/MathSolver.kt"), source) }.isFailure)
        org.junit.Assert.assertFalse(NativeCandidate.isFeatureFileDeletion(deletion.copy(path = "test/util/FeatureDemoTest.kt")))
        val indexed = catalog.copy(paths = catalog.paths + NativeCandidate.repoPath(path))
        org.junit.Assert.assertTrue(NativeCandidate.rankExistingTargets("FeatureDemo", indexed).contains(path))
    }

    @Test fun reviewedVisualAssetsCanBeSelectedFromRepositoryPaths() {
        val glow = "res/drawable/bg_liquid_glow_dark_1.xml"
        val bubble = "res/drawable/bg_jarvis_chat_assistant.xml"
        assertEquals(glow, NativeCandidate.voicePath("repo/" + NativeCandidate.repoPath(glow)))
        assertEquals(bubble, NativeCandidate.voicePath(NativeCandidate.repoPath(bubble)))
        assertEquals(12, NativeCandidate.paths.count { it.startsWith("res/drawable/bg_liquid_glow_") })
        org.junit.Assert.assertTrue(NativeCandidate.suggestAllPaths("change liquid glow").contains(glow))
        org.junit.Assert.assertTrue(NativeCandidate.suggestAllPaths("change chat bubble").contains(bubble))
        org.junit.Assert.assertFalse(NativeCandidate.isEditable("res/xml/network_security_config.xml"))
        assertNull(NativeCandidate.voicePath("repo/.github/workflows/build-apk.yml"))
        val catalog = NativeCandidate.SourceCatalog("a".repeat(40), listOf(NativeCandidate.repoPath(glow), NativeCandidate.repoPath(bubble)))
        assertEquals(glow, NativeCandidate.rankExistingTargets("liquid glow", catalog).first())
    }

    @Test fun generatedToolDraftValidationDoesNotChangeLocalRevisionPolicy() {
        val tool = org.json.JSONObject().put("name", "public_lookup").put("description", "Public lookup")
            .put("method", "GET").put("url", "https://example.com/api?q={{query}}")
            .put("params", org.json.JSONObject().put("query", org.json.JSONObject().put("type", "string")))
            .put("required", org.json.JSONArray(listOf("query"))).put("confirm", true)
        val draft = org.json.JSONObject().put("jva", 1).put("id", "public_lookup").put("name", "Public lookup")
            .put("category", "tools").put("description", "Lookup").put("version", "1")
            .put("instructions", "Use public documentation.").put("tools", org.json.JSONArray().put(tool))
        assertNull(JvaPlugins.validateGeneratedToolDraft(draft.toString()))
        org.junit.Assert.assertNotNull(JvaPlugins.validateLocalRevision(draft.toString()))
        tool.put("confirm", false)
        org.junit.Assert.assertNotNull(JvaPlugins.validateGeneratedToolDraft(draft.toString()))
        tool.put("confirm", true).put("url", "https://127.0.0.1/api")
        org.junit.Assert.assertNotNull(JvaPlugins.validateGeneratedToolDraft(draft.toString()))
        tool.put("url", "https://example.com/api?q={{missing}}")
        org.junit.Assert.assertNotNull(JvaPlugins.validateGeneratedToolDraft(draft.toString()))
        tool.put("url", "https://example.com/api?q={{query}}")
        draft.put("python", "print('not allowed')")
        org.junit.Assert.assertNotNull(JvaPlugins.validateGeneratedToolDraft(draft.toString()))
    }

    @Test fun generatedToolInstallationRejectsExistingIdentity() {
        JvaPlugins.requireNewToolIdentity("new_plugin", listOf("new_tool"), setOf("old_plugin"), setOf("old_tool"))
        org.junit.Assert.assertTrue(runCatching {
            JvaPlugins.requireNewToolIdentity("old_plugin", listOf("new_tool"), setOf("old_plugin"), emptySet())
        }.isFailure)
        org.junit.Assert.assertTrue(runCatching {
            JvaPlugins.requireNewToolIdentity("new_plugin", listOf("old_tool"), emptySet(), setOf("old_tool"))
        }.isFailure)
    }

    @Test fun pluginStoreUsesMainAndIndependentFeaturedDownload() {
        val store = com.jarvis.assistant.ui.part12.PluginStoreActivity.Companion
        val source = store.DEFAULT_SOURCE
        assertEquals("https://api.github.com/repos/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/contents/plugin-store?ref=main",
            store.listingUrl(source))
        assertEquals("https://raw.githubusercontent.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/main/plugin-store/universal_tool_studio_rw.jva?refresh=42",
            store.featuredUrl(source, 42L))
        assertNull(store.featuredUrl("other/repo/plugins", 42L))
        assertEquals("https://api.github.com/repos/other/repo/contents/my%20plugins", store.listingUrl("other/repo/my plugins"))
        org.junit.Assert.assertTrue(runCatching { store.listingUrl("owner/repo/../plugins") }.isFailure)
    }

    @Test fun generatedToolRevisionPreservesIdentityAndExecutionReview() {
        val old = org.json.JSONObject().put("jva", 1).put("id", "public_lookup").put("name", "Public lookup")
            .put("category", "tools").put("description", "Lookup").put("version", "1")
            .put("instructions", "Public lookup.").put("tools", org.json.JSONArray().put(
                org.json.JSONObject().put("name", "public_lookup").put("description", "Lookup")
                    .put("url", "https://example.com/api").put("method", "GET").put("confirm", true)))
        val revised = org.json.JSONObject(old.toString()).put("version", "2")
        assertNull(JvaPlugins.validateToolRevision(old.toString(), revised.toString()))
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(old.toString(), old.toString()))
        revised.put("id", "different_plugin")
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(old.toString(), revised.toString()))
        revised.put("id", "public_lookup")
        revised.getJSONArray("tools").getJSONObject(0).put("name", "different_tool")
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(old.toString(), revised.toString()))
        revised.getJSONArray("tools").getJSONObject(0).put("name", "public_lookup").put("confirm", false)
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(old.toString(), revised.toString()))
    }

    @Test fun toolDiscoveryEncodesQueriesAndParsesPublicMetadata() {
        val engine = com.jarvis.assistant.util.WebSearchEngine
        assertEquals("https://api.github.com/search/repositories?q=android+voice%26tools&per_page=5&page=2",
            engine.registryUrl("GitHub", "android voice&tools", 2))
        assertEquals("https://registry.npmjs.org/-/v1/search?text=voice&size=5&from=5",
            engine.registryUrl("npm", "voice", 2))
        assertEquals("https://search.maven.org/solrsearch/select?q=voice&rows=5&wt=json&start=5",
            engine.registryUrl("Maven", "voice", 2))
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("full_name", "sample/voice").put("private", false)
                .put("stargazers_count", 12).put("license", org.json.JSONObject().put("spdx_id", "MIT")))
            .put(org.json.JSONObject().put("full_name", "sample/private").put("private", true))
        val hits = engine.registryHits("GitHub", org.json.JSONObject().put("items", rows))
        assertEquals(1, hits.size)
        assertEquals("https://github.com/sample/voice", hits.first().url)
        org.junit.Assert.assertTrue(hits.first().detail.contains("MIT"))
        org.junit.Assert.assertTrue(runCatching { engine.registryUrl("GitHub", "voice", 0) }.isFailure)
        org.junit.Assert.assertTrue(runCatching { engine.registryUrl("unknown", "voice", 1) }.isFailure)
    }

    @Test fun hybridToolRevisionPreservesOfflineHtmlAndUnchangedReadOnlyTools() {
        val tool = org.json.JSONObject().put("name", "public_lookup").put("description", "Lookup")
            .put("url", "https://example.com/api").put("method", "GET").put("confirm", false)
        val original = org.json.JSONObject().put("jva", 1).put("id", "hybrid_lookup").put("name", "Hybrid lookup")
            .put("category", "tools").put("description", "Lookup").put("version", "1")
            .put("instructions", "Public lookup.").put("tools", org.json.JSONArray().put(tool))
            .put("html", "<html>Offline editor</html>")
        assertNull(JvaPlugins.validateExistingToolPackage(original.toString()))
        org.junit.Assert.assertNotNull(JvaPlugins.validateGeneratedToolDraft(original.toString()))
        val generated = org.json.JSONObject(JvaPlugins.toolRevisionSource(original.toString())).put("version", "2")
        generated.getJSONArray("tools").getJSONObject(0).put("confirm", true)
        val merged = org.json.JSONObject(JvaPlugins.mergeToolRevision(original.toString(), generated.toString()))
        assertEquals(original.getString("html"), merged.getString("html"))
        org.junit.Assert.assertFalse(merged.getJSONArray("tools").getJSONObject(0).getBoolean("confirm"))
        assertNull(JvaPlugins.validateToolRevision(original.toString(), merged.toString()))
        merged.getJSONArray("tools").getJSONObject(0).put("url", "https://example.com/changed")
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(original.toString(), merged.toString()))
        merged.getJSONArray("tools").getJSONObject(0).put("confirm", true)
        assertNull(JvaPlugins.validateToolRevision(original.toString(), merged.toString()))
        merged.put("html", "<html>Changed</html>")
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(original.toString(), merged.toString()))
        original.put("python", "print('unsupported')")
        org.junit.Assert.assertNotNull(JvaPlugins.validateExistingToolPackage(original.toString()))
    }

    @Test fun hybridHtmlOnlyRevisionKeepsToolPolicyAndSupportsPreviousVersion() {
        val original = org.json.JSONObject().put("jva", 1).put("id", "hybrid_lookup").put("name", "Hybrid lookup")
            .put("category", "tools").put("description", "Lookup").put("version", "1")
            .put("instructions", "Public lookup.").put("tools", org.json.JSONArray().put(
                org.json.JSONObject().put("name", "public_lookup").put("description", "Lookup")
                    .put("url", "https://example.com/api").put("method", "GET").put("confirm", false)))
            .put("html", "<html>Before</html>")
        val before = original.toString()
        val output = org.json.JSONObject().put("html", "<html>After</html>").toString()
        val merged = JvaPlugins.mergeHybridHtmlRevision(before, output)
        val next = org.json.JSONObject(merged)
        assertEquals("<html>After</html>", next.getString("html"))
        assertEquals(original.getJSONArray("tools").toString(), next.getJSONArray("tools").toString())
        assertNull(JvaPlugins.validateReviewedToolRevision(before, merged))
        assertNull(JvaPlugins.validateReviewedToolRevision(merged, before))
        org.junit.Assert.assertNotNull(JvaPlugins.validateReviewedToolRevision(before, before))
        org.junit.Assert.assertNotNull(JvaPlugins.validateToolRevision(before, merged))
        next.getJSONArray("tools").getJSONObject(0).put("confirm", true)
        org.junit.Assert.assertNotNull(JvaPlugins.validateReviewedToolRevision(before, next.toString()))
        org.junit.Assert.assertTrue(runCatching {
            JvaPlugins.mergeHybridHtmlRevision(before, org.json.JSONObject(output).put("tools", org.json.JSONArray()).toString())
        }.isFailure)
        org.junit.Assert.assertTrue(runCatching {
            JvaPlugins.mergeHybridHtmlRevision(before, output + " extra")
        }.isFailure)
        org.junit.Assert.assertTrue(runCatching {
            JvaPlugins.mergeHybridHtmlRevision(before, org.json.JSONObject().put("html", "").toString())
        }.isFailure)
    }

    @Test fun utf8Hash() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", NativeCandidate.sha("abc"))
    }
}
