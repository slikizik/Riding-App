package bw.ridingapp.core.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST

interface AuthApi {
    @POST("v1/auth/otp/request") suspend fun requestOtp(@Body body: OtpRequest): OtpRequested
    @POST("v1/auth/otp/verify") suspend fun verifyOtp(@Body body: OtpVerify): AuthResult
    @POST("v1/auth/logout") suspend fun logout(@Body body: RefreshRequest): Ok
    @GET("v1/me") suspend fun me(): User
    @PATCH("v1/me") suspend fun updateProfile(@Body body: UpdateProfile): User
}
