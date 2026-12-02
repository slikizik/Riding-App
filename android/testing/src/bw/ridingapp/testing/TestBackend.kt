package bw.ridingapp.testing

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.fail
import java.io.File
import kotlin.random.Random

/**
 * Plain-HTTP access to a running backend for tests: plays the driver and admin side,
 * and reads SMS codes from the server log (server must run with SMS_PROVIDER=console).
 */
object TestBackend {
    val baseUrl: String? = System.getenv("RIDER_IT_BASE_URL")
    private val smsLog: String? = System.getenv("RIDER_IT_SMS_LOG")
    private val adminPhone: String? = System.getenv("RIDER_IT_ADMIN_PHONE")
    val configured get() = baseUrl != null && smsLog != null && adminPhone != null

    private val http = OkHttpClient()
    private val json = "application/json".toMediaType()

    fun randomPhone() = "+26771" + Random.nextInt(100_000, 999_999)

    fun latestCode(phone: String): String {
        repeat(30) {
            File(smsLog!!).readLines().lastOrNull { it.contains("to=$phone") }?.let { line ->
                return Regex("code is (\\d{6})").find(line)!!.groupValues[1]
            }
            Thread.sleep(100)
        }
        fail("no SMS sent to $phone")
        error("unreachable")
    }

    class HttpFailure(val status: Int, body: String) : AssertionError("HTTP $status $body")

    fun call(method: String, path: String, token: String? = null, body: String? = null): JSONObject {
        val req = Request.Builder().url(baseUrl + path)
            .method(method, body?.toRequestBody(json) ?: if (method == "POST") "{}".toRequestBody(json) else null)
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        http.newCall(req).execute().use { res ->
            val text = res.body!!.string()
            if (!res.isSuccessful) throw HttpFailure(res.code, "$method $path: $text")
            return JSONObject(text)
        }
    }

    fun signIn(phone: String): String {
        try {
            call("POST", "/v1/auth/otp/request", body = """{"phone":"$phone"}""")
        } catch (e: HttpFailure) {
            // A code was sent to this number moments ago (e.g. a previous test run): wait it out
            if (e.status != 429) throw e
            Thread.sleep(31_000)
            call("POST", "/v1/auth/otp/request", body = """{"phone":"$phone"}""")
        }
        return call("POST", "/v1/auth/otp/verify", body = """{"phone":"$phone","code":"${latestCode(phone)}"}""").getString("accessToken")
    }

    val adminToken: String by lazy { signIn(adminPhone!!) }

    /** Registers, approves and puts online a driver near Main Mall. Returns (driverId, token). */
    fun onlineDriver(name: String = "Kabo", platePrefix: String = "B ${Random.nextInt(100, 999)}"): Pair<String, String> {
        val token = signIn(randomPhone())
        call("PATCH", "/v1/me", token, """{"name":"$name"}""")
        val plate = "$platePrefix ${('A'..'Z').shuffled().take(3).joinToString("")}"
        val d = call("POST", "/v1/drivers/apply", token,
            """{"licenseNumber":"DL${Random.nextInt(100000, 999999)}","vehicleMake":"Toyota","vehicleModel":"Corolla",
               "vehicleColor":"White","vehiclePlate":"$plate","vehicleYear":2019,"vehicleClass":"economy"}""")
        val id = d.getString("userId")
        call("POST", "/v1/admin/drivers/$id/approve", adminToken)
        call("POST", "/v1/drivers/me/location", token, """{"lat":-24.656,"lng":25.9095}""")
        call("POST", "/v1/drivers/me/online", token)
        return id to token
    }

    /** Signs up a rider and requests Main Mall -> Riverwalk Mall. Returns (riderToken, rideId). */
    fun riderRequestsRide(name: String = "Thabo"): Pair<String, String> {
        val token = signIn(randomPhone())
        call("PATCH", "/v1/me", token, """{"name":"$name"}""")
        val ride = call("POST", "/v1/rides", token,
            """{"pickup":{"lat":-24.6553,"lng":25.9087,"address":"Main Mall"},
               "dropoff":{"lat":-24.665,"lng":25.934,"address":"Riverwalk Mall"},
               "vehicleClass":"economy","paymentMethod":"cash"}""")
        return token to ride.getString("id")
    }

    fun approveDriver(userId: String) = call("POST", "/v1/admin/drivers/$userId/approve", adminToken)

    /** Waits until the dispatcher offers the driver a ride; returns its id */
    fun awaitOffer(driverToken: String, rideId: String? = null): String {
        repeat(60) {
            val offer = call("GET", "/v1/drivers/me/offer", driverToken).optJSONObject("offer")
            val id = offer?.getString("rideId")
            if (id != null && (rideId == null || id == rideId)) return id
            Thread.sleep(250)
        }
        fail("driver never got the offer")
        error("unreachable")
    }
}
