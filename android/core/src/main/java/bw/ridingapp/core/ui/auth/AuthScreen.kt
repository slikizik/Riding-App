package bw.ridingapp.core.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.util.Format

@Composable
fun AuthScreen(
    vm: AuthViewModel,
    title: String = "Get moving",
    subtitle: String = "Enter your mobile number. We'll send you a code by SMS.",
    nameHint: String = "Your driver will see this when they pick you up.",
    onSignedIn: () -> Unit,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.step) { if (s.step == AuthStep.DONE) onSignedIn() }
    var showServer by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (s.step == AuthStep.CODE) {
            IconButton(onClick = vm::back) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
        } else {
            Spacer(Modifier.height(48.dp))
        }
        Icon(Icons.Filled.LocationOn, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))

        when (s.step) {
            AuthStep.PHONE -> {
                Title(title, subtitle)
                OutlinedTextField(
                    value = s.phone,
                    onValueChange = vm::onPhone,
                    label = { Text("Mobile number") },
                    placeholder = { Text("71 234 567") },
                    prefix = { if (!s.phone.startsWith("+")) Text("+267 ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.sendCode() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorText(s.error)
                PrimaryButton("Continue", s.loading, enabled = s.phone.count(Char::isDigit) >= 7, onClick = vm::sendCode)
            }

            AuthStep.CODE -> {
                Title("Enter the code", "Sent by SMS to ${Format.phone(s.normalizedPhone)}")
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    value = s.code,
                    onValueChange = vm::onCode,
                    label = { Text("6-digit code") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 8.sp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                ErrorText(s.error)
                PrimaryButton("Verify", s.loading, enabled = s.code.length == 6, onClick = vm::verify)
                TextButton(onClick = vm::sendCode, enabled = s.resendInSeconds == 0 && !s.loading) {
                    Text(if (s.resendInSeconds > 0) "Resend code in ${s.resendInSeconds}s" else "Resend code")
                }
            }

            AuthStep.NAME, AuthStep.DONE -> {
                Title("What's your name?", nameHint)
                OutlinedTextField(
                    value = s.name,
                    onValueChange = vm::onName,
                    label = { Text("First name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.saveName() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorText(s.error)
                PrimaryButton("Done", s.loading, enabled = s.name.isNotBlank(), onClick = vm::saveName)
            }
        }

        Spacer(Modifier.weight(1f))
        if (s.step == AuthStep.PHONE) {
            TextButton(onClick = { showServer = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Server: ${vm.serverUrl.ifBlank { "not set" }}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (showServer) ServerDialog(vm.serverUrl, onDismiss = { showServer = false }) {
        vm.setServerUrl(it)
        showServer = false
    }
}

@Composable
private fun Title(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ErrorText(error: String?) {
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun PrimaryButton(text: String, loading: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled && !loading, modifier = modifier.fillMaxWidth().height(54.dp)) {
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Lets testers point the app at a different server without a new build */
@Composable
private fun ServerDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var url by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Server address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("For testing. Example: https://api.example.com or http://192.168.1.10:3000")
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { onSave(url) }, enabled = url.startsWith("http")) { Text("Save") }
            }
        },
    )
}
