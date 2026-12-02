package bw.ridingapp.core.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Mirrors the backend's JSON. Money is in thebe (P1.00 = 100). */

val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

@Serializable
data class User(
    val id: String,
    val phone: String,
    val name: String? = null,
    val rating: Double? = null,
    val ratingCount: Int = 0,
)

@Serializable data class OtpRequest(val phone: String)
@Serializable data class OtpRequested(val phone: String, val expiresInSeconds: Int)
@Serializable data class OtpVerify(val phone: String, val code: String)
@Serializable data class RefreshRequest(val refreshToken: String)
@Serializable data class AuthResult(val user: User, val accessToken: String, val refreshToken: String)
@Serializable data class UpdateProfile(val name: String)

@Serializable data class LatLngDto(val lat: Double, val lng: Double)

@Serializable
data class PlaceDto(val lat: Double, val lng: Double, val address: String? = null)

@Serializable data class EstimateRequest(val pickup: LatLngDto, val dropoff: LatLngDto)

@Serializable
data class RideOption(
    val vehicleClass: String,
    val displayName: String,
    val seats: Int = 4,
    val fare: Int,
    val surgeMultiplier: Double = 1.0,
    /** Minutes until the nearest free car of this type could arrive; null = none nearby */
    val etaMinutes: Int? = null,
)

@Serializable
data class Estimate(
    val distanceM: Int,
    val durationS: Int,
    val currency: String,
    val options: List<RideOption>,
)

@Serializable
data class CreateRide(
    val pickup: PlaceDto,
    val dropoff: PlaceDto,
    val vehicleClass: String,
    val paymentMethod: String = "cash",
)

@Serializable
data class Vehicle(
    val make: String? = null,
    val model: String? = null,
    val color: String? = null,
    val plate: String? = null,
    val `class`: String? = null,
    val year: Int? = null,
)

/** The rider, as their driver sees them (phone only while the trip is on) */
@Serializable
data class RiderInfo(
    val id: String,
    val name: String? = null,
    val rating: Double? = null,
    val phone: String? = null,
)

@Serializable
data class DriverInfo(
    val id: String,
    val name: String? = null,
    val rating: Double? = null,
    val phone: String? = null,
    val vehicle: Vehicle? = null,
)

@Serializable
data class DriverLocation(
    val lat: Double,
    val lng: Double,
    val heading: Double? = null,
    val updatedAt: Long? = null,
    val rideId: String? = null,
)

object RideStatus {
    const val SEARCHING = "searching"
    const val DRIVER_ASSIGNED = "driver_assigned"
    const val DRIVER_ARRIVED = "driver_arrived"
    const val IN_PROGRESS = "in_progress"
    const val COMPLETED = "completed"
    const val CANCELLED = "cancelled"
    const val NO_DRIVERS = "no_drivers"

    val ACTIVE = setOf(SEARCHING, DRIVER_ASSIGNED, DRIVER_ARRIVED, IN_PROGRESS)
    val CANCELLABLE = setOf(SEARCHING, DRIVER_ASSIGNED, DRIVER_ARRIVED)
}

@Serializable
data class Ride(
    val id: String,
    val status: String,
    val vehicleClass: String,
    val pickup: PlaceDto,
    val dropoff: PlaceDto,
    val distanceM: Int,
    val durationS: Int,
    val fare: Int,
    val currency: String,
    val paymentMethod: String = "cash",
    val requestedAt: String? = null,
    val assignedAt: String? = null,
    val arrivedAt: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val cancelledBy: String? = null,
    val cancelReason: String? = null,
    val driver: DriverInfo? = null,
    val rider: RiderInfo? = null,
    val driverLocation: DriverLocation? = null,
) {
    val isActive get() = status in RideStatus.ACTIVE
}

@Serializable data class ActiveRide(val ride: Ride? = null)
@Serializable data class RideList(val items: List<Ride>, val nextBefore: String? = null)
@Serializable data class CancelRequest(val reason: String? = null)
@Serializable data class RateRequest(val stars: Int, val comment: String? = null)
@Serializable data class Ok(val ok: Boolean = true)

@Serializable data class ErrorBody(val error: ErrorDetail)
@Serializable data class ErrorDetail(val code: String, val message: String)

// ---------------------------------------------------------------------------
// Driver side
// ---------------------------------------------------------------------------
@Serializable
data class VehicleClass(val vehicleClass: String, val displayName: String, val seats: Int = 4)

@Serializable
data class DriverProfile(
    val userId: String,
    /** pending | approved | rejected | suspended */
    val status: String,
    val statusReason: String? = null,
    val licenseNumber: String = "",
    val vehicle: Vehicle = Vehicle(),
    val rating: Double? = null,
    val ratingCount: Int = 0,
    val isOnline: Boolean = false,
)

@Serializable
data class DriverApplication(
    val licenseNumber: String,
    val vehicleMake: String,
    val vehicleModel: String,
    val vehicleColor: String,
    val vehiclePlate: String,
    val vehicleYear: Int? = null,
    val vehicleClass: String,
)

@Serializable data class OfferRider(val name: String? = null, val rating: Double? = null)

/** A ride the dispatcher is offering to this driver; they have [expiresInSeconds] to answer */
@Serializable
data class Offer(
    val rideId: String,
    val expiresAt: String? = null,
    val expiresInSeconds: Int = 15,
    val distanceToPickupM: Int = 0,
    val pickup: PlaceDto,
    val dropoff: PlaceDto,
    val distanceM: Int,
    val durationS: Int,
    val fare: Int,
    val currency: String,
    /** Platform's share and what the driver keeps (fare minus commission) */
    val commission: Int? = null,
    val driverEarnings: Int? = null,
    val paymentMethod: String = "cash",
    val vehicleClass: String = "",
    val rider: OfferRider = OfferRider(),
)

@Serializable data class OfferEnvelope(val offer: Offer? = null)
@Serializable data class OfferRevoked(val rideId: String, val reason: String = "")
@Serializable data class OnlineState(val online: Boolean)
@Serializable data class LocationUpdate(val lat: Double, val lng: Double, val heading: Double? = null, val speed: Double? = null)
@Serializable data class DriverCancelRequest(val reason: String? = null, val riderNoShow: Boolean? = null)

@Serializable
data class Earnings(
    val rides: Int = 0,
    val gross: Int = 0,
    val commission: Int = 0,
    val net: Int = 0,
    val cashCollected: Int = 0,
)
