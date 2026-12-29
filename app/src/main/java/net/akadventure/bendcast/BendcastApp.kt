package net.akadventure.bendcast

import android.app.Application
import net.akadventure.bendcast.data.AppStore

class BendcastApp : Application() {
    lateinit var store: AppStore
        private set

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
    }
}
