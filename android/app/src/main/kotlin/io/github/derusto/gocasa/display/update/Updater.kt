/*
 * Ported from View Assist Companion App (VACA), app/src/main/java/com/msp1974/vacompanion/utils/Updater.kt
 * at commit 5b42d23: https://github.com/msp1974/ViewAssistCompanionApp
 *
 * Copyright © 2025 Mark Parker
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
 * implied. See the License for the specific language governing permissions and limitations under the
 * License. VACA's LICENSE and NOTICE are in android/third_party/vaca/.
 *
 * Changed from the original: reads `releases/latest` with HttpURLConnection and org.json instead of
 * Ktor and kotlinx.serialization; takes only stable `vX.Y.Z` releases and the
 * `gocasa-display-<ver>.apk` asset; compares versions without the semver library; returns a
 * failed download instead of hanging when DownloadManager loses it; and installs with ACTION_VIEW
 * on every API level, as ACTION_INSTALL_PACKAGE is deprecated.
 */
package io.github.derusto.gocasa.display.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONException
import org.json.JSONObject

/** A stable release of the Display app and its APK asset. */
internal data class LatestRelease(val version: String, val apkUrl: String)

/** The GitHub Releases API check. Blocks: call off the main thread. */
internal object ReleaseCheck {
    sealed interface Result {
        /** GitHub answered: [release] is the latest stable one with an APK, or null if there is none. */
        data class Checked(val release: LatestRelease?) : Result

        data object Failed : Result
    }

    private const val TIMEOUT_MS = 10_000
    private val STABLE_TAG = Regex("""v(\d+\.\d+\.\d+)""")
    private val VERSION = Regex("""(\d+)\.(\d+)\.(\d+)""")

    fun fetch(apiUrl: String): Result {
        val connection = try {
            URL(apiUrl).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return Result.Failed
        }
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Result.Checked(parse(connection.inputStream.bufferedReader().use { it.readText() }))
                // GitHub answers 404 until the first stable release is published.
                HttpURLConnection.HTTP_NOT_FOUND -> Result.Checked(null)
                else -> Result.Failed
            }
        } catch (_: IOException) {
            Result.Failed
        } catch (_: JSONException) {
            Result.Failed
        } finally {
            connection.disconnect()
        }
    }

    /** The release in a `releases/latest` answer, or null if it isn't a stable release with our APK. */
    fun parse(json: String): LatestRelease? {
        val release = JSONObject(json)
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val version = STABLE_TAG.matchEntire(release.optString("tag_name"))?.groupValues?.get(1) ?: return null
        val assets = release.optJSONArray("assets") ?: return null
        val apkName = "gocasa-display-$version.apk"
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            if (asset.optString("name") == apkName) {
                val url = asset.optString("browser_download_url")
                return if (url.isEmpty()) null else LatestRelease(version, url)
            }
        }
        return null
    }

    /** True if [version] is later than the [installed] versionName; one that isn't X.Y.Z counts as older. */
    fun isNewer(version: String, installed: String): Boolean {
        val latest = numbers(version) ?: return false
        val current = numbers(installed) ?: return true
        for ((have, next) in current.zip(latest)) {
            if (have != next) return next > have
        }
        return false
    }

    private fun numbers(version: String): List<Long>? = VERSION.matchEntire(version)?.groupValues?.drop(1)?.map { it.toLongOrNull() ?: return null }
}

/** Downloads a release's APK with DownloadManager and builds the system installer's intent. */
internal class ApkDownload(private val context: Context) {
    private val downloads by lazy { context.getSystemService(DownloadManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private var polling: Runnable? = null
    private var downloadId: Long? = null

    /** Starts the download; [onDone] gets the installer's content URI, or null if it failed. On the main thread. */
    fun start(release: LatestRelease, onDone: (Uri?) -> Unit) {
        cancel()
        val file = apkFile()
        if (file.exists()) file.delete()
        val id = try {
            downloads.enqueue(
                DownloadManager.Request(Uri.parse(release.apkUrl))
                    .setTitle("GoCasa Display ${release.version}")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, APK_NAME),
            )
        } catch (_: RuntimeException) {
            // No external storage, or DownloadManager disabled.
            return onDone(null)
        }
        downloadId = id
        poll(id, onDone)
    }

    /** Stops a download still running. */
    fun cancel() {
        polling?.let(main::removeCallbacks)
        polling = null
        downloadId?.let { downloads.remove(it) }
        downloadId = null
    }

    private fun poll(id: Long, onDone: (Uri?) -> Unit) {
        val status = downloads.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
        when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                polling = null
                downloadId = null
                onDone(FileProvider.getUriForFile(context, "${context.packageName}.provider", apkFile()))
            }
            // A removed download (cleared from the Downloads app) is a failure too.
            DownloadManager.STATUS_FAILED, null -> {
                polling = null
                downloadId = null
                onDone(null)
            }
            else -> Runnable { poll(id, onDone) }.also {
                polling = it
                main.postDelayed(it, POLL_MS)
            }
        }
    }

    private fun apkFile() = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), APK_NAME)

    companion object {
        private const val APK_NAME = "gocasa-display.apk"
        private const val POLL_MS = 1_000L

        /** The system installer for a downloaded APK; the user confirms there every time. */
        fun installIntent(apk: Uri): Intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apk, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
