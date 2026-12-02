package bw.ridingapp.driver.ui.earnings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import bw.ridingapp.core.data.ApiError
import bw.ridingapp.core.data.Earnings
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.data.apiCall
import bw.ridingapp.core.util.Format
import bw.ridingapp.driver.data.DriverApi
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class EarningsData(val today: Earnings, val week: Earnings, val trips: List<Ride>)

@Composable
fun EarningsScreen(api: () -> DriverApi, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var data by remember { mutableStateOf<EarningsData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            val zone = ZoneId.systemDefault()
            val weekStart = LocalDate.now(zone).minusDays(6).atStartOfDay(zone).toOffsetDateTime().toString()
            data = EarningsData(
                today = apiCall { api().earnings() },
                week = apiCall { api().earnings(from = weekStart) },
                trips = apiCall { api().history() }.items,
            )
        } catch (e: ApiError) {
            error = e.message
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
            Text("Earnings and trips", style = MaterialTheme.typography.headlineSmall)
        }
        val d = data
        when {
            error != null -> Text(error!!, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error)
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LazyColumn {
                item {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SummaryCard("Today", d.today, Modifier.weight(1f))
                        SummaryCard("Last 7 days", d.week, Modifier.weight(1f))
                    }
                    Text(
                        "Riders pay you in cash. The commission is what you owe the platform.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                    Text("Recent trips", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                if (d.trips.isEmpty()) item { Text("No trips yet.", Modifier.padding(16.dp)) }
                items(d.trips) { Box(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) { TripRow(it) } }
            }
        }
    }
}

@Composable
private fun SummaryCard(title: String, e: Earnings, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(Format.money(e.net), style = MaterialTheme.typography.headlineMedium)
            Text("${e.rides} trip${if (e.rides == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall)
            Text("Fares ${Format.money(e.gross)}", style = MaterialTheme.typography.bodySmall)
            Text("Commission ${Format.money(e.commission)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm")

@Composable
private fun TripRow(r: Ride) {
    val date = r.requestedAt?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(dateFormat) }.getOrNull()
    }
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(r.dropoff.address ?: "Trip", style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(date, if (r.status == RideStatus.CANCELLED) "Cancelled" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(if (r.status == RideStatus.COMPLETED) Format.money(r.fare, r.currency) else "—", style = MaterialTheme.typography.titleSmall)
    }
    }
}
