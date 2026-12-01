package bw.ridingapp.rider

import android.app.Application
import android.content.Context
import bw.ridingapp.rider.data.ApiClient
import bw.ridingapp.rider.data.Realtime
import bw.ridingapp.rider.data.SessionStore
import bw.ridingapp.rider.util.PlaceSearch
import bw.ridingapp.rider.util.Places

class RiderApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Shared objects for the whole app */
class AppContainer(private val context: Context) {
    val session = PrefsSessionStore(context)
    val client = ApiClient(session)
    val realtime = Realtime(session, client)

    private var _places: PlaceSearch? = null
    /** Created on first use; tests can replace it */
    var places: PlaceSearch
        get() = _places ?: Places(context).also { _places = it }
        set(v) { _places = v }
}

class PrefsSessionStore(context: Context) : SessionStore {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    override var accessToken: String?
        get() = prefs.getString("access", null)
        set(v) = prefs.edit().putString("access", v).apply()

    override var refreshToken: String?
        get() = prefs.getString("refresh", null)
        set(v) = prefs.edit().putString("refresh", v).apply()

    override var serverUrl: String
        get() = prefs.getString("server", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.API_BASE_URL
        set(v) = prefs.edit().putString("server", v.trim()).apply()

    var userName: String?
        get() = prefs.getString("name", null)
        set(v) = prefs.edit().putString("name", v).apply()

    var userPhone: String?
        get() = prefs.getString("phone", null)
        set(v) = prefs.edit().putString("phone", v).apply()

    val isSignedIn get() = refreshToken != null

    fun clear() {
        prefs.edit().remove("access").remove("refresh").remove("name").remove("phone").apply()
    }
}
