package bw.ridingapp.rider.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface RiderApi {
    @POST("v1/auth/otp/request") suspend fun requestOtp(@Body body: OtpRequest): OtpRequested
    @POST("v1/auth/otp/verify") suspend fun verifyOtp(@Body body: OtpVerify): AuthResult
    @POST("v1/auth/logout") suspend fun logout(@Body body: RefreshRequest): Ok

    @GET("v1/me") suspend fun me(): User
    @PATCH("v1/me") suspend fun updateProfile(@Body body: UpdateProfile): User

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
