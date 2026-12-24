package com.jarvis.assistant.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Explicit, user-initiated update. Never installs an unverified or downgraded APK. */
internal object SecureApkUpdater {
    private const val API = "https://api.github.com/repos/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases/latest"
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()
    private val mutex = Mutex()

    private fun request(url: String) = Request.Builder().url(url)
        .header("Accept", "application/json").header("User-Agent", "JARVIS-UNIFIED-AI").build()

    private suspend fun json(url: String): JSONObject? =
        client.newCall(request(url)).readUpdate { response ->
            if (response.code == 404) return@readUpdate null
            require(response.isSuccessful) { "Release check failed: HTTP ${response.code}" }
            val body = requireNotNull(response.body) { "Empty release response" }
            val input = body.source()
            require(!input.request(2_000_001L)) { "Release metadata is too large" }
            JSONObject(input.readUtf8())
        }

    @Suppress("DEPRECATION")
    private fun flags() = if (Build.VERSION.SDK_INT >= 28)
        PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun identity(info: PackageInfo): UpdateManifest.ApkIdentity {
        val signatures = if (Build.VERSION.SDK_INT >= 28)
            info.signingInfo?.apkContentsSigners else info.signatures
        val signers = signatures.orEmpty().map {
            hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
        }.toSet()
        return UpdateManifest.ApkIdentity(
            info.packageName, info.versionName.orEmpty(),
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong(),
            requireNotNull(info.applicationInfo).minSdkVersion, signers
        )
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Suppress("DEPRECATION")
    suspend fun downloadLatest(context: Context, expectedTag: String? = null, expectedCommit: String? = null, progress: (Int) -> Unit = {}): File? =
        download(context, expectedTag, expectedCommit, false, progress)

    suspend fun recovery(context: Context, progress: (Int) -> Unit): File =
        requireNotNull(download(context, null, null, true, progress)) { "Recovery release not available" }

    private suspend fun download(context: Context, expectedTag: String?, expectedCommit: String?,
        recovery: Boolean, progress: (Int) -> Unit): File? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val pm = context.packageManager
            val current = identity(pm.getPackageInfo(context.packageName, flags()))
            val endpoint = if (recovery) API.substringBeforeLast("/") + "/tags/v" + current.versionName else API
            val release = json(endpoint) ?: return@withLock null
            require(!release.optBoolean("draft") && !release.optBoolean("prerelease")) { "Release is not stable" }
            val tag = release.getString("tag_name")
            require(expectedTag == null || tag == expectedTag) { "Latest release changed; check Updates again." }
            require(expectedCommit == null || release.optString("target_commitish") == expectedCommit) { "Release commit changed; check Updates again." }
            if (!recovery && !UpdateManifest.newer(tag, current.versionName)) return@withLock null
            val entries = release.getJSONArray("assets")
            val manifestUrl = (0 until entries.length()).map { entries.getJSONObject(it) }
                .firstOrNull { it.optString("name") == (if (recovery) "recovery-manifest.json" else "update-manifest.json") }
                ?.getString("browser_download_url") ?: error("Signed update metadata is missing")
            require(UpdateManifest.assetUrl(manifestUrl, tag)) { "Untrusted metadata URL" }
            val manifest = UpdateManifest.validate(json(manifestUrl) ?: error("Update metadata unavailable"), tag, false)
            if (recovery) RecoveryPolicy.validate(manifest, current)
            require(manifest.getLong("versionCode") > current.versionCode) { "Update must be newer than installed build" }
            require(manifest.getInt("minSdk") <= Build.VERSION.SDK_INT) { "Android version not supported" }
            val assets = manifest.getJSONArray("assets")
            val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }
            val asset = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> candidates.firstOrNull { it.getString("abi") == abi } }
                ?: candidates.firstOrNull { it.getString("abi") == "universal" }
                ?: error("No compatible APK")
            val directory = File(context.cacheDir, "signed_updates").apply { mkdirs() }
            UpdateTransfer.obtain(directory, asset, fetch = { partial ->
                val expected = asset.getLong("size")
                val download = Request.Builder().url(asset.getString("url"))
                    .header("User-Agent", "JARVIS-UNIFIED-AI").build()
                client.newCall(download).readUpdate { response ->
                    require(response.isSuccessful) { "APK download failed: HTTP ${response.code}" }
                    val body = requireNotNull(response.body) { "Empty APK download" }
                    require(body.contentLength() == -1L || body.contentLength() == expected) {
                        "APK size does not match release metadata."
                    }
                    body.byteStream().use { UpdateTransfer.copy(it, partial, expected, progress) }
                }
            }, verifyIdentity = { apk ->
                val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags())
                    ?: error("Downloaded file is not a valid APK")
                UpdateManifest.verifyIdentity(manifest, current, identity(archive), Build.VERSION.SDK_INT)
            })
        }
    }

    fun openInstaller(context: Context, apk: File) {
        require(!(context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceLocked) {
            "Unlock before installing an update."
        }
        require(context.packageManager.canRequestPackageInstalls()) { "Allow app installation in Android settings first" }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
