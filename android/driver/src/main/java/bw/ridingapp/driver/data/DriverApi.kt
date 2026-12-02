package bw.ridingapp.driver.data

import bw.ridingapp.core.data.ActiveRide
import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.DriverApplication
import bw.ridingapp.core.data.DriverCancelRequest
import bw.ridingapp.core.data.DriverProfile
import bw.ridingapp.core.data.Earnings
import bw.ridingapp.core.data.LocationUpdate
import bw.ridingapp.core.data.OfferEnvelope
import bw.ridingapp.core.data.Ok
import bw.ridingapp.core.data.OnlineState
import bw.ridingapp.core.data.RateRequest
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideList
import bw.ridingapp.core.data.VehicleClass
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface DriverApi {
    @GET("v1/vehicle-classes") suspend fun vehicleClasses(): List<VehicleClass>

    @POST("v1/drivers/apply") suspend fun apply(@Body body: DriverApplication): DriverProfile
    /** 404 (NOT_FOUND) when this user hasn't applied yet */
    @GET("v1/drivers/me") suspend fun me(): DriverProfile

    @POST("v1/drivers/me/online") suspend fun goOnline(): OnlineState
    @POST("v1/drivers/me/offline") suspend fun goOffline(): OnlineState
    @POST("v1/drivers/me/location") suspend fun location(@Body body: LocationUpdate): Ok
    @GET("v1/drivers/me/offer") suspend fun pendingOffer(): OfferEnvelope
    /** [from]/[to] are ISO dates; defaults to today */
    @GET("v1/drivers/me/earnings") suspend fun earnings(@Query("from") from: String? = null, @Query("to") to: String? = null): Earnings

    @GET("v1/rides/active") suspend fun activeRide(): ActiveRide
    @GET("v1/rides") suspend fun history(@Query("as") role: String = "driver", @Query("limit") limit: Int = 30): RideList

    @POST("v1/rides/{id}/accept") suspend fun accept(@Path("id") id: String): Ride
    @POST("v1/rides/{id}/decline") suspend fun decline(@Path("id") id: String): Ok
    @POST("v1/rides/{id}/arrived") suspend fun arrived(@Path("id") id: String): Ride
    @POST("v1/rides/{id}/start") suspend fun start(@Path("id") id: String): Ride
    @POST("v1/rides/{id}/complete") suspend fun complete(@Path("id") id: String): Ride
    @POST("v1/rides/{id}/cancel") suspend fun cancel(@Path("id") id: String, @Body body: DriverCancelRequest): Ride
    @POST("v1/rides/{id}/rate") suspend fun rate(@Path("id") id: String, @Body body: RateRequest): Ok
}

val ApiClient.driver: DriverApi get() = service(DriverApi::class.java)
