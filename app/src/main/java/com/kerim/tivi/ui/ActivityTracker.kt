package com.kerim.tivi.ui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/** Knows the visible activity, so an update dialog can pop up inside the app */
object ActivityTracker : Application.ActivityLifecycleCallbacks {
    private var current: WeakReference<Activity>? = null

    fun visible(): Activity? = current?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    override fun onActivityResumed(a: Activity) { current = WeakReference(a); UpdateUi.onActivityResumed(a) }
    override fun onActivityPaused(a: Activity) { if (current?.get() === a) current = null }
    override fun onActivityCreated(a: Activity, b: Bundle?) {
        if (a is PlayerActivity) return
        val want = if (a.isTablet) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                   else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (a.requestedOrientation != want) a.requestedOrientation = want
    }
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}
