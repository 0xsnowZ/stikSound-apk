package app.stiksound.android

import android.app.Application
import app.stiksound.core.data.EphemeralJobManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class StikSoundApplication : Application() {

    @Inject
    lateinit var ephemeralJobManager: EphemeralJobManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            ephemeralJobManager.recoverStaleJobs()
        }
    }
}
