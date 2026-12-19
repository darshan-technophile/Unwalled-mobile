package app.unwalled

import android.app.Application
import app.unwalled.data.LibraryStore

class UnwalledApp : Application() {
    lateinit var library: LibraryStore
        private set

    override fun onCreate() {
        super.onCreate()
        library = LibraryStore(this)
        instance = this
    }

    companion object {
        lateinit var instance: UnwalledApp
            private set
    }
}
