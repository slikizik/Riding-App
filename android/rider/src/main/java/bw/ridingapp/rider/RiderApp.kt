package bw.ridingapp.rider

import android.app.Application
import bw.ridingapp.core.CoreContainer
import bw.ridingapp.core.HasContainer
import bw.ridingapp.core.push.FirebaseConfig
import bw.ridingapp.core.push.Push
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.core.ui.theme.ThemeStore
import bw.ridingapp.rider.push.TripAlerts
import bw.ridingapp.rider.data.RiderApi
import bw.ridingapp.rider.data.rider

class RiderApp : Application(), HasContainer {
    lateinit var container: AppContainer
        private set
    override val coreContainer: CoreContainer get() = container

    override fun onCreate() {
        super.onCreate()
        MapConfig.styleUrl = BuildConfig.MAP_STYLE_URL
        MapConfig.darkStyleUrl = BuildConfig.MAP_DARK_STYLE_URL
        ThemeStore.init(this)
        TripAlerts.createChannel(this)
        Push.init(
            this,
            FirebaseConfig(BuildConfig.FIREBASE_APP_ID, BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.FIREBASE_SENDER_ID),
        )
        container = AppContainer(this)
    }
}

class AppContainer(app: Application) : CoreContainer(app, BuildConfig.API_BASE_URL) {
    val api: RiderApi get() = client.rider
}
