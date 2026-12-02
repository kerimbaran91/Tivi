package com.kerim.tivi.ui

import android.app.Activity
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kerim.tivi.data.Repo
import com.kerim.tivi.update.Updater
import kotlinx.coroutines.launch
import java.io.File

object UpdateUi {
    private var running = false
    /** Downloaded update that could not be shown yet (app was in the background) */
    private var pending: Pair<Updater.Release, File>? = null

    fun run(act: AppCompatActivity, manual: Boolean) {
        if (running || Repo.store.active()?.id == "test") return
        pending?.let { (rel, f) -> if (f.exists()) { pending = null; ask(act, rel, f); return } else pending = null }
        if (!manual && System.currentTimeMillis() - Repo.store.lastUpdateCheck < 3 * 3600_000L) return
        running = true
        val app = act.applicationContext
        fun toast(s: String, long: Boolean = false) = Toast.makeText(app, s, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        // runs on even when the screen that started it is left (e.g. guide → Filme)
        Repo.appScope.launch {
            try {
                if (manual) toast("Suche nach Updates…")
                val rel = Updater.check()
                if (rel == null) {
                    Repo.store.lastUpdateCheck = System.currentTimeMillis()
                    if (manual) toast("Du hast die neueste Version.", true)
                    return@launch
                }
                if (manual) toast("Update wird geladen…")
                val f = Updater.download(app, rel)
                if (f == null) {
                    if (manual) toast("Download fehlgeschlagen. Bitte nochmal versuchen.", true)
                    return@launch   // no timestamp: the next start tries again
                }
                Repo.store.lastUpdateCheck = System.currentTimeMillis()
                val front = ActivityTracker.visible()
                if (front != null) ask(front, rel, f) else pending = rel to f
            } finally {
                running = false
            }
        }
    }

    private fun ask(act: Activity, rel: Updater.Release, f: File) {
        AlertDialog.Builder(act)
            .setTitle("Update bereit")
            .setMessage("${rel.name} ist heruntergeladen. Jetzt installieren?")
            .setPositiveButton("Installieren") { _, _ ->
                if (!Updater.install(act, f)) {
                    Repo.store.lastUpdateCheck = 0
                    Toast.makeText(act, "Bitte erlaube Tivi das Installieren von Apps und öffne Tivi dann erneut.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Später", null)
            .show()
    }
}
