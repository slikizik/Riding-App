package bw.ridingapp.core.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Six colour themes to choose from; the choice applies at once and is remembered */
@Composable
fun ThemePickerDialog(onDismiss: () -> Unit) {
    val current by ThemeStore.theme.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colour theme") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Themes.all.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { t -> ThemeSwatch(t, selected = t.id == current.id, modifier = Modifier.weight(1f)) { ThemeStore.select(t) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun ThemeSwatch(theme: RideTheme, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier.semantics {
            this.selected = selected
            contentDescription = "${theme.name} theme"
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(16.dp),
            color = theme.ground,
            border = if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().height(84.dp),
        ) {
            // A tiny picture of the theme: a card, a line of text, a button
            Box(Modifier.padding(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(40.dp).height(8.dp).padding(0.dp)) {
                        Surface(color = theme.ink, shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().height(8.dp)) {}
                    }
                    Surface(color = theme.surface, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth().height(16.dp)) {}
                    Surface(color = theme.accent, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().height(18.dp)) {}
                }
                if (selected) {
                    Surface(color = theme.accent, shape = CircleShape, modifier = Modifier.size(22.dp).align(Alignment.TopEnd)) {
                        Icon(Icons.Filled.Check, null, tint = theme.onAccent, modifier = Modifier.padding(3.dp))
                    }
                }
            }
        }
        Text(theme.name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}
