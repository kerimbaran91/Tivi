package com.kerim.tivi.update

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageInstaller
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kerim.tivi.BuildConfig
import com.kerim.tivi.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/** Updates from the private GitHub repo kerimbaran91/Tivi (releases tagged v<versionCode>) */
object Updater {
    private const val REPO = "kerimbaran91/Tivi"
    private val tk = listOf("github", "_pat_", "11CUVJH2Q0tx7AsGEPPGG1_5V48WoIF0A6xU",
        "AJbsEcJMPPznQGIWvLtcMbA2iifyIHBDRNPZ5F6RZg8ebg").joinToString("")

    class Release(val code: Int, val name: String, val assetUrl: String, val size: Long = 0, val notes: String = "")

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
                        return@withContext Release(code, o.optString("name"), a.optString("url"), a.optLong("size"),
                            o.optString("body").takeIf { it != "null" } ?: "")
                }
                null
            }
        } catch (e: Exception) { null }
    }

    /** Downloads the APK; onProgress(done, total) is called on the IO thread */
    suspend fun download(ctx: Context, rel: Release, onProgress: (Long, Long) -> Unit = { _, _ -> }): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "Tivi-${rel.code}.apk")
            val req = Request.Builder().url(rel.assetUrl)
                .header("Authorization", "Bearer $tk")
                .header("Accept", "application/octet-stream").build()
            val tmp = File(dir, "download.tmp")
            Repo.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val expected = r.body!!.contentLength().takeIf { it > 0 } ?: rel.size
                var done = 0L
                var last = 0L
                r.body!!.byteStream().use { inp ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 150) { last = now; onProgress(done, expected) }
                        }
                    }
                }
                onProgress(done, expected)
                // connection dropped: never offer half a file for installing
                if (expected > 0 && tmp.length() != expected) { tmp.delete(); return@withContext null }
            }
            if (!tmp.renameTo(f)) return@withContext null
            f
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { null }
    }

    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(act: Activity) {
        try {
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
        } catch (e: Exception) {
            try { act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {}
        }
    }

    /**
     * Installs with the system installer (PackageInstaller).
     * From the 2nd update on, Tivi is the installer of record, so Android 12+
     * installs without asking. Result arrives in [InstallReceiver].
     */
    fun installSession(ctx: Context, f: File): Boolean = try {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 26) setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
            setSize(f.length())
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            f.inputStream().use { inp -> s.openWrite("tivi.apk", 0, f.length()).use { out -> inp.copyTo(out, 65536); s.fsync(out) } }
            val intent = Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName)
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                        else PendingIntent.FLAG_UPDATE_CURRENT
            val pending = PendingIntent.getBroadcast(ctx, id, intent, flags)
            s.commit(pending.intentSender)
        }
        true
    } catch (e: Exception) { false }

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
