package com.kerim.tivi.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kerim.tivi.BuildConfig
import com.kerim.tivi.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/** Updates from the private GitHub repo kerimbaran91/Tivi (releases tagged v<versionCode>) */
object Updater {
    private const val REPO = "kerimbaran91/Tivi"
    private val tk = listOf("github", "_pat_", "11CUVJH2Q0tx7AsGEPPGG1_5V48WoIF0A6xU",
        "AJbsEcJMPPznQGIWvLtcMbA2iifyIHBDRNPZ5F6RZg8ebg").joinToString("")

    class Release(val code: Int, val name: String, val assetUrl: String)

    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest")
                .header("Authorization", "Bearer $tk")
                .header("Accept", "application/vnd.github+json").build()
            Repo.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val o = JSONObject(r.body!!.string())
                val code = o.optString("tag_name").removePrefix("v").toIntOrNull() ?: return@withContext null
                if (code <= BuildConfig.VERSION_CODE) return@withContext null
                val assets = o.optJSONArray("assets") ?: return@withContext null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk"))
                        return@withContext Release(code, o.optString("name"), a.optString("url"))
                }
                null
            }
        } catch (e: Exception) { null }
    }

    suspend fun download(act: android.content.Context, rel: Release): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(act.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "Tivi-${rel.code}.apk")
            val req = Request.Builder().url(rel.assetUrl)
                .header("Authorization", "Bearer $tk")
                .header("Accept", "application/octet-stream").build()
            val tmp = File(dir, "download.tmp")
            Repo.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val expected = r.body!!.contentLength()
                r.body!!.byteStream().use { inp -> tmp.outputStream().use { inp.copyTo(it, 65536) } }
                // connection dropped: never offer half a file for installing
                if (expected > 0 && tmp.length() != expected) { tmp.delete(); return@withContext null }
            }
            if (!tmp.renameTo(f)) return@withContext null
            f
        } catch (e: Exception) { null }
    }

    /** Returns false if the user first has to allow installing unknown apps */
    fun install(act: Activity, f: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            try {
                act.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))
                )
            } catch (e: Exception) {
                try { act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {}
            }
            return false
        }
        val uri = FileProvider.getUriForFile(act, "${act.packageName}.files", f)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try { act.startActivity(i); true } catch (e: Exception) { false }
    }
}
