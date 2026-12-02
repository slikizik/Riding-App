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
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.data.Offer
import bw.ridingapp.core.data.PlaceDto
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.ui.auth.ErrorText
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.core.ui.map.MapController
import bw.ridingapp.core.ui.map.MapMarker
import bw.ridingapp.core.ui.map.RideMap
import bw.ridingapp.core.ui.theme.ThemePickerDialog
import bw.ridingapp.core.ui.theme.toHex
import bw.ridingapp.core.util.Format
import bw.ridingapp.core.util.LatLng
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import bw.ridingapp.core.ui.theme.Ride as Theme

@Composable
fun DriverHomeScreen(vm: DriverHomeViewModel, onOpenEarnings: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val map = remember { MapController() }
    val density = LocalDensity.current
    val colors = Theme.colors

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
            if (s.online || s.ride != null) add(MapMarker("me", it, colors.accent.toHex(), car = true, bearing = s.myBearing))
            else add(MapMarker("me", it, colors.ink.toHex(), 11f))
        }
        val pickup = ride?.pickup ?: offer?.pickup
        val dropoff = ride?.dropoff ?: offer?.dropoff
        pickup?.let { add(MapMarker("pickup", LatLng(it.lat, it.lng), colors.ink.toHex())) }
        dropoff?.let { add(MapMarker("dropoff", LatLng(it.lat, it.lng), colors.accent.toHex())) }
    }

    val maxPanelHeight = (LocalConfiguration.current.screenHeightDp * 0.66f).dp
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (MapConfig.enabled) {
                    RideMap(controller = map, markers = markers, onCameraIdle = {}, modifier = Modifier.fillMaxSize(), route = s.route)
                } else {
                    Box(Modifier.fillMaxSize().background(colors.surfaceAlt))
                }
                Row(
                    Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccountMenu(vm.userName, vm.userPhone, onOpenEarnings, vm::signOut)
                    StatusPill(s.online)
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 14.dp,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier.offset(y = (-20).dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = maxPanelHeight).verticalScroll(rememberScrollState())
                        .navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 0.dp).animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    s.notice?.let { Notice(it, vm::dismissNotice) }
                    if (s.restoring) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else when (s.stage) {
                        DriverStage.OFFLINE -> OfflinePanel(s, permissionDenied, ::requestOnline)
                        DriverStage.WAITING -> WaitingPanel(s, vm)
                        DriverStage.OFFER -> WaitingPanel(s, vm) // shown full screen below
                        DriverStage.ON_TRIP -> TripPanel(s, vm)
                        DriverStage.FINISHED -> FinishedPanel(s.finished!!, s.loading, vm)
                    }
                    if (s.stage != DriverStage.OFFER) ErrorText(s.error)
                    Spacer(Modifier.height(4.dp))
                }
            }
        }

        // A ride request takes the whole screen: nothing else matters for those 15 seconds
        if (s.stage == DriverStage.OFFER) OfferScreen(s.offer!!, s.offerSecondsLeft, s.loading, s.error, vm)
    }
}

private fun hasLocationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
private fun StatusPill(online: Boolean) {
    val colors = Theme.colors
    Surface(
        shape = RoundedCornerShape(50),
        color = if (online) colors.accent else MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (online) colors.onAccent else colors.muted))
            Text(if (online) "Online" else "Offline", style = MaterialTheme.typography.titleSmall, color = if (online) colors.onAccent else colors.ink)
        }
    }
}

@Composable
private fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp), onClick = onDismiss) {
        Text(text, Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** Today's money at a glance */
@Composable
private fun TodayCard(s: DriverState) {
    val t = s.today ?: return
    val colors = Theme.colors
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Today", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                Text(Format.money(t.net), style = MaterialTheme.typography.headlineMedium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${t.rides} trip${if (t.rides == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                Text("Fares ${Format.money(t.gross)}", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
        }
    }
}

@Composable
private fun BigButton(text: String, loading: Boolean, enabled: Boolean = true, height: Int = 64, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().height(height.dp),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        else Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = if (height >= 72) 22.sp else 19.sp))
    }
}

