package bw.ridingapp.rider.data

import bw.ridingapp.core.data.ActiveRide
import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.CancelRequest
import bw.ridingapp.core.data.CreateRide
import bw.ridingapp.core.data.Estimate
import bw.ridingapp.core.data.EstimateRequest
import bw.ridingapp.core.data.Ok
import bw.ridingapp.core.data.RateRequest
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideList
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface RiderApi {
    @POST("v1/rides/estimate") suspend fun estimate(@Body body: EstimateRequest): Estimate
    @POST("v1/rides") suspend fun requestRide(@Body body: CreateRide): Ride
    @GET("v1/rides/active") suspend fun activeRide(): ActiveRide
    @GET("v1/rides/{id}") suspend fun ride(@Path("id") id: String): Ride
    @GET("v1/rides") suspend fun history(
        @Query("as") role: String = "rider",
        @Query("limit") limit: Int = 20,
        @Query("before") before: String? = null,
    ): RideList
    @POST("v1/rides/{id}/cancel") suspend fun cancel(@Path("id") id: String, @Body body: CancelRequest): Ride
    @POST("v1/rides/{id}/rate") suspend fun rate(@Path("id") id: String, @Body body: RateRequest): Ok
}

val ApiClient.rider: RiderApi get() = service(RiderApi::class.java)
