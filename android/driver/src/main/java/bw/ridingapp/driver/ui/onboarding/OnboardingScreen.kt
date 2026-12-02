package bw.ridingapp.driver.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Surface
import bw.ridingapp.core.ui.auth.fieldColors
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.ui.auth.ErrorText
import bw.ridingapp.core.ui.auth.PrimaryButton

/** Application form, or the status of an application that's waiting / was turned down */
@Composable
fun OnboardingScreen(vm: OnboardingViewModel, onSignOut: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    when {
        s.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        s.showForm -> ApplicationFormScreen(s, vm, onSignOut)
        else -> StatusScreen(s, vm, onSignOut)
    }
}

@Composable
private fun ApplicationFormScreen(s: OnboardingState, vm: OnboardingViewModel, onSignOut: () -> Unit) {
    val f = s.form
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text(if (s.editing) "Update your details" else "Become a driver", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Tell us about you and your car. We'll check your details and let you know when you can start driving.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Field("Driver's licence number", f.licenseNumber, caps = KeyboardCapitalization.Characters) { v -> vm.updateForm { it.copy(licenseNumber = v) } }
        Text("Your car", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Make, e.g. Toyota", f.make, Modifier.weight(1f)) { v -> vm.updateForm { it.copy(make = v) } }
            Field("Model, e.g. Corolla", f.model, Modifier.weight(1f)) { v -> vm.updateForm { it.copy(model = v) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Colour", f.color, Modifier.weight(1f)) { v -> vm.updateForm { it.copy(color = v) } }
            Field("Year", f.year, Modifier.weight(1f), KeyboardType.Number) { v -> vm.updateForm { it.copy(year = v.filter(Char::isDigit).take(4)) } }
        }
        Field("Number plate, e.g. B 123 ABC", f.plate, caps = KeyboardCapitalization.Characters) { v -> vm.updateForm { it.copy(plate = v.uppercase()) } }

        if (s.classes.isNotEmpty()) {
            Text("Ride type", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.classes.forEach { c ->
                    FilterChip(
                        selected = f.vehicleClass == c.vehicleClass,
                        onClick = { vm.updateForm { it.copy(vehicleClass = c.vehicleClass) } },
                        label = { Text("${c.displayName} (${c.seats})", style = MaterialTheme.typography.titleSmall) },
                        shape = RoundedCornerShape(12.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.background,
                            containerColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                }
            }
        }

        ErrorText(s.error)
        PrimaryButton(if (s.editing) "Save and resubmit" else "Submit application", s.submitting, enabled = f.complete, onClick = vm::submit)
        if (s.editing) {
            TextButton(onClick = vm::cancelEdit, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel") }
        } else {
            TextButton(onClick = onSignOut, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Sign out") }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboard: KeyboardType = KeyboardType.Text,
    caps: KeyboardCapitalization = KeyboardCapitalization.Words,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(40)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = caps),
        shape = RoundedCornerShape(16.dp),
        colors = fieldColors(),
        modifier = modifier,
    )
}

@Composable
private fun StatusScreen(s: OnboardingState, vm: OnboardingViewModel, onSignOut: () -> Unit) {
    val p = s.profile
    val (title, body) = when (p?.status) {
        "pending" -> "Application received" to
            "We're checking your details. This usually takes a day or two. You'll be able to go online as soon as you're approved."
        "rejected" -> "Application not approved" to
            (p.statusReason?.let { "Reason: $it\n\nYou can fix your details and send them again." }
                ?: "You can fix your details and send them again.")
        "suspended" -> "Account suspended" to
            ("You can't take rides right now." + (p.statusReason?.let { "\n\nReason: $it" } ?: "") + "\n\nPlease contact support.")
        else -> "Something went wrong" to (s.error ?: "Please try again.")
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(48.dp))
        Text(title, style = MaterialTheme.typography.headlineLarge)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p?.let {
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Your car", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${it.vehicle.color} ${it.vehicle.make} ${it.vehicle.model}", style = MaterialTheme.typography.titleMedium)
                    Text("${it.vehicle.plate}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        ErrorText(s.error.takeIf { p != null })
        PrimaryButton("Check again", loading = false, onClick = vm::refresh)
        if (p?.status == "pending" || p?.status == "rejected") {
            OutlinedButton(onClick = vm::edit, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Edit my details", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSignOut, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Sign out") }
    }
}
