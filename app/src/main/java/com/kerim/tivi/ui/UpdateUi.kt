package com.kerim.tivi.ui

import android.app.Activity
import android.content.Context
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kerim.tivi.BuildConfig
import com.kerim.tivi.data.Repo
import com.kerim.tivi.update.Updater
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.util.Locale

/**
 * Update flow: check on every app start → "Neue Version verfügbar" →
 * download with progress bar → Tivi installs the update itself.
 */
object UpdateUi {
    private var checking = false
    private var busy = false                 // dialog / download / install running
    private var skippedCode = 0              // "Später" pressed: don't ask again until the app restarts
    private var lastAutoCheck = 0L
    /** downloaded, waiting for the "install unknown apps" permission */
    private var waitingFile: File? = null
    private var job: Job? = null
    private var dlgRef: AlertDialog? = null

    /** manual = from the settings ("Nach Updates suchen") */
    fun run(act: AppCompatActivity, manual: Boolean) {
        if (checking || busy || Repo.store.active()?.id == "test") return
        if (!manual && System.currentTimeMillis() - lastAutoCheck < 10 * 60_000L) return
        checking = true
        val app = act.applicationContext
        if (manual) toast(app, "Suche nach Updates…")
        Repo.appScope.launch {
            try {
                if (!manual) lastAutoCheck = System.currentTimeMillis()
                val rel = Updater.check()
                Repo.store.lastUpdateCheck = System.currentTimeMillis()
                if (rel == null) { if (manual) toast(app, "Du hast die neueste Version (${BuildConfig.VERSION_NAME}).", true); return@launch }
                if (!manual && rel.code == skippedCode) return@launch
                val front = ActivityTracker.visible() as? AppCompatActivity ?: return@launch
                offer(front, rel)
            } finally { checking = false }
        }
    }

    /** "Neue Version verfügbar" */
    private fun offer(act: AppCompatActivity, rel: Updater.Release) {
        busy = true
        val size = if (rel.size > 0) " (${mb(rel.size)} MB)" else ""
        val notes = rel.notes.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12).joinToString("\n")
        AlertDialog.Builder(act)
            .setTitle("Neue Version verfügbar")
            .setMessage("${rel.name} ist da$size.\nDu hast Tivi ${BuildConfig.VERSION_NAME}." + if (notes.isNotEmpty()) "\n\n$notes" else "")
            .setPositiveButton("Jetzt aktualisieren") { _, _ -> download(act, rel) }
            .setNegativeButton("Später") { _, _ -> skippedCode = rel.code; busy = false }
            .setOnCancelListener { skippedCode = rel.code; busy = false }
            .show()
    }

    /** Download with progress bar */
    private fun download(act: AppCompatActivity, rel: Updater.Release) {
        val app = act.applicationContext
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dp(24), act.dp(12), act.dp(24), act.dp(4)) }
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; isIndeterminate = rel.size <= 0
            progressTintList = android.content.res.ColorStateList.valueOf(C.acc)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(C.line)
        }
        val label = act.tv("Verbindung wird aufgebaut…", 15f, C.mut)
        box.addView(bar, LinearLayout.LayoutParams(MATCH, act.dp(10)))
        box.addView(label, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(10) })
        val dlg = AlertDialog.Builder(act)
            .setTitle("Update wird geladen")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Abbrechen") { _, _ -> job?.cancel(); busy = false }
            .show()
        dlgRef = dlg

        job = Repo.appScope.launch {
            val f = Updater.download(app, rel) { done, total ->
                Repo.appScope.launch {
                    if (!dlg.isShowing) return@launch
                    if (total > 0) {
                        bar.isIndeterminate = false
                        bar.progress = (done * 1000 / total).toInt().coerceIn(0, 1000)
                        label.text = "${done * 100 / total} %  ·  ${mb(done)} von ${mb(total)} MB"
                    } else label.text = "${mb(done)} MB geladen"
                }
            }
            if (f == null) {
                if (dlg.isShowing) try { dlg.dismiss() } catch (_: Exception) {}
                if (busy) toast(app, "Download fehlgeschlagen. Bitte Internet prüfen und nochmal versuchen.", true)
                busy = false
                return@launch
            }
            bar.isIndeterminate = true
            label.text = "Wird installiert…"
            install(app, f, dlg)
        }
    }

    private suspend fun install(app: Context, f: File, dlg: AlertDialog?) {
        if (!Updater.canInstall(app)) {
            // first time only: Android needs the permission "Apps installieren"
            waitingFile = f
            try { dlg?.dismiss() } catch (_: Exception) {}
            val front = ActivityTracker.visible() ?: run { busy = false; return }
            AlertDialog.Builder(front)
                .setTitle("Einmalige Erlaubnis")
                .setMessage("Damit Tivi sich selbst aktualisieren kann, erlaube im nächsten Fenster „Apps aus dieser Quelle zulassen“ und geh dann zurück. Das Update wird danach automatisch installiert.")
                .setPositiveButton("Einstellungen öffnen") { _, _ -> Updater.openInstallPermission(front) }
                .setNegativeButton("Später") { _, _ -> waitingFile = null; busy = false }
                .setCancelable(false)
                .show()
            return
        }
        val ok = withContext(Dispatchers.IO) { Updater.installSession(app, f) }
        if (!ok) {
            try { dlg?.dismiss() } catch (_: Exception) {}
            busy = false
            toast(app, "Installation konnte nicht gestartet werden.", true)
        }
        // otherwise Android installs now; Tivi closes when it is done
    }

    /** Called for every activity that comes to the front */
    fun onActivityResumed(a: Activity) {
        val f = waitingFile ?: return
        if (!Updater.canInstall(a)) return
        waitingFile = null
        if (!f.exists()) { busy = false; return }
        toast(a.applicationContext, "Update wird installiert…")
        Repo.appScope.launch { install(a.applicationContext, f, null) }
    }

    fun installStarted() { /* Tivi gets replaced and closes */ }

    fun installFailed(ctx: Context, msg: String) {
        busy = false
        try { dlgRef?.takeIf { it.isShowing }?.dismiss() } catch (_: Exception) {}
        dlgRef = null
        toast(ctx.applicationContext, msg, true)
    }

    private fun mb(b: Long) = String.format(Locale.GERMANY, "%.1f", b / 1048576.0)

    private fun toast(ctx: Context, s: String, long: Boolean = false) =
        Toast.makeText(ctx, s, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
}