@Composable
private fun OfflinePanel(s: DriverState, permissionDenied: Boolean, onGoOnline: () -> Unit) {
    Text("You're offline", style = MaterialTheme.typography.headlineSmall)
    TodayCard(s)
    if (permissionDenied) {
        Text(
            "Location is needed to receive rides. Allow it in your phone's Settings → Apps → Riding Driver → Permissions.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
        )
    }
    BigButton("Go online", s.loading, onClick = onGoOnline)
}

@Composable
private fun WaitingPanel(s: DriverState, vm: DriverHomeViewModel) {
    Text("Looking for rides near you…", style = MaterialTheme.typography.headlineSmall)
    LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
    TodayCard(s)
    OutlinedButton(
        onClick = vm::goOffline,
        enabled = !s.loading,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) { Text("Go offline", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface) }
}

/** Rough minutes to drive a straight-line distance in town */
private fun minutesFor(meters: Int) = maxOf(1, ((meters * 1.35) / (25_000.0 / 60)).roundToInt())

/** Full-screen ride request: what you earn, how far, where to, with a countdown */
@Composable
private fun OfferScreen(offer: Offer, secondsLeft: Int, loading: Boolean, error: String?, vm: DriverHomeViewModel) {
    val colors = Theme.colors
    val earnings = offer.driverEarnings ?: offer.fare
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("New ride request", style = MaterialTheme.typography.titleSmall, color = colors.muted)
                    Text("${offer.vehicleClass.replaceFirstChar { it.uppercase() }} · Cash", style = MaterialTheme.typography.headlineSmall)
                }
                CountdownRing(secondsLeft, offer.expiresInSeconds.coerceAtLeast(1))
            }

            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("You earn", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Text(Format.money(earnings, offer.currency), style = MaterialTheme.typography.displaySmall.copy(fontSize = 48.sp, lineHeight = 52.sp))
                    Text(
                        "Rider pays ${Format.money(offer.fare, offer.currency)} cash" +
                            (offer.commission?.let { " · commission ${Format.money(it, offer.currency)}" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, color = colors.muted,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InfoTile("To pickup", "${minutesFor(offer.distanceToPickupM)} min", Format.distance(offer.distanceToPickupM), Modifier.weight(1f))
                InfoTile("Trip", Format.duration(offer.durationS), Format.distance(offer.distanceM), Modifier.weight(1f))
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                PlaceLine(square = false, text = offer.pickup.address ?: "Pickup point")
                PlaceLine(square = true, text = offer.dropoff.address ?: "Drop-off point")
                PersonLine(offer.rider.name, offer.rider.rating)
            }

            ErrorText(error)
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = vm::decline,
                enabled = !loading,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Not this one", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface) }
            BigButton("Accept ride", loading, height = 76, onClick = vm::accept)
        }
    }
}

@Composable
private fun CountdownRing(secondsLeft: Int, total: Int) {
    val colors = Theme.colors
    val accent = colors.accent
    val track = colors.line
    Box(Modifier.size(76.dp).semantics { contentDescription = "$secondsLeft seconds left" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(76.dp)) {
            val stroke = 7.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
            drawArc(
                accent, -90f, 360f * (secondsLeft.toFloat() / total).coerceIn(0f, 1f), false,
                topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Text("$secondsLeft", style = MaterialTheme.typography.headlineSmall, color = if (secondsLeft <= 5) MaterialTheme.colorScheme.error else colors.ink)
    }
}

@Composable
private fun InfoTile(label: String, value: String, detail: String, modifier: Modifier) {
    val colors = Theme.colors
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.muted)
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.muted)
        }
    }
}

