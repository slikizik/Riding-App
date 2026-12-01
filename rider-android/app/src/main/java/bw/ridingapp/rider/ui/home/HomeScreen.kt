package bw.ridingapp.rider.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.rider.data.Ride
import bw.ridingapp.rider.data.RideOption
import bw.ridingapp.rider.data.RideStatus
import bw.ridingapp.rider.ui.auth.ErrorText
import bw.ridingapp.rider.ui.auth.PrimaryButton
import bw.ridingapp.rider.util.Format
import bw.ridingapp.rider.util.Place
import bw.ridingapp.rider.util.Places
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(vm: HomeViewModel, onOpenHistory: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val camera = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(Places.GABORONE, 14f) }
    var mapLoaded by remember { mutableStateOf(false) }
    var hasLocation by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAppResumed() }

    val places = remember { (context.applicationContext as bw.ridingapp.rider.RiderApp).container.places }
    suspend fun centerOnMe() {
        val me = places.currentLocation() ?: return
        vm.onMyLocation(me)
        // The map may not be ready yet; the camera effect below moves it once it is
        vm.moveCamera(me)
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        hasLocation = granted.values.any { it }
        if (hasLocation) scope.launch { centerOnMe() }
    }
    LaunchedEffect(Unit) {
        if (hasLocation) centerOnMe()
        else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // The pin in the middle of the map picks the pickup point
    LaunchedEffect(camera.isMoving, s.stage, mapLoaded) {
        if (bw.ridingapp.rider.BuildConfig.MAPS_ENABLED && mapLoaded && !camera.isMoving && s.stage == Stage.PLAN) {
            vm.onMapCenter(camera.position.target)
        }
    }

    // Show the whole trip (or driver + pickup) once we know both ends
    val focus: List<LatLng> = when (s.stage) {
        Stage.CHOOSE -> listOfNotNull(s.pickup?.latLng, s.dropoff?.latLng)
        Stage.ON_RIDE -> {
            val r = s.ride!!
            val target = if (r.status == RideStatus.IN_PROGRESS) r.dropoff else r.pickup
            listOfNotNull(s.driverLocation, LatLng(target.lat, target.lng))
        }
        else -> emptyList()
    }
    LaunchedEffect(focus, mapLoaded) {
        if (!mapLoaded || focus.isEmpty()) return@LaunchedEffect
        val update = if (focus.size == 1) CameraUpdateFactory.newLatLngZoom(focus[0], 16f)
        else CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().apply { focus.forEach(::include) }.build(), 160)
        runCatching { camera.animate(update, 600) }
    }

    // Jump to a pickup the rider searched for
    LaunchedEffect(s.moveCameraTo, mapLoaded) {
        val target = s.moveCameraTo ?: return@LaunchedEffect
        if (!bw.ridingapp.rider.BuildConfig.MAPS_ENABLED) return@LaunchedEffect vm.cameraMoved()
        if (!mapLoaded) return@LaunchedEffect
        runCatching { camera.animate(CameraUpdateFactory.newLatLngZoom(target, 16f), 500) }
        vm.cameraMoved()
    }

    BackHandler(enabled = s.searchOpen) { vm.closeSearch() }
    BackHandler(enabled = !s.searchOpen && s.stage == Stage.CHOOSE) { vm.clearDropoff() }

    val maxPanelHeight = (LocalConfiguration.current.screenHeightDp * 0.62f).dp
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!bw.ridingapp.rider.BuildConfig.MAPS_ENABLED) {
                NoMap(s)
            } else GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = camera,
                properties = MapProperties(isMyLocationEnabled = hasLocation),
                uiSettings = MapUiSettings(zoomControlsEnabled = false, myLocationButtonEnabled = false, mapToolbarEnabled = false),
                onMapLoaded = { mapLoaded = true },
            ) {
                val ride = s.ride
                val pickup = ride?.pickup?.let { LatLng(it.lat, it.lng) } ?: s.pickup?.latLng.takeIf { s.stage != Stage.PLAN }
                val dropoff = ride?.dropoff?.let { LatLng(it.lat, it.lng) } ?: s.dropoff?.latLng
                pickup?.let { Marker(state = remember(it) { MarkerState(it) }, title = "Pickup", icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN)) }
                dropoff?.let { Marker(state = remember(it) { MarkerState(it) }, title = "Drop-off") }
                s.driverLocation?.let {
                    Marker(state = remember(it) { MarkerState(it) }, title = "Your driver", icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
                }
            }

            if (s.stage == Stage.PLAN && bw.ridingapp.rider.BuildConfig.MAPS_ENABLED) {
                // Pin's tip sits on the map centre
                Icon(
                    Icons.Filled.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.Center).size(48.dp).offset(y = (-24).dp),
                )
            }

            Row(Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AccountMenu(vm.userName, vm.userPhone, onOpenHistory, vm::signOut)
                if (s.stage == Stage.PLAN && hasLocation && bw.ridingapp.rider.BuildConfig.MAPS_ENABLED) {
                    SmallFloatingActionButton(onClick = { scope.launch { centerOnMe() } }, containerColor = MaterialTheme.colorScheme.surface) {
                        Icon(Icons.Filled.LocationOn, contentDescription = "My location")
                    }
                }
            }
        }

        Surface(shadowElevation = 12.dp, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), modifier = Modifier.offset(y = (-16).dp)) {
            Column(
                // Keeps some map visible and lets long panels scroll on small screens
                Modifier.fillMaxWidth().heightIn(max = maxPanelHeight).verticalScroll(rememberScrollState())
                    .navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (s.restoring) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else when (s.stage) {
                    Stage.PLAN -> PlanPanel(s, vm)
                    Stage.CHOOSE -> ChoosePanel(s, vm)
                    Stage.ON_RIDE -> OnRidePanel(s, vm)
                    Stage.FINISHED -> FinishedPanel(s.ride!!, s.loading, vm)
                }
                if (s.stage != Stage.CHOOSE) ErrorText(s.error)
            }
        }
    }

    if (s.searchOpen) SearchOverlay(s, vm)
}

