package bw.ridingapp.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Saved sign-in state. The app stores it in SharedPreferences; tests keep it in memory. */
interface SessionStore {
    var accessToken: String?
    var refreshToken: String?
    var serverUrl: String
}

class InMemorySessionStore(override var serverUrl: String) : SessionStore {
    override var accessToken: String? = null
    override var refreshToken: String? = null
}

/** An error the user can be shown: either from the server ({error: {code, message}}) or the network */
class ApiError(val code: String, override val message: String) : Exception(message)

/**
 * Builds the HTTP client. Adds the access token to every request and, when the server
 * answers 401, swaps the refresh token for a new pair once and retries.
 */
class ApiClient(private val session: SessionStore) {
    private val _signedOut = MutableStateFlow(false)
    /** Becomes true when the session can't be refreshed and the user must sign in again */
    val signedOut: StateFlow<Boolean> = _signedOut

    private val jsonType = "application/json".toMediaType()

    private val baseHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val authInterceptor = Interceptor { chain ->
        val token = session.accessToken
        val req = if (token != null && chain.request().header("Authorization") == null) {
            chain.request().newBuilder().header("Authorization", "Bearer $token").build()
        } else chain.request()
        chain.proceed(req)
    }

    private val refreshLock = Any()

    private val authenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            if (response.request.url.encodedPath.contains("/v1/auth/")) return null
            if (responseCount(response) > 1) return null
            synchronized(refreshLock) {
                val sentToken = response.request.header("Authorization")?.removePrefix("Bearer ")
                // Another request already refreshed while we waited
                if (session.accessToken != null && session.accessToken != sentToken) {
                    return response.request.newBuilder().header("Authorization", "Bearer ${session.accessToken}").build()
                }
                val newToken = refreshTokens() ?: return null
                return response.request.newBuilder().header("Authorization", "Bearer $newToken").build()
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var r: Response? = response
        var n = 0
        while (r != null) { n++; r = r.priorResponse }
        return n
    }

    /** Returns the new access token, or null (and signs out) if the refresh token is no longer valid */
    fun refreshTokens(): String? {
        val refresh = session.refreshToken ?: return null.also { markSignedOut() }
        val body = AppJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refresh)).toRequestBody(jsonType)
        val req = Request.Builder().url(base() + "v1/auth/refresh").post(body).build()
        return try {
            baseHttp.newCall(req).execute().use { res ->
                if (res.code == 401 || res.code == 403) {
                    markSignedOut()
                    return null
                }
                if (!res.isSuccessful) return null // server trouble: keep the session, try later
                val result = AppJson.decodeFromString(AuthResult.serializer(), res.body!!.string())
                session.accessToken = result.accessToken
                session.refreshToken = result.refreshToken
                result.accessToken
            }
        } catch (e: IOException) {
            null
        }
    }

    fun markSignedOut() {
        session.accessToken = null
        session.refreshToken = null
        _signedOut.value = true
    }

    fun resetSignedOut() { _signedOut.value = false }

    private fun base() = session.serverUrl.trimEnd('/') + "/"

    private var cachedUrl: String? = null
    private var retrofit: Retrofit? = null
    private val services = mutableMapOf<Class<*>, Any>()

    /** A Retrofit API interface for the current server address (rebuilt if the address changes) */
    @Synchronized
    fun <T : Any> service(type: Class<T>): T {
        val url = base()
        if (url != cachedUrl || retrofit == null) {
            val http = baseHttp.newBuilder().addInterceptor(authInterceptor).authenticator(authenticator).build()
            retrofit = Retrofit.Builder()
                .baseUrl(url)
                .client(http)
                .addConverterFactory(AppJson.asConverterFactory(jsonType))
                .build()
            services.clear()
            cachedUrl = url
        }
        @Suppress("UNCHECKED_CAST")
        return services.getOrPut(type) { retrofit!!.create(type) } as T
    }

    /** Sign-in and profile endpoints, shared by both apps */
    val auth: AuthApi get() = service(AuthApi::class.java)
}

/** Runs an API call and turns failures into [ApiError] with a message the user can understand */
suspend fun <T> apiCall(block: suspend () -> T): T {
    try {
        return block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        val raw = e.response()?.errorBody()?.string()
        val parsed = raw?.let { runCatching { AppJson.decodeFromString(ErrorBody.serializer(), it).error }.getOrNull() }
        throw ApiError(parsed?.code ?: "HTTP_${e.code()}", parsed?.message ?: "Something went wrong (${e.code()})")
    } catch (e: IOException) {
        throw ApiError("NETWORK", "Can't reach the server. Check your internet connection.")
    } catch (e: IllegalArgumentException) {
        throw ApiError("BAD_SERVER_URL", "The server address is not valid")
    }
}
