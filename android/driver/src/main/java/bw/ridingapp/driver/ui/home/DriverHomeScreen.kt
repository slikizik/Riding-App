package bw.ridingapp.driver.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.data.Offer
import bw.ridingapp.core.data.PlaceDto
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.ui.auth.ErrorText
import bw.ridingapp.core.ui.auth.PrimaryButton
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.core.ui.map.MapController
import bw.ridingapp.core.ui.map.MapMarker
import bw.ridingapp.core.ui.map.RideMap
import bw.ridingapp.core.util.Format
import bw.ridingapp.core.util.LatLng
import kotlinx.coroutines.delay

private val Online = Color(0xFF2E7D5B)

@Composable
fun DriverHomeScreen(vm: DriverHomeViewModel, onOpenEarnings: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val map = remember { MapController() }
    val density = LocalDensity.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAppResumed() }

    // Keep the screen on while a request is showing or a trip is under way
    val view = LocalView.current
    DisposableEffect(s.stage) {
        view.keepScreenOn = s.stage == DriverStage.OFFER || s.stage == DriverStage.ON_TRIP
        onDispose { view.keepScreenOn = false }
    }

    var permissionDenied by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val location = result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        permissionDenied = !location
        if (location) vm.goOnline()
    }
    fun requestOnline() {
        if (hasLocationPermission(context)) {
            vm.goOnline()
            // Ask for notifications too, so ride requests can alert in the background
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION))
            }
        } else {
            val asks = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissions.launch(asks.toTypedArray())
        }
    }

    // What the map should show
    val ride = s.ride
    val offer = s.offer
    val target: PlaceDto? = when {
        ride != null -> if (ride.status == RideStatus.IN_PROGRESS) ride.dropoff else ride.pickup
        offer != null -> offer.pickup
        else -> null
    }
    val focus = listOfNotNull(s.myLocation, target?.let { LatLng(it.lat, it.lng) })
    LaunchedEffect(focus, map.ready) {
        if (map.ready && focus.isNotEmpty()) map.fit(focus, with(density) { 72.dp.roundToPx() })
    }
    val markers = buildList {
        s.myLocation?.let {
            // A car while working, a dot while offline
            if (s.online || s.ride != null) add(MapMarker("me", it, "#0B5FA5", car = true, bearing = s.myBearing))
            else add(MapMarker("me", it, "#0B5FA5", 11f))
        }
        val pickup = ride?.pickup ?: offer?.pickup
        val dropoff = ride?.dropoff ?: offer?.dropoff
        pickup?.let { add(MapMarker("pickup", LatLng(it.lat, it.lng), "#2E7D5B")) }
        dropoff?.let { add(MapMarker("dropoff", LatLng(it.lat, it.lng), "#1B1B1F")) }
    }

    val maxPanelHeight = (LocalConfiguration.current.screenHeightDp * 0.66f).dp
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (MapConfig.enabled) {
                RideMap(controller = map, markers = markers, onCameraIdle = {}, modifier = Modifier.fillMaxSize(), route = s.route)
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
            }
            Row(
                Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AccountMenu(vm.userName, vm.userPhone, onOpenEarnings, vm::signOut)
                StatusPill(s.online)
            }
        }

        Surface(shadowElevation = 12.dp, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), modifier = Modifier.offset(y = (-16).dp)) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = maxPanelHeight).verticalScroll(rememberScrollState())
                    .navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                s.notice?.let { Notice(it, vm::dismissNotice) }
                if (s.restoring) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else when (s.stage) {
                    DriverStage.OFFLINE -> OfflinePanel(s, permissionDenied, ::requestOnline)
                    DriverStage.WAITING -> WaitingPanel(s, vm)
                    DriverStage.OFFER -> OfferPanel(s.offer!!, s.offerSecondsLeft, s.loading, vm)
                    DriverStage.ON_TRIP -> TripPanel(s, vm)
                    DriverStage.FINISHED -> FinishedPanel(s.finished!!, s.loading, vm)
                }
                ErrorText(s.error)
            }
        }
    }
}

