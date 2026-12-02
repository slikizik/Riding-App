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
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideOption
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.ui.auth.ErrorText
import bw.ridingapp.core.ui.auth.PrimaryButton
import bw.ridingapp.core.ui.auth.fieldColors
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.core.ui.map.MapController
import bw.ridingapp.core.ui.map.MapMarker
import bw.ridingapp.core.ui.map.RideMap
import bw.ridingapp.core.ui.theme.ThemePickerDialog
import bw.ridingapp.core.ui.theme.toHex
import bw.ridingapp.core.util.Format
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.core.util.Place
import kotlinx.coroutines.launch
import bw.ridingapp.core.ui.theme.Ride as Theme

@Composable
fun HomeScreen(vm: HomeViewModel, onOpenHistory: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val map = remember { MapController() }
    val mapOn = MapConfig.enabled
    val density = LocalDensity.current
    val colors = Theme.colors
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

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasLocation) scope.launch { centerOnMe() }
    }
    LaunchedEffect(Unit) {
        if (hasLocation) centerOnMe()
        // Location to find you; notifications so you hear when your driver arrives with the app closed
        val missing = buildList {
            if (!hasLocation) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // Show the whole trip (or driver + where they're heading) once we know both ends
    val focus: List<LatLng> = when (s.stage) {
        Stage.CHOOSE -> listOfNotNull(s.pickup?.latLng, s.dropoff?.latLng)
        Stage.ON_RIDE -> {
            val r = s.ride!!
            val target = if (r.status == RideStatus.IN_PROGRESS) r.dropoff else r.pickup
            listOfNotNull(s.driverLocation, LatLng(target.lat, target.lng))
        }
        else -> emptyList()
    }
    LaunchedEffect(focus, map.ready) {
        if (map.ready && focus.isNotEmpty()) map.fit(focus, with(density) { 72.dp.roundToPx() })
    }

    // Jump to the rider's position or a pickup they searched for
    LaunchedEffect(s.moveCameraTo, map.ready) {
        val target = s.moveCameraTo ?: return@LaunchedEffect
        if (!mapOn) return@LaunchedEffect vm.cameraMoved()
        if (!map.ready) return@LaunchedEffect
        map.moveTo(target)
        vm.cameraMoved()
    }

    val markers = buildList {
        val ride = s.ride
        val pickup = ride?.pickup?.let { LatLng(it.lat, it.lng) } ?: s.pickup?.latLng.takeIf { s.stage != Stage.PLAN }
        val dropoff = ride?.dropoff?.let { LatLng(it.lat, it.lng) } ?: s.dropoff?.latLng
        if (s.stage == Stage.PLAN) s.myLocation?.let { add(MapMarker("me", it, "#1E88E5", 6f)) }
        pickup?.let { add(MapMarker("pickup", it, colors.ink.toHex())) }
        dropoff?.let { add(MapMarker("dropoff", it, colors.accent.toHex())) }
        s.driverLocation?.let { add(MapMarker("driver", it, colors.accent.toHex(), car = true, bearing = s.driverBearing)) }
    }

    BackHandler(enabled = s.searchOpen) { vm.closeSearch() }
    BackHandler(enabled = !s.searchOpen && s.stage == Stage.CHOOSE) { vm.clearDropoff() }

    val maxPanelHeight = (LocalConfiguration.current.screenHeightDp * 0.64f).dp
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!mapOn) {
                NoMap(s)
            } else {
                RideMap(
                    controller = map,
                    markers = markers,
                    route = s.route,
                    // The pin in the middle of the map picks the pickup point
                    onCameraIdle = { center -> if (vm.state.value.stage == Stage.PLAN) vm.onMapCenter(center) },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (s.stage == Stage.PLAN && mapOn) {
                // Pin's tip sits on the map centre
                Icon(
                    Icons.Filled.LocationOn, contentDescription = null, tint = colors.ink,
                    modifier = Modifier.align(Alignment.Center).size(48.dp).offset(y = (-24).dp),
                )
            }

            Row(Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AccountMenu(vm.userName, vm.userPhone, onOpenHistory, vm::signOut)
                if (s.stage == Stage.PLAN && hasLocation && mapOn) {
                    RoundButton(Icons.Filled.LocationOn, "My location") { scope.launch { centerOnMe() } }
                }
            }
        }

        // The sheet: same warm background as the app, white cards inside
        Surface(
            color = MaterialTheme.colorScheme.background,
            shadowElevation = 14.dp,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            modifier = Modifier.offset(y = (-20).dp),
        ) {
            Column(
                // Keeps some map visible and lets long panels scroll on small screens
                Modifier.fillMaxWidth().heightIn(max = maxPanelHeight).verticalScroll(rememberScrollState())
                    .navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 0.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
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

/** Round white button floating on the map */
@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = Modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = label, tint = Theme.colors.ink) }
    }
}