@Composable
private fun AccountMenu(name: String?, phone: String?, onOpenHistory: () -> Unit, onSignOut: () -> Unit) {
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
                        Text(name ?: "Your account", fontWeight = FontWeight.SemiBold)
                        phone?.let { Text(Format.phone(it), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                leadingIcon = { Icon(Icons.Filled.Person, null) },
                onClick = {},
                enabled = false,
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Your rides") }, onClick = { open = false; onOpenHistory() })
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; confirmSignOut = true })
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlanPanel(s: HomeState, vm: HomeViewModel) {
    Text(
        if (bw.ridingapp.rider.BuildConfig.MAPS_ENABLED) "Move the map or tap below to set your pickup" else "Tap below to change your pickup",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.openSearch(SearchTarget.PICKUP) }.padding(vertical = 6.dp)) {
        PlaceRow(
            Icons.Filled.LocationOn, MaterialTheme.colorScheme.secondary,
            when {
                s.pickupResolving -> "Finding address…"
                s.pickup != null -> s.pickup.name
                else -> "Set pickup point"
            },
        )
    }
    Surface(
        onClick = vm::openSearch,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null)
            Spacer(Modifier.width(12.dp))
            Text("Where to?", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun PlaceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String, detail: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun ChoosePanel(s: HomeState, vm: HomeViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = vm::clearDropoff) { Icon(Icons.Filled.ArrowBack, contentDescription = "Change destination") }
        Column(Modifier.weight(1f)) {
            Text(s.pickup?.name ?: "Pickup", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("→ ${s.dropoff?.name}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val est = s.estimate
    when {
        est == null && s.error != null -> {
            ErrorText(s.error)
            OutlinedButton(onClick = vm::loadEstimate, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
        }
        est == null -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> {
            Text(
                "${Format.distance(est.distanceM)} · about ${Format.duration(est.durationS)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            est.options.forEach { opt ->
                OptionRow(opt, est.currency, selected = opt.vehicleClass == s.selectedClass) { vm.selectClass(opt.vehicleClass) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Payment", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("Cash", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            ErrorText(s.error)
            val chosen = est.options.firstOrNull { it.vehicleClass == s.selectedClass }
            PrimaryButton(
                text = chosen?.let { "Request ${it.displayName} · ${Format.money(it.fare, est.currency)}" } ?: "Request",
                loading = s.loading,
                enabled = chosen != null,
                onClick = vm::requestRide,
            )
        }
    }
}

@Composable
private fun OptionRow(opt: RideOption, currency: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(opt.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "${opt.seats} seats" + if (opt.surgeMultiplier > 1.0) " · busy, prices are higher" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(Format.money(opt.fare, currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OnRidePanel(s: HomeState, vm: HomeViewModel) {
    val ride = s.ride!!
    val driver = ride.driver
    var confirmCancel by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val headline = when (ride.status) {
        RideStatus.SEARCHING -> "Finding you a driver…"
        RideStatus.DRIVER_ASSIGNED -> s.driverEtaMinutes?.let { "${driver?.name ?: "Your driver"} arrives in about $it min" }
            ?: "${driver?.name ?: "Your driver"} is on the way"
        RideStatus.DRIVER_ARRIVED -> "Your driver is waiting outside"
        else -> "On the way to ${ride.dropoff.address ?: "your destination"}"
    }
    Text(headline, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

    if (ride.status == RideStatus.SEARCHING) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("We're asking drivers near you. This usually takes under a minute.", style = MaterialTheme.typography.bodyMedium)
    }

    if (driver != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(driver.name ?: "Driver", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Filled.Star, null, tint = Color(0xFFF5A623), modifier = Modifier.size(16.dp))
                    Text(Format.rating(driver.rating), style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    Format.vehicle(driver.vehicle?.make, driver.vehicle?.model, driver.vehicle?.color),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            driver.phone?.let { phone ->
                FilledTonalIconButton(onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }) {
                    Icon(Icons.Filled.Call, contentDescription = "Call driver")
                }
            }
        }
        driver.vehicle?.plate?.let { plate ->
            Surface(shape = RoundedCornerShape(8.dp), border = BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)) {
                Text(plate, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${Format.money(ride.fare, ride.currency)} · Cash", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (ride.status in RideStatus.CANCELLABLE) {
            TextButton(onClick = { confirmCancel = true }, enabled = !s.loading) {
                Text("Cancel ride", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("Cancel this ride?") },
            text = { if (driver != null) Text("Your driver is already on the way.") },
            confirmButton = { TextButton(onClick = { confirmCancel = false; vm.cancelRide() }) { Text("Cancel ride") } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep ride") } },
        )
    }
}

@Composable
private fun ColumnScope.FinishedPanel(ride: Ride, loading: Boolean, vm: HomeViewModel) {
    when (ride.status) {
        RideStatus.COMPLETED -> {
            var stars by remember { mutableIntStateOf(0) }
            var comment by remember { mutableStateOf("") }
            Text("You've arrived", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Please pay ${Format.money(ride.fare, ride.currency)} in cash to your driver.", style = MaterialTheme.typography.bodyLarge)
            HorizontalDivider()
            Text("How was your ride with ${ride.driver?.name ?: "your driver"}?", style = MaterialTheme.typography.titleMedium)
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
            if (stars in 1..4) {
                OutlinedTextField(comment, { comment = it.take(500) }, label = { Text("What could be better? (optional)") }, modifier = Modifier.fillMaxWidth())
            }
            PrimaryButton("Submit", loading, enabled = stars > 0) { vm.rate(stars, comment) }
            TextButton(onClick = vm::finishRide, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Skip") }
        }
        RideStatus.NO_DRIVERS -> {
            Text("No drivers available", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("All drivers near you are busy. Please try again in a few minutes.", style = MaterialTheme.typography.bodyLarge)
            PrimaryButton("Try again", loading, onClick = vm::tryAgain)
            TextButton(onClick = vm::finishRide, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Not now") }
        }
        else -> {
            Text("Ride cancelled", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                when {
                    ride.cancelReason == "rider_no_show" -> "Your driver waited at the pickup point but couldn't find you."
                    ride.cancelledBy == "rider" -> "You cancelled this ride."
                    else -> "This ride was cancelled."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            PrimaryButton("OK", loading = false, onClick = vm::finishRide)
        }
    }
}

@Composable
private fun SearchOverlay(s: HomeState, vm: HomeViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::closeSearch) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
                TextField(
                    value = s.query,
                    onValueChange = vm::onQuery,
                    placeholder = { Text(if (s.searchTarget == SearchTarget.PICKUP) "Pickup point, e.g. Main Mall" else "Where to? e.g. Game City") },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
            }
            if (s.searchLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                if (s.searchTarget == SearchTarget.PICKUP && s.myLocation != null && s.query.isBlank()) {
                    item { ResultRow(Place(s.myLocation, "Current location")) { vm.chooseResult(Place(s.myLocation, "Current location")) } }
                }
                items(s.results) { place -> ResultRow(place) { vm.chooseResult(place) } }
                if (!s.searchLoading && s.query.length >= 3 && s.results.isEmpty()) {
                    item {
                        Text(
                            "No places found. Try a landmark, mall or street name.",
                            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(place: Place, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(place.name, style = MaterialTheme.typography.bodyLarge)
            place.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Shown instead of the map when the build has no Maps API key */
@Composable
private fun NoMap(s: HomeState) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(8.dp))
            val driver = s.driverLocation
            val pickup = s.ride?.pickup
            Text(
                when {
                    driver != null && pickup != null && s.ride.status == RideStatus.DRIVER_ASSIGNED ->
                        "Driver is ${Format.distance(haversine(driver, LatLng(pickup.lat, pickup.lng)).toInt())} away"
                    else -> "Map not available in this test version"
                },
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