private fun hasLocationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
private fun StatusPill(online: Boolean) {
    Surface(shape = RoundedCornerShape(50), color = if (online) Online else MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
        Text(
            if (online) "Online" else "Offline",
            color = if (online) Color.White else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp), onClick = onDismiss) {
        Text(text, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TodayLine(s: DriverState) {
    val t = s.today ?: return
    Text(
        "Today: ${Format.money(t.net)} earned · ${t.rides} trip${if (t.rides == 1) "" else "s"}",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun OfflinePanel(s: DriverState, permissionDenied: Boolean, onGoOnline: () -> Unit) {
    Text("You're offline", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    TodayLine(s)
    if (permissionDenied) {
        Text(
            "Location is needed to receive rides. Allow it in your phone's Settings → Apps → Riding Driver → Permissions.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
        )
    }
    Button(
        onClick = onGoOnline,
        enabled = !s.loading,
        colors = ButtonDefaults.buttonColors(containerColor = Online),
        modifier = Modifier.fillMaxWidth().height(58.dp),
    ) {
        if (s.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
        else Text("Go online", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun WaitingPanel(s: DriverState, vm: DriverHomeViewModel) {
    Text("Looking for rides near you…", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Online)
    TodayLine(s)
    OutlinedButton(onClick = vm::goOffline, enabled = !s.loading, modifier = Modifier.fillMaxWidth()) { Text("Go offline") }
}

@Composable
private fun OfferPanel(offer: Offer, secondsLeft: Int, loading: Boolean, vm: DriverHomeViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("New ride request", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("${secondsLeft}s", style = MaterialTheme.typography.titleLarge, color = if (secondsLeft <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
    LinearProgressIndicator(
        progress = { (secondsLeft.toFloat() / offer.expiresInSeconds.coerceAtLeast(1)).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
    )
    Text("${Format.money(offer.fare, offer.currency)} · Cash", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Text(
        "Pickup ${Format.distance(offer.distanceToPickupM)} away · Trip ${Format.distance(offer.distanceM)}, about ${Format.duration(offer.durationS)}",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PlaceLine(Icons.Filled.LocationOn, Online, offer.pickup.address ?: "Pickup point")
    PlaceLine(Icons.Filled.Place, MaterialTheme.colorScheme.onSurface, offer.dropoff.address ?: "Drop-off point")
    RiderLine(offer.rider.name, offer.rider.rating)
    Button(
        onClick = vm::accept,
        enabled = !loading,
        colors = ButtonDefaults.buttonColors(containerColor = Online),
        modifier = Modifier.fillMaxWidth().height(58.dp),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
        else Text("Accept", style = MaterialTheme.typography.titleMedium)
    }
    TextButton(onClick = vm::decline, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Decline") }
}

@Composable
private fun PlaceLine(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RiderLine(name: String?, rating: Double?, phone: String? = null) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Text(name ?: "Rider", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Filled.Star, null, tint = Color(0xFFF5A623), modifier = Modifier.size(16.dp))
        Text(Format.rating(rating), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        phone?.let {
            FilledTonalIconButton(onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it"))) }) {
                Icon(Icons.Filled.Call, contentDescription = "Call rider")
            }
        }
    }
}

/** Opens Google Maps (or any maps app) with directions to a place */
private fun navigate(context: Context, place: PlaceDto) {
    val google = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${place.lat},${place.lng}"))
    val any = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${place.lat},${place.lng}?q=${place.lat},${place.lng}(${Uri.encode(place.address ?: "Destination")})"))
    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${place.lat},${place.lng}"))
    for (intent in listOf(google, any, web)) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

@Composable
private fun TripPanel(s: DriverState, vm: DriverHomeViewModel) {
    val ride = s.ride!!
    val context = LocalContext.current
    val rider = ride.rider
    var confirmDrop by remember { mutableStateOf(false) }
    var confirmComplete by remember { mutableStateOf(false) }

    when (ride.status) {
        RideStatus.DRIVER_ASSIGNED -> {
            Text("Pick up ${rider?.name ?: "your rider"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            PlaceLine(Icons.Filled.LocationOn, Online, ride.pickup.address ?: "Pickup point")
            RiderLine(rider?.name, rider?.rating, rider?.phone)
            OutlinedButton(onClick = { navigate(context, ride.pickup) }, modifier = Modifier.fillMaxWidth()) { Text("Navigate to pickup") }
            PrimaryButton("I've arrived", s.loading, onClick = vm::arrived)
            TextButton(onClick = { confirmDrop = true }, modifier = Modifier.fillMaxWidth()) {
                Text("I can't make it", color = MaterialTheme.colorScheme.error)
            }
        }
        RideStatus.DRIVER_ARRIVED -> {
            Text("Waiting for ${rider?.name ?: "your rider"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            PlaceLine(Icons.Filled.LocationOn, Online, ride.pickup.address ?: "Pickup point")
            RiderLine(rider?.name, rider?.rating, rider?.phone)
            PrimaryButton("Start trip", s.loading, onClick = vm::startTrip)
            NoShowButton(s, vm)
        }
        else -> {
            Text("Drop off at ${ride.dropoff.address ?: "the destination"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "${Format.money(ride.fare, ride.currency)} · Cash · ${Format.distance(ride.distanceM)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            RiderLine(rider?.name, rider?.rating, rider?.phone)
            OutlinedButton(onClick = { navigate(context, ride.dropoff) }, modifier = Modifier.fillMaxWidth()) { Text("Navigate to drop-off") }
            PrimaryButton("Complete trip", s.loading, onClick = { confirmComplete = true })
        }
    }

    if (confirmDrop) {
        AlertDialog(
            onDismissRequest = { confirmDrop = false },
            title = { Text("Cancel this trip?") },
            text = { Text("The rider will be matched with another driver. Cancelling often can affect your account.") },
            confirmButton = { TextButton(onClick = { confirmDrop = false; vm.dropTrip("driver_unavailable") }) { Text("Cancel trip") } },
            dismissButton = { TextButton(onClick = { confirmDrop = false }) { Text("Keep trip") } },
        )
    }
    if (confirmComplete) {
        AlertDialog(
            onDismissRequest = { confirmComplete = false },
            title = { Text("End the trip?") },
            text = { Text("Only end the trip when the rider has reached their destination.") },
            confirmButton = { TextButton(onClick = { confirmComplete = false; vm.completeTrip() }) { Text("Complete trip") } },
            dismissButton = { TextButton(onClick = { confirmComplete = false }) { Text("Not yet") } },
        )
    }
}

@Composable
private fun NoShowButton(s: DriverState, vm: DriverHomeViewModel) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    val waitLeft = s.noShowAvailableIn(now) ?: return
    var confirm by remember { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, enabled = waitLeft == 0L && !s.loading, modifier = Modifier.fillMaxWidth()) {
        Text(
            if (waitLeft == 0L) "Rider didn't show up"
            else "Rider didn't show up (in ${waitLeft / 60}:${(waitLeft % 60).toString().padStart(2, '0')})",
            color = if (waitLeft == 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Rider didn't show up?") },
            text = { Text("The trip will be cancelled. Try calling the rider first.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.riderNoShow() }) { Text("Cancel trip") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep waiting") } },
        )
    }
}

@Composable
private fun ColumnScope.FinishedPanel(ride: Ride, loading: Boolean, vm: DriverHomeViewModel) {
    var stars by remember { mutableStateOf(0) }
    Text("Collect ${Format.money(ride.fare, ride.currency)} in cash", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Text("Trip complete. Thanks for driving!", style = MaterialTheme.typography.bodyLarge)
    HorizontalDivider()
    Text("How was ${ride.rider?.name ?: "your rider"}?", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        (1..5).forEach { i ->
            Icon(
                Icons.Filled.Star,
                contentDescription = "$i stars",
                tint = if (i <= stars) Color(0xFFF5A623) else MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable { stars = i }.padding(4.dp),
            )
        }
    }
    PrimaryButton("Done", loading, onClick = { if (stars > 0) vm.rateRider(stars) else vm.finishDone() })
}

@Composable
private fun AccountMenu(name: String?, phone: String?, onOpenEarnings: () -> Unit, onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    Box {
        SmallFloatingActionButton(onClick = { open = true }, containerColor = MaterialTheme.colorScheme.surface) {
            Icon(Icons.Filled.Menu, contentDescription = "Menu")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(name ?: "Driver", fontWeight = FontWeight.SemiBold)
                        phone?.let { Text(Format.phone(it), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                leadingIcon = { Icon(Icons.Filled.Person, null) },
                onClick = {},
                enabled = false,
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Earnings and trips") }, onClick = { open = false; onOpenEarnings() })
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; confirmSignOut = true })
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("You'll go offline and stop receiving ride requests.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
