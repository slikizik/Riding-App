package bw.ridingapp.rider.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import bw.ridingapp.rider.data.ApiError
import bw.ridingapp.rider.data.RiderApi
import bw.ridingapp.rider.data.Ride
import bw.ridingapp.rider.data.RideStatus
import bw.ridingapp.rider.data.apiCall
import bw.ridingapp.rider.util.Format
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(api: () -> RiderApi, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var rides by remember { mutableStateOf<List<Ride>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            rides = apiCall { api().history() }.items
        } catch (e: ApiError) {
            error = e.message
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
            Text("Your rides", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        val list = rides
        when {
            error != null -> Text(error!!, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error)
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Text("No rides yet.", Modifier.padding(24.dp))
            else -> LazyColumn {
                items(list) { RideRow(it); HorizontalDivider() }
            }
        }
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm")

@Composable
private fun RideRow(r: Ride) {
    val date = r.requestedAt?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(dateFormat) }.getOrNull()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.dropoff.address ?: "Trip", style = MaterialTheme.typography.titleMedium)
            Text("From ${r.pickup.address ?: "pickup"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                listOfNotNull(date, statusLabel(r.status)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (r.status == RideStatus.COMPLETED) Format.money(r.fare, r.currency) else "—",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun statusLabel(status: String) = when (status) {
    RideStatus.COMPLETED -> null
    RideStatus.CANCELLED -> "Cancelled"
    RideStatus.NO_DRIVERS -> "No driver found"
    else -> "In progress"
}
