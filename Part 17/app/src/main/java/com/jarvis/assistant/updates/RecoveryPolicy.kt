package com.jarvis.assistant.updates

import org.json.JSONObject

internal object RecoveryPolicy {
    fun triggered(code: Long, saved: Long, count: Int, last: Long, now: Long) =
        code == saved && count >= 3 && now - last in 0L..600_000L

    fun validate(data: JSONObject, current: UpdateManifest.ApkIdentity) {
        val version = current.versionName
        require(data.getString("versionName") == version && data.getString("purpose") == "recovery")
        require(data.getLong("fromCode") == current.versionCode &&
            data.getLong("versionCode") == current.versionCode + 1)
        require(data.getString("signerSha256") in current.signers)
        require(Regex("v[0-9]+\\.[0-9]+\\.[0-9]+").matches(data.getString("restoreTag")))
        require(UpdateManifest.newer(version,data.getString("restoreTag")))
        val assets = data.getJSONArray("assets")
        require(assets.length() == 1 && assets.getJSONObject(0).getString("url") ==
            UpdateManifest.REPO + "/releases/download/v$version/JARVIS-Recovery-v$version.apk")
    }
}