@Composable
private fun AccountMenu(name: String?, phone: String?, onOpenHistory: () -> Unit, onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showThemes by remember { mutableStateOf(false) }
    Box {
        RoundButton(Icons.Filled.Menu, "Menu") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(name ?: "Your account", style = MaterialTheme.typography.titleSmall)
                        phone?.let { Text(Format.phone(it), style = MaterialTheme.typography.bodySmall) }
                    }
                },
                leadingIcon = { Icon(Icons.Filled.Person, null) },
                onClick = {},
                enabled = false,
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Your rides") }, onClick = { open = false; onOpenHistory() })
            DropdownMenuItem(text = { Text("Colour theme") }, onClick = { open = false; showThemes = true })
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; confirmSignOut = true })
        }
    }
    if (showThemes) ThemePickerDialog(onDismiss = { showThemes = false })
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

/** White card listing pickup and destination, with the actions for each */
@Composable
private fun RouteCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), content = content)
    }
}

@Composable
private fun RouteRow(
    square: Boolean,
    text: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = Theme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(11.dp).clip(if (square) RoundedCornerShape(2.dp) else CircleShape)
                .background(if (square) colors.accent else colors.ink),
        )
        Text(text, style = MaterialTheme.typography.titleSmall, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun PlanPanel(s: HomeState, vm: HomeViewModel) {
    Text("Where are you going?", style = MaterialTheme.typography.headlineSmall)
    RouteCard {
        RouteRow(
            square = false,
            text = when {
                s.pickupResolving -> "Finding address…"
                s.pickup != null -> s.pickup.name
                else -> "Set pickup point"
            },
            onClick = { vm.openSearch(SearchTarget.PICKUP) },
        ) { Text("Change", style = MaterialTheme.typography.labelMedium, color = Theme.colors.accent) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 23.dp))
        RouteRow(square = true, text = "Where to?", textColor = MaterialTheme.colorScheme.onSurfaceVariant, onClick = vm::openSearch) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Text(
        if (MapConfig.enabled) "Move the map to fine-tune your pickup point" else "Tap your pickup to change it",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
}

/** "P35" for whole amounts, "P35.50" otherwise, for the big price tiles */
private fun shortMoney(minor: Int, currency: String) =
    if (minor % 100 == 0 && currency == "BWP") "P${minor / 100}" else Format.money(minor, currency)

@Composable
private fun ChoosePanel(s: HomeState, vm: HomeViewModel) {
    val est = s.estimate
    RouteCard {
        RouteRow(square = false, text = s.pickup?.name ?: "Pickup", onClick = { vm.openSearch(SearchTarget.PICKUP) }) {
            Text("Change", style = MaterialTheme.typography.labelMedium, color = Theme.colors.accent)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 23.dp))
        RouteRow(square = true, text = s.dropoff?.name ?: "Destination") {
            est?.let { Text(Format.distance(it.distanceM), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onClick = vm::clearDropoff, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Change destination", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
    when {
        est == null && s.error != null -> {
            ErrorText(s.error)
            TextButton(onClick = vm::loadEstimate) { Text("Try again") }
        }
        est == null -> Box(Modifier.fillMaxWidth().height(130.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                est.options.forEach { opt ->
                    PriceTile(opt, est.currency, selected = opt.vehicleClass == s.selectedClass, modifier = Modifier.weight(1f)) { vm.selectClass(opt.vehicleClass) }
                }
            }
            if (est.options.any { it.surgeMultiplier > 1.0 }) {
                Text("Busy time: prices are a little higher right now", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val chosen = est.options.firstOrNull { it.vehicleClass == s.selectedClass }
            if (chosen != null) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(
                            "Fixed fare. You pay ${Format.money(chosen.fare, est.currency)} in cash, even if the trip takes longer.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            ErrorText(s.error)
            BigButton(
                text = chosen?.let { "Request ${it.displayName}" } ?: "Request",
                loading = s.loading,
                enabled = chosen != null,
                trailingArrow = true,
                onClick = vm::requestRide,
            )
        }
    }
}

@Composable
private fun PriceTile(opt: RideOption, currency: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Theme.colors
    val bg = if (selected) colors.ink else MaterialTheme.colorScheme.surface
    val main = if (selected) colors.ground else colors.ink
    val sub = if (selected) colors.ground.copy(alpha = 0.82f) else colors.muted
    Surface(
        onClick = onClick,
        color = bg,
        shape = RoundedCornerShape(18.dp),
        border = if (selected) null else BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (opt.seats > 4) "${opt.displayName} · ${opt.seats}" else opt.displayName,
                style = MaterialTheme.typography.labelMedium, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(shortMoney(opt.fare, currency), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 25.sp), color = main, maxLines = 1)
            Text(
                opt.etaMinutes?.let { "Car in $it min" } ?: "No cars nearby",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = sub, maxLines = 1,
            )
        }
    }
}

/** The big accent button at the bottom, within reach of the thumb */
@Composable
private fun BigButton(text: String, loading: Boolean, enabled: Boolean = true, trailingArrow: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().height(64.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 19.sp))
            if (trailingArrow) {
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Filled.ArrowForward, null)
            }
        }
    }
}

@Composable
private fun OnRidePanel(s: HomeState, vm: HomeViewModel) {
    val ride = s.ride!!
    val driver = ride.driver
    var confirmCancel by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val colors = Theme.colors

    val headline = when (ride.status) {
        RideStatus.SEARCHING -> "Finding you a driver…"
        RideStatus.DRIVER_ASSIGNED -> s.driverEtaMinutes?.let { "${driver?.name ?: "Your driver"} arrives in about $it min" }
            ?: "${driver?.name ?: "Your driver"} is on the way"
        RideStatus.DRIVER_ARRIVED -> "Your driver is waiting outside"
        else -> "On the way to ${ride.dropoff.address ?: "your destination"}"
    }
    Text(headline, style = MaterialTheme.typography.headlineSmall)

    if (ride.status == RideStatus.SEARCHING) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        Text("We're asking drivers near you. This usually takes under a minute.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
    }

    if (driver != null) {
        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceAlt), contentAlignment = Alignment.Center) {
                        Text((driver.name ?: "D").take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = colors.ink)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(driver.name ?: "Driver", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.Star, null, tint = Color(0xFFF5A623), modifier = Modifier.size(16.dp))
                            Text(Format.rating(driver.rating), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            Format.vehicle(driver.vehicle?.make, driver.vehicle?.model, driver.vehicle?.color),
                            style = MaterialTheme.typography.bodyMedium, color = colors.muted,
                        )
                    }
                    driver.phone?.let { phone ->
                        FilledTonalIconButton(
                            onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                            modifier = Modifier.size(48.dp),
                        ) { Icon(Icons.Filled.Call, contentDescription = "Call driver", tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                    }
                }
                driver.vehicle?.plate?.let { plate ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Number plate", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                        Surface(shape = RoundedCornerShape(8.dp), color = colors.ground, border = BorderStroke(2.dp, colors.ink)) {
                            Text(plate, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                        }
                    }
                }
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${Format.money(ride.fare, ride.currency)} · Cash · fixed fare", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (ride.status in RideStatus.CANCELLABLE) {
            TextButton(onClick = { confirmCancel = true }, enabled = !s.loading) {
                Text("Cancel ride", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    Spacer(Modifier.height(4.dp))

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
    val colors = Theme.colors
    when (ride.status) {
        RideStatus.COMPLETED -> {
            var stars by remember { mutableIntStateOf(0) }
            var comment by remember { mutableStateOf("") }
            Text("You've arrived", style = MaterialTheme.typography.headlineSmall)
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Pay in cash to your driver", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Text(Format.money(ride.fare, ride.currency), style = MaterialTheme.typography.displaySmall)
                }
            }
            Text("How was your ride with ${ride.driver?.name ?: "your driver"}?", style = MaterialTheme.typography.titleMedium)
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
            if (stars in 1..4) {
                OutlinedTextField(
                    comment, { comment = it.take(500) },
                    label = { Text("What could be better? (optional)") },
                    shape = RoundedCornerShape(16.dp), colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            PrimaryButton("Submit", loading, enabled = stars > 0) { vm.rate(stars, comment) }
            TextButton(onClick = vm::finishRide, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Skip") }
        }
        RideStatus.NO_DRIVERS -> {
            Text("No drivers available", style = MaterialTheme.typography.headlineSmall)
            Text("All drivers near you are busy. Please try again in a few minutes.", style = MaterialTheme.typography.bodyLarge, color = colors.muted)
            BigButton("Try again", loading, onClick = vm::tryAgain)
            TextButton(onClick = vm::finishRide, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Not now") }
        }
        else -> {
            Text("Ride cancelled", style = MaterialTheme.typography.headlineSmall)
            Text(
                when {
                    ride.cancelReason == "rider_no_show" -> "Your driver waited at the pickup point but couldn't find you."
                    ride.cancelledBy == "rider" -> "You cancelled this ride."
                    else -> "This ride was cancelled."
                },
                style = MaterialTheme.typography.bodyLarge, color = colors.muted,
            )
            BigButton("OK", loading = false, onClick = vm::finishRide)
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SearchOverlay(s: HomeState, vm: HomeViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.statusBarsPadding().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::closeSearch) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
                TextField(
                    value = s.query,
                    onValueChange = vm::onQuery,
                    placeholder = { Text(if (s.searchTarget == SearchTarget.PICKUP) "Pickup point, e.g. Main Mall" else "Where to? e.g. Game City") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleSmall,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).focusRequester(focus).shadow(2.dp, RoundedCornerShape(16.dp)),
                )
            }
            if (s.searchLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
            LazyColumn(Modifier.fillMaxWidth().padding(top = 10.dp)) {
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
    val colors = Theme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(colors.surfaceAlt), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Place, null, tint = colors.ink, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(place.name, style = MaterialTheme.typography.titleSmall)
            place.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.muted) }
        }
    }
}

/** Shown instead of the map when the build has no map style (and in screen tests) */
@Composable
private fun NoMap(s: HomeState) {
    val colors = Theme.colors
    Box(Modifier.fillMaxSize().background(colors.surfaceAlt), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(Icons.Filled.Place, null, tint = colors.accent, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(8.dp))
            val driver = s.driverLocation
            val pickup = s.ride?.pickup
            Text(
                when {
                    driver != null && pickup != null && s.ride.status == RideStatus.DRIVER_ASSIGNED ->
                        "Driver is ${Format.distance(haversine(driver, LatLng(pickup.lat, pickup.lng)).toInt())} away"
                    else -> "Map not available in this test version"
                },
                style = MaterialTheme.typography.titleMedium, color = colors.ink,
            )
        }
    }
}