@Composable
private fun PlaceLine(square: Boolean, text: String) {
    val colors = Theme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(11.dp).clip(if (square) RoundedCornerShape(2.dp) else CircleShape).background(if (square) colors.accent else colors.ink))
        Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PersonLine(name: String?, rating: Double?, phone: String? = null) {
    val context = LocalContext.current
    val colors = Theme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(colors.surfaceAlt), contentAlignment = Alignment.Center) {
            Text((name ?: "R").take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = colors.ink)
        }
        Spacer(Modifier.width(12.dp))
        Text(name ?: "Rider", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Filled.Star, null, tint = Color(0xFFF5A623), modifier = Modifier.size(16.dp))
        Text(Format.rating(rating), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        phone?.let {
            FilledTonalIconButton(
                onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it"))) },
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.size(48.dp),
            ) { Icon(Icons.Filled.Call, contentDescription = "Call rider", tint = MaterialTheme.colorScheme.onPrimaryContainer) }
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
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) { Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun TripPanel(s: DriverState, vm: DriverHomeViewModel) {
    val ride = s.ride!!
    val context = LocalContext.current
    val rider = ride.rider
    val colors = Theme.colors
    var confirmDrop by remember { mutableStateOf(false) }
    var confirmComplete by remember { mutableStateOf(false) }

    @Composable
    fun riderCard() = Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
        Box(Modifier.fillMaxWidth().padding(14.dp)) { PersonLine(rider?.name, rider?.rating, rider?.phone) }
    }

    when (ride.status) {
        RideStatus.DRIVER_ASSIGNED -> {
            Text("Pick up ${rider?.name ?: "your rider"}", style = MaterialTheme.typography.headlineSmall)
            PlaceLine(square = false, text = ride.pickup.address ?: "Pickup point")
            riderCard()
            SecondaryButton("Navigate to pickup") { navigate(context, ride.pickup) }
            BigButton("I've arrived", s.loading, onClick = vm::arrived)
            TextButton(onClick = { confirmDrop = true }, modifier = Modifier.fillMaxWidth()) {
                Text("I can't make it", color = MaterialTheme.colorScheme.error)
            }
        }
        RideStatus.DRIVER_ARRIVED -> {
            Text("Waiting for ${rider?.name ?: "your rider"}", style = MaterialTheme.typography.headlineSmall)
            PlaceLine(square = false, text = ride.pickup.address ?: "Pickup point")
            riderCard()
            BigButton("Start trip", s.loading, onClick = vm::startTrip)
            NoShowButton(s, vm)
        }
        else -> {
            Text("Drop off at ${ride.dropoff.address ?: "the destination"}", style = MaterialTheme.typography.headlineSmall)
            Text(
                "${Format.money(ride.fare, ride.currency)} cash · ${Format.distance(ride.distanceM)}",
                style = MaterialTheme.typography.bodyLarge, color = colors.muted,
            )
            riderCard()
            SecondaryButton("Navigate to drop-off") { navigate(context, ride.dropoff) }
            BigButton("Complete trip", s.loading, onClick = { confirmComplete = true })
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
    val colors = Theme.colors
    var stars by remember { mutableStateOf(0) }
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Trip complete", style = MaterialTheme.typography.labelMedium, color = colors.muted)
            Text("Collect ${Format.money(ride.fare, ride.currency)} in cash", style = MaterialTheme.typography.headlineSmall)
        }
    }
    Text("How was ${ride.rider?.name ?: "your rider"}?", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
        (1..5).forEach { i ->
            Icon(
                Icons.Filled.Star,
                contentDescription = "$i stars",
                tint = if (i <= stars) colors.accent else colors.line,
                modifier = Modifier.size(52.dp).clip(CircleShape).clickable { stars = i }.padding(4.dp),
            )
        }
    }
    BigButton("Done", loading, onClick = { if (stars > 0) vm.rateRider(stars) else vm.finishDone() })
}

@Composable
private fun AccountMenu(name: String?, phone: String?, onOpenEarnings: () -> Unit, onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showThemes by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { open = true }, shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp, modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = Theme.colors.ink) }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(name ?: "Driver", style = MaterialTheme.typography.titleSmall)
                        phone?.let { Text(Format.phone(it), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                leadingIcon = { Icon(Icons.Filled.Person, null) },
                onClick = {},
                enabled = false,
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Earnings and trips") }, onClick = { open = false; onOpenEarnings() })
            DropdownMenuItem(text = { Text("Colour theme") }, onClick = { open = false; showThemes = true })
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; confirmSignOut = true })
        }
    }
    if (showThemes) ThemePickerDialog(onDismiss = { showThemes = false })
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
