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

    private fun json(url: String): JSONObject? {
        client.newCall(request(url)).execute().use { response ->
            if (response.code == 404) return null
            require(response.isSuccessful) { "Release check failed: HTTP ${response.code}" }
            val body = requireNotNull(response.body) { "Empty release response" }
            val input = body.source()
            require(!input.request(2_000_001L)) { "Release metadata is too large" }
            return JSONObject(input.readUtf8())
        }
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
    suspend fun downloadLatest(context: Context, expectedTag: String? = null, expectedCommit: String? = null): File? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val pm = context.packageManager
            val current = identity(pm.getPackageInfo(context.packageName, flags()))
            val release = json(API) ?: return@withLock null
            require(!release.optBoolean("draft") && !release.optBoolean("prerelease")) { "Release is not stable" }
            val tag = release.getString("tag_name")
            require(expectedTag == null || tag == expectedTag) { "Latest release changed; check Updates again." }
            require(expectedCommit == null || release.optString("target_commitish") == expectedCommit) { "Release commit changed; check Updates again." }
            if (!UpdateManifest.newer(tag, current.versionName)) return@withLock null
            val entries = release.getJSONArray("assets")
            val manifestUrl = (0 until entries.length()).map { entries.getJSONObject(it) }
                .firstOrNull { it.optString("name") == "update-manifest.json" }
                ?.getString("browser_download_url") ?: error("Signed update metadata is missing")
            require(UpdateManifest.assetUrl(manifestUrl, tag)) { "Untrusted metadata URL" }
            val manifest = UpdateManifest.validate(json(manifestUrl) ?: error("Update metadata unavailable"), tag, false)
            require(manifest.getLong("versionCode") > current.versionCode) { "Update must be newer than installed build" }
            require(manifest.getInt("minSdk") <= Build.VERSION.SDK_INT) { "Android version not supported" }
            val assets = manifest.getJSONArray("assets")
            val candidates = (0 until assets.length()).map { assets.getJSONObject(it) }
            val asset = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> candidates.firstOrNull { it.getString("abi") == abi } }
                ?: candidates.firstOrNull { it.getString("abi") == "universal" }
                ?: error("No compatible APK")
            val directory = File(context.cacheDir, "signed_updates").apply { mkdirs() }
            val apk = File.createTempFile("jarvis-", ".apk", directory)
            try {
                val expectedSize = asset.getLong("size")
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                val download = Request.Builder().url(asset.getString("url"))
                    .header("User-Agent", "JARVIS-UNIFIED-AI").build()
                client.newCall(download).execute().use { response ->
                    require(response.isSuccessful) { "APK download failed: HTTP ${response.code}" }
                    val body = requireNotNull(response.body) { "Empty APK download" }
                    body.byteStream().use { input ->
                        apk.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                size += count
                                require(size <= expectedSize) { "APK is larger than expected" }
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
                UpdateManifest.verifyPayload(asset, size, hex(digest.digest()))
                val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags())
                    ?: error("Downloaded file is not a valid APK")
                UpdateManifest.verifyIdentity(manifest, current, identity(archive), Build.VERSION.SDK_INT)
                apk
            } catch (e: Exception) {
                apk.delete()
                throw e
            }
        }
    }

    fun openInstaller(context: Context, apk: File) {
        require(context.packageManager.canRequestPackageInstalls()) { "Allow app installation in Android settings first" }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    }
}
