/*
MIT License

Copyright (c) 2026 JARVIS contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
*/
package com.jarvis.assistant.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateManifestTest {
    @Test fun corruptedDownloadsWrongPackagesKeysAndDowngradesAreRejected() {
        val release = manifest()
        val installed = UpdateManifest.ApkIdentity("com.jarvis.assistant", "2.5.6-rc.1", 2005006, 24, setOf("original"))
        val downloaded = installed.copy(versionName = "2.5.6-rc.2", versionCode = 2005007)
        UpdateManifest.verifyIdentity(release, installed, downloaded, 36)
        for (invalid in listOf(downloaded.copy(packageId = "com.other.app"), downloaded.copy(signers = setOf("replacement")), downloaded.copy(signers = emptySet()), downloaded.copy(versionCode = 2005005), downloaded.copy(versionName = "2.5.5"), downloaded.copy(minSdk = 37))) {
            assertThrows(IllegalArgumentException::class.java) { UpdateManifest.verifyIdentity(release, installed, invalid, 36) }
        }
        val asset = release.getJSONArray("assets").getJSONObject(0)
        UpdateManifest.verifyPayload(asset, 100, "a".repeat(64))
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.verifyPayload(asset, 99, "a".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.verifyPayload(asset, 100, "b".repeat(64)) }
    }
    @Test fun threeDigitVersionsAndInvalidNumericTags() {
        assertTrue(UpdateManifest.newer("v8.0.101", "8.0.99"))
        assertFalse(UpdateManifest.newer("v8.0.99", "8.0.100"))
        assertFalse(UpdateManifest.newer("v8.0." + "9".repeat(100), "8.0.100"))
    }

    @Test fun manifestSignerMustMatchAndroidIdentityWhenPresent() {
        val installed = UpdateManifest.ApkIdentity("com.jarvis.assistant", "2.5.5", 2005005, 24, setOf("actual"))
        val next = installed.copy(versionName = "2.5.6-rc.2", versionCode = 2005007)
        val release = manifest().put("signerSha256", "actual")
        UpdateManifest.verifyIdentity(release, installed, next, 36)
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifest.verifyIdentity(release.put("signerSha256", "wrong"), installed, next, 36)
        }
    }

    private fun manifest() = JSONObject().put("schemaVersion", 1).put("versionName", "2.5.6-rc.2")
        .put("versionCode", 2005007).put("packageId", "com.jarvis.assistant").put("channel", "beta").put("minSdk", 24)
        .put("title", "Updates").put("features", JSONArray().put(JSONObject().put("id", "popup").put("title", "New popup")))
        .put("fixes", JSONArray()).put("assets", JSONArray().put(JSONObject().put("abi", "arm64-v8a")
            .put("url", "${UpdateManifest.REPO}/releases/download/v2.5.6-rc.2/JARVIS-v2.5.6-rc.2-arm64.apk")
            .put("size", 100).put("sha256", "a".repeat(64))))

    @Test fun releaseCandidatesSortNumericallyAndPromoteToStable() {
        assertTrue(UpdateManifest.newer("2.5.6-rc.10", "2.5.6-rc.2"))
        assertTrue(UpdateManifest.newer("2.5.6", "2.5.6-rc.2"))
        assertFalse(UpdateManifest.newer("2.5.6-rc.2", "2.5.6"))
        assertFalse(UpdateManifest.newer("2.5.6", "2.5.6"))
        assertTrue(UpdateManifest.newer("2.10.0", "2.9.0"))
        assertFalse(UpdateManifest.newer("not-a-version", "2.5.0"))
    }
    @Test fun handTypedCandidateTagsSortLikeTheDottedForm() {
        assertTrue(UpdateManifest.newer("v2.5.6-RC3", "2.5.6-rc.2"))
        assertTrue(UpdateManifest.newer("v2.5.6-rc.4", "v2.5.6-RC3"))
        assertFalse(UpdateManifest.newer("v2.5.6-RC3", "2.5.6-rc.3"))
        assertFalse(UpdateManifest.newer("2.5.6-rc.3", "v2.5.6-RC3"))
    }
    @Test fun metadataMustMatchTheExactReleaseAndPackage() {
        assertEquals(2005007, UpdateManifest.validate(manifest(), "v2.5.6-rc.2", true).getInt("versionCode"))
        for (change in listOf("packageId" to "com.other.app", "versionName" to "2.5.5", "channel" to "stable", "schemaVersion" to 99, "versionCode" to 0)) {
            assertThrows(IllegalArgumentException::class.java) { UpdateManifest.validate(manifest().put(change.first, change.second), "v2.5.6-rc.2", true) }
        }
    }
    @Test fun arbitraryHostsQueriesAndOtherReleasesAreRejected() {
        val path = "${UpdateManifest.REPO}/releases/download/v2.5.6-rc.2/update.apk"
        assertTrue(UpdateManifest.assetUrl(path, "v2.5.6-rc.2"))
        for (url in listOf(path.replace("https:", "http:"), path.replace("github.com", "github.com.evil.test"), "$path?redirect=bad", path.replace("v2.5.6-rc.2", "v2.5.5"), path.replace("github.com", "attacker@github.com"))) {
            assertFalse(UpdateManifest.assetUrl(url, "v2.5.6-rc.2"))
        }
    }
    @Test fun universalApkMetadataIsSupported() {
        val release = manifest()
        release.getJSONArray("assets").getJSONObject(0).put("abi", "universal")
        assertEquals("universal", UpdateManifest.validate(release, "v2.5.6-rc.2", true)
            .getJSONArray("assets").getJSONObject(0).getString("abi"))
    }

    @Test fun invalidChecksumsAndDuplicateHighlightsCannotBeInstalled() {
        val invalid = manifest()
        invalid.getJSONArray("assets").getJSONObject(0).put("sha256", "invalid")
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.validate(invalid, "v2.5.6-rc.2", true) }
        val duplicate = manifest()
        duplicate.getJSONArray("features").put(duplicate.getJSONArray("features").getJSONObject(0))
        assertThrows(IllegalArgumentException::class.java) { UpdateManifest.validate(duplicate, "v2.5.6-rc.2", true) }
    }
}
