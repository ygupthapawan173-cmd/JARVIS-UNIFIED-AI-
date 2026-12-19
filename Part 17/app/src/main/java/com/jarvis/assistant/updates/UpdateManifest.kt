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

import java.net.URI
import org.json.JSONObject

/** Shared, deliberately strict boundary for data supplied by GitHub releases. */
internal object UpdateManifest {
    const val REPO = "https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-"
    private val versionPattern = Regex("^\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.-]+)?$")

    data class ApkIdentity(val packageId: String, val versionName: String, val versionCode: Long, val minSdk: Int, val signers: Set<String>)

    fun verifyPayload(asset: JSONObject, size: Long, sha256: String) {
        require(size == asset.getLong("size")) { "The APK download is incomplete. Download it again." }
        require(sha256 == asset.getString("sha256")) { "The APK checksum does not match. Download it again." }
    }

    fun verifyIdentity(release: JSONObject, installed: ApkIdentity, downloaded: ApkIdentity, sdk: Int) {
        require(downloaded.packageId == installed.packageId && downloaded.packageId == "com.jarvis.assistant" &&
            downloaded.versionCode == release.getLong("versionCode") && downloaded.versionName == release.getString("versionName") &&
            downloaded.versionCode > installed.versionCode) { "The APK identity or version is incorrect." }
        require(downloaded.signers.isNotEmpty() && downloaded.signers == installed.signers) { "This APK uses a different signing key. Keep the installed app and contact the developer." }
        if (release.has("signerSha256")) {
            require(release.getString("signerSha256") in downloaded.signers) { "Release signing certificate mismatch." }
        }
        require(downloaded.minSdk <= sdk) { "This update requires a newer Android version." }
    }

    fun newer(left: String, right: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").split('-', limit = 2)
        val a = parts(left); val b = parts(right)
        if (!versionPattern.matches(left.removePrefix("v")) || !versionPattern.matches(right.removePrefix("v"))) return false
        val an = a[0].split('.').map { it.toLongOrNull() ?: return false }
        val bn = b[0].split('.').map { it.toLongOrNull() ?: return false }
        for (i in 0..2) if (an[i] != bn[i]) return an[i] > bn[i]
        if (a.size == 1 || b.size == 1) return a.size == 1 && b.size > 1
        // A hand-typed "RC3" means "rc.3"; compared as-is it sorts below "rc.2" and isn't offered.
        fun pre(s: String) = s.lowercase().replace(Regex("(?<=[a-z])(?=[0-9])"), ".").split('.')
        val ap = pre(a[1]); val bp = pre(b[1])
        for (i in 0 until maxOf(ap.size, bp.size)) {
            if (i >= ap.size || i >= bp.size) return ap.size > bp.size
            if (ap[i] == bp[i]) continue
            val x = ap[i].toLongOrNull(); val y = bp[i].toLongOrNull()
            return if (x != null && y != null) x > y else if ((x == null) != (y == null)) x == null else ap[i] > bp[i]
        }
        return false
    }

    fun releaseUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null &&
            uri.path.startsWith("/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases/tag/") && !uri.path.contains("..")
    }.getOrDefault(false)

    fun assetUrl(url: String, tag: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null &&
            uri.path.startsWith("/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases/download/$tag/") &&
            uri.path.substringAfterLast('/').isNotBlank() && !uri.path.contains("..")
    }.getOrDefault(false)

    fun validate(json: JSONObject, tag: String, prerelease: Boolean): JSONObject {
        require(json.getInt("schemaVersion") == 1) { "Unsupported update metadata." }
        val version = json.getString("versionName")
        require(versionPattern.matches(version) && tag == "v$version") { "Release version mismatch." }
        require(json.getString("packageId") == "com.jarvis.assistant") { "Incorrect update package." }
        require(json.getLong("versionCode") in 1..2100000000L) { "Invalid Android build number." }
        require(json.getInt("minSdk") in 24..100) { "Invalid minimum Android version." }
        require(json.getString("channel") == if (prerelease) "beta" else "stable") { "Release channel mismatch." }
        require(prerelease == version.contains('-')) { "Prerelease flag mismatch." }
        require(json.getString("title").length in 1..180) { "Missing release title." }
        for (key in listOf("features", "fixes")) {
            val rows = json.getJSONArray(key)
            require(rows.length() <= 100) { "Too many release highlights." }
            val ids = mutableSetOf<String>()
            for (i in 0 until rows.length()) {
                val item = rows.getJSONObject(i)
                require(item.getString("id").length in 1..100 && ids.add(item.getString("id"))) { "Invalid highlight ID." }
                require(item.getString("title").length in 1..180 && item.optString("description").length <= 1000) { "Invalid release highlight." }
            }
        }
        val assets = json.getJSONArray("assets")
        require(assets.length() in 1..4) { "No compatible APK assets." }
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            require(asset.getString("abi") in listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal"))
            require(assetUrl(asset.getString("url"), tag) && asset.getString("url").endsWith(".apk")) { "Untrusted APK URL." }
            require(asset.getLong("size") in 1..2000000000L) { "Invalid APK size." }
            require(Regex("^[a-f0-9]{64}$").matches(asset.getString("sha256"))) { "Invalid APK checksum." }
        }
        return json
    }
}
