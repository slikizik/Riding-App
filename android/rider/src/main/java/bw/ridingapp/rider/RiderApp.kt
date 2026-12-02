package bw.ridingapp.rider

import android.app.Application
import bw.ridingapp.core.CoreContainer
import bw.ridingapp.core.HasContainer
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.rider.data.RiderApi
import bw.ridingapp.rider.data.rider

class RiderApp : Application(), HasContainer {
    lateinit var container: AppContainer
        private set
    override val coreContainer: CoreContainer get() = container

    override fun onCreate() {
        super.onCreate()
        MapConfig.styleUrl = BuildConfig.MAP_STYLE_URL
        container = AppContainer(this)
    }
}

class AppContainer(app: Application) : CoreContainer(app, BuildConfig.API_BASE_URL) {
    val api: RiderApi get() = client.rider
}
