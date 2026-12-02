package bw.ridingapp.core

import android.content.Context
import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.Realtime
import bw.ridingapp.core.data.SessionStore
import bw.ridingapp.core.util.PlaceSearch
import bw.ridingapp.core.util.Places

/** Objects both apps share: saved sign-in, HTTP client, live connection, places */
open class CoreContainer(private val context: Context, defaultServerUrl: String) {
    val session = PrefsSessionStore(context, defaultServerUrl)
    val client = ApiClient(session)
    val realtime = Realtime(session, client)

    private var _places: PlaceSearch? = null
    /** Created on first use; tests can replace it */
    var places: PlaceSearch
        get() = _places ?: Places(context).also { _places = it }
        set(v) { _places = v }
}

/** Implemented by each app's Application class */
interface HasContainer {
    val coreContainer: CoreContainer
}

class PrefsSessionStore(context: Context, private val defaultServerUrl: String) : SessionStore {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    override var accessToken: String?
        get() = prefs.getString("access", null)
        set(v) = prefs.edit().putString("access", v).apply()

    override var refreshToken: String?
        get() = prefs.getString("refresh", null)
        set(v) = prefs.edit().putString("refresh", v).apply()

    override var serverUrl: String
        get() = prefs.getString("server", null)?.takeIf { it.isNotBlank() } ?: defaultServerUrl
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
