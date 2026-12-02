package com.kerim.tivi.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.kerim.tivi.ui.UpdateUi

/** Result of the self-install (PackageInstaller session) */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // first update: Android asks once ("Installieren?")
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(it) } catch (e: Exception) { UpdateUi.installFailed(ctx, "Installation konnte nicht gestartet werden") }
                }
                UpdateUi.installStarted()
            }
            PackageInstaller.STATUS_SUCCESS -> UpdateUi.installStarted()
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateUi.installFailed(ctx, "Update abgebrochen")
            else -> {
                val m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                UpdateUi.installFailed(ctx, "Update fehlgeschlagen" + if (m.isNotBlank()) ": $m" else "")
            }
        }
    }
}
