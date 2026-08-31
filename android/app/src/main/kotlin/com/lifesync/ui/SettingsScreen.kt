package com.lifesync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.ui.theme.NocturneColors

/** Everything SettingsScreen reads and writes. Grouped so adding a field
 *  doesn't widen the callback signature. */
data class SettingsValues(
    val serverUrl: String = "",
    val token: String = "",
    val geminiApiKey: String = "",
    val sheetsServiceAccountJson: String = "",
    val sheetsSpreadsheetId: String = "",
)

@Composable
fun SettingsScreen(
    initial: SettingsValues,
    onBack: () -> Unit,
    onSave: (SettingsValues) -> Unit,
) {
    var serverUrl by remember { mutableStateOf(initial.serverUrl) }
    var token by remember { mutableStateOf(initial.token) }
    var geminiApiKey by remember { mutableStateOf(initial.geminiApiKey) }
    var serviceAccountJson by remember { mutableStateOf(initial.sheetsServiceAccountJson) }
    var spreadsheetId by remember { mutableStateOf(initial.sheetsSpreadsheetId) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Settings",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Medium,
                fontSize = 17.sp,
            )
            Box(modifier = Modifier.width(34.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionLabel("GEMINI")
            SecretField(
                value = geminiApiKey,
                onValueChange = { geminiApiKey = it },
                label = "API key",
            )
            Hint(
                "Used to parse entries into macros. Keep billing disabled on the " +
                    "Google Cloud project — quota then returns an error instead of a charge.",
            )

            SectionLabel("GOOGLE SHEETS BACKUP")
            OutlinedTextField(
                value = spreadsheetId,
                onValueChange = { spreadsheetId = it },
                label = { Text("Spreadsheet ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors(),
            )
            SecretField(
                value = serviceAccountJson,
                onValueChange = { serviceAccountJson = it },
                label = "Service account JSON",
                placeholder = "Paste the whole key file",
                minLines = 3,
                maxLines = 6,
            )
            Hint(
                "Share only this one spreadsheet with the service account — the key " +
                    "then grants access to nothing else.",
            )

            SectionLabel("SYNC SERVER (LEGACY)")
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("Server URL") },
                placeholder = { Text("https://laptop.tailnet.ts.net:8000") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors(),
            )
            SecretField(
                value = token,
                onValueChange = { token = it },
                label = "Bearer token",
            )
            Hint(
                "The laptop sync path, retained until the on-device pipeline ships. " +
                    "Saving triggers an immediate sync of any unsynced entries.",
            )

            Hint("All values are stored encrypted on-device (EncryptedSharedPreferences).")
        }

        Row(modifier = Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 22.dp)) {
            Button(
                onClick = {
                    onSave(
                        SettingsValues(
                            serverUrl = serverUrl.trim(),
                            token = token.trim(),
                            geminiApiKey = geminiApiKey.trim(),
                            // Not trimmed to a single line: a pasted key file is
                            // multi-line JSON and must survive intact.
                            sheetsServiceAccountJson = serviceAccountJson.trim(),
                            sheetsSpreadsheetId = spreadsheetId.trim(),
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NocturneColors.Accent),
            ) {
                Text("Save")
            }
        }
    }
}

/**
 * A credential field. Masked by default so a key stays hidden once entered —
 * these are re-displayed from storage every time Settings opens, and the screen
 * is a shoulder-surfing surface. The eye toggle exists because the values are
 * long and pasted, and a typo is otherwise invisible.
 */
@Composable
private fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    minLines: Int = 1,
    maxLines: Int = 1,
) {
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = minLines == 1 && maxLines == 1,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation =
            if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { revealed = !revealed }) {
                Icon(
                    if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (revealed) "Hide $label" else "Show $label",
                    tint = NocturneColors.Neutral500,
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors(),
    )
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NocturneColors.Accent,
    unfocusedBorderColor = NocturneColors.Divider,
    focusedLabelColor = NocturneColors.Accent300,
    cursorColor = NocturneColors.Accent,
)

@Composable
private fun SectionLabel(text: String) = Text(
    text,
    fontSize = 11.sp,
    letterSpacing = 1.sp,
    color = NocturneColors.Neutral500,
)

@Composable
private fun Hint(text: String) = Text(
    text,
    fontSize = 12.sp,
    color = NocturneColors.Neutral500,
)
