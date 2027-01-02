package com.coupleledger.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.coupleledger.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val forceUpdate: Boolean = false,
    val sha256: String = ""
)

object AppUpdater {
    private const val REPO_OWNER = "Tohosky"
    private const val REPO_NAME = "couple-ledger"
    private const val ALLOWED_APK_PREFIX =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/"
    private const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/app-version.json"
    private const val RELEASES_LATEST_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Checks app-version.json on GitHub raw first (fast, no API rate limit),
     * then falls back to GitHub Releases API latest endpoint.
     */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val info = fetchLatestInfo() ?: return@withContext null
        if (isNewer(info)) info else null
    }

    suspend fun fetchLatestInfo(): UpdateInfo? = withContext(Dispatchers.IO) {
        val fromJson = runCatching { fetchFromVersionJson() }.getOrNull()
        fromJson ?: runCatching { fetchFromReleasesApi() }.getOrNull()
    }

    private fun isNewer(remote: UpdateInfo): Boolean {
        if (remote.versionCode > 0) {
            return remote.versionCode > BuildConfig.VERSION_CODE
        }
        return compareSemver(remote.versionName, BuildConfig.VERSION_NAME) > 0
    }

    private fun compareSemver(a: String, b: String): Int {
        fun parse(s: String): Pair<List<Int>, Boolean> {
            val clean = s.trim().removePrefix("v").removePrefix("V").substringBefore("+")
            val isPre = clean.contains("-")
            val core = clean.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
            return core to isPre
        }
        val (pa, preA) = parse(a)
        val (pb, preB) = parse(b)
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return when {
            preA == preB -> 0
            preA -> -1
            else -> 1
        }
    }

    private fun fetchFromVersionJson(): UpdateInfo? {
        val req = Request.Builder()
            .url("$VERSION_JSON_URL?t=${System.currentTimeMillis() / 60_000L}")
            .addHeader("Cache-Control", "no-cache")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val j = JSONObject(body)
            val apkUrl = j.optString("apkUrl", "").trim()
            val verName = j.optString("versionName", "").trim()
            if (apkUrl.isEmpty() || verName.isEmpty()) return null
            return UpdateInfo(
                versionCode = j.optInt("versionCode", 0),
                versionName = verName.removePrefix("v").removePrefix("V"),
                apkUrl = apkUrl,
                releaseNotes = j.optString("notes", ""),
                forceUpdate = j.optBoolean("force", false),
                sha256 = j.optString("sha256", "").trim().lowercase()
            )
        }
    }

    private fun fetchFromReleasesApi(): UpdateInfo? {
        val req = Request.Builder()
            .url(RELEASES_LATEST_URL)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("User-Agent", "CoupleLedger-Android")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val j = JSONObject(resp.body?.string().orEmpty())
            val tag = j.optString("tag_name", "").trim()
            val verName = tag.removePrefix("v").removePrefix("V")
            val notes = j.optString("body", "")
            val assets = j.optJSONArray("assets") ?: return null
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url", "")
                    break
                }
            }
            if (apkUrl.isEmpty() || verName.isEmpty()) return null
            return UpdateInfo(
                versionCode = 0,
                versionName = verName,
                apkUrl = apkUrl,
                releaseNotes = notes,
                forceUpdate = false
            )
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    private val isDownloading = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        expectedSha256: String = "",
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!isDownloading.compareAndSet(false, true)) {
            throw IllegalStateException("이미 업데이트 파일을 다운로드 중입니다.")
        }
        try {
            if (!apkUrl.startsWith(ALLOWED_APK_PREFIX)) {
                throw IllegalStateException("허용되지 않은 업데이트 출처입니다.")
            }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean previous APKs
            dir.listFiles()?.forEach { runCatching { it.delete() } }
            val outFile = File(dir, "couple-ledger-update.apk")

            val req = Request.Builder()
                .url(apkUrl)
                .addHeader("User-Agent", "CoupleLedger-Android")
                .get()
                .build()

            var expectedTotal = -1L
            try {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("다운로드 실패 (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("빈 응답입니다.")
                    val total = body.contentLength()
                    expectedTotal = total
                    var downloaded = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(outFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            var lastEmit = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 120L || (total > 0 && downloaded == total)) {
                                    lastEmit = now
                                    withContext(Dispatchers.Main) { onProgress(downloaded, total) }
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (expectedTotal > 0L && outFile.length() != expectedTotal) {
                    throw IllegalStateException("APK 다운로드가 불완전합니다 (${outFile.length()} / $expectedTotal bytes).")
                }
                // Basic APK sanity check: must be > 1MB and start with ZIP/PK magic bytes
                if (outFile.length() < 1_000_000L) {
                    throw IllegalStateException("다운로드된 APK 파일이 올바르지 않습니다 (${outFile.length()} bytes).")
                }
                val magic = ByteArray(2)
                outFile.inputStream().use { it.read(magic) }
                if (magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte()) {
                    throw IllegalStateException("APK 파일 형식이 올바르지 않습니다.")
                }
                val cleanExpected = expectedSha256.trim().lowercase()
                if (cleanExpected.isNotEmpty()) {
                    if (cleanExpected.length != 64 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
                        throw IllegalStateException("APK 무결성(SHA-256) 정보 형식이 올바르지 않습니다.")
                    }
                    val actual = sha256Of(outFile)
                    if (actual != cleanExpected) {
                        throw IllegalStateException("APK 무결성(SHA-256) 검증에 실패했습니다.")
                    }
                }
                outFile
            } catch (t: Throwable) {
                runCatching { outFile.delete() }
                throw t
            }
        } finally {
            isDownloading.set(false)
        }
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun installApk(context: Context, apkFile: File) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            throw IllegalStateException("설치할 APK 파일을 찾을 수 없습니다.")
        }
        if (!canInstallPackages(context)) {
            openInstallPermissionSettings(context)
            throw IllegalStateException("알 수 없는 앱 설치 권한을 허용한 뒤 다시 시도해 주세요.")
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
