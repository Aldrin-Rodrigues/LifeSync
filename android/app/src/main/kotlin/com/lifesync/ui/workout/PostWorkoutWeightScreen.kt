package com.lifesync.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.ui.theme.NocturneColors

/**
 * Shown once after a workout is finished, never after a discard — there is
 * nothing to weigh in against. Skippable: nothing in the workout flow may
 * become a hard blocker (architecture.md §2.8).
 */
@Composable
fun PostWorkoutWeightScreen(onSkip: () -> Unit, onSave: (weightKg: Double) -> Unit) {
    var weightText by remember { mutableStateOf("") }
    val weightKg = weightText.toDoubleOrNull()

    BackHandler(onBack = onSkip)

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier.size(84.dp).background(NocturneColors.Accent900, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.MonitorWeight,
                    contentDescription = null,
                    tint = NocturneColors.Accent300,
                    modifier = Modifier.size(38.dp),
                )
            }
            Text(
                "Workout finished",
                modifier = Modifier.padding(top = 16.dp),
                fontWeight = FontWeight.Medium,
                fontSize = 20.sp,
                textAlign = TextAlign.Center,
            )
            Text(
                "Log today's weight?",
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 13.sp,
                color = NocturneColors.Neutral500,
                textAlign = TextAlign.Center,
            )

            OutlinedTextField(
                value = weightText,
                onValueChange = { typed -> weightText = typed.filter { it.isDigit() || it == '.' } },
                placeholder = { Text("Weight (kg)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                shape = RoundedCornerShape(16.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 22.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f).height(44.dp)) {
                Text("Skip")
            }
            Button(
                onClick = { weightKg?.let(onSave) },
                enabled = weightKg != null && weightKg > 0,
                modifier = Modifier.weight(1f).height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NocturneColors.Accent),
            ) {
                Text("Save")
            }
        }
    }
}
