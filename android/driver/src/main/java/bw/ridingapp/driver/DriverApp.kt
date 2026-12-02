package bw.ridingapp.driver

import android.app.Application
import bw.ridingapp.core.CoreContainer
import bw.ridingapp.core.HasContainer
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.driver.data.DriverApi
import bw.ridingapp.driver.data.driver
import bw.ridingapp.driver.location.AndroidLocationTracker
import bw.ridingapp.driver.location.LocationTracker
import bw.ridingapp.driver.notify.Alerts

class DriverApp : Application(), HasContainer {
    lateinit var container: DriverContainer
        private set
    override val coreContainer: CoreContainer get() = container

    override fun onCreate() {
        super.onCreate()
        MapConfig.styleUrl = BuildConfig.MAP_STYLE_URL
        Alerts.createChannels(this)
        container = DriverContainer(this)
    }
}

class DriverContainer(private val app: Application) : CoreContainer(app, BuildConfig.API_BASE_URL) {
    val api: DriverApi get() = client.driver

    /** Replaced by a fake in screen tests */
    var tracker: LocationTracker = AndroidLocationTracker(app, realtime, client)

    /** Ride-request alerts; tests turn them off */
    var showOfferAlert: (bw.ridingapp.core.data.Offer) -> Unit = { Alerts.showOffer(app, it) }
    var clearOfferAlert: () -> Unit = { Alerts.clearOffer(app) }
}
