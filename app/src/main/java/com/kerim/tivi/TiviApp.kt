package com.kerim.tivi

import android.app.Application
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodRepo
import com.kerim.tivi.ui.ActivityTracker

class TiviApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        VodRepo.init(this)
        registerActivityLifecycleCallbacks(ActivityTracker)
    }
}
