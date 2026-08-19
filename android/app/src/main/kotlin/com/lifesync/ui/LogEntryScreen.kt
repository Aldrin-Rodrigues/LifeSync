package com.lifesync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.EntryType
import com.lifesync.data.MealType
import com.lifesync.ui.theme.NocturneColors
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogEntryScreen(
    initialType: EntryType,
    recentFood: List<String>,
    recentWorkout: List<String>,
    onBack: () -> Unit,
    onLog: (EntryType, String, LocalTime, MealType?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var entryType by remember { mutableStateOf(initialType) }
    var entryText by remember { mutableStateOf("") }
    var entryTime by remember { mutableStateOf(LocalTime.now()) }
    var timeEditing by remember { mutableStateOf(false) }
    var mealType by remember { mutableStateOf(MealType.BREAKFAST) }

    val timeFormatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
    val recentSuggestions = if (entryType == EntryType.FOOD) recentFood else recentWorkout

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                if (entryType == EntryType.FOOD) "Log Food" else "Log Workout",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Medium,
                fontSize = 17.sp,
            )
            Box(modifier = Modifier.width(34.dp))
        }

        SegmentedToggle(
            options = listOf(EntryType.FOOD, EntryType.WORKOUT),
            selected = entryType,
            label = { if (it == EntryType.FOOD) "Food" else "Workout" },
            onSelect = { entryType = it },
            modifier = Modifier.fillMaxWidth().padding(20.dp, 10.dp, 20.dp, 14.dp),
            fontSize = 14.sp,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(8.dp))
                .padding(14.dp, 11.dp)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Schedule,
                    contentDescription = null,
                    tint = NocturneColors.Neutral400,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                if (timeEditing) {
                    TimeField(entryTime, onChange = { entryTime = it })
                } else {
                    Text("Now · ${timeFormatter.format(entryTime)}", fontSize = 13.5.sp)
                }
            }
            Text(
                if (timeEditing) "Done" else "Edit",
                fontSize = 12.sp,
                color = NocturneColors.Accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { timeEditing = !timeEditing }
                    .padding(6.dp, 2.dp),
            )
        }

        if (entryType == EntryType.FOOD) {
            SegmentedToggle(
                options = MealType.entries,
                selected = mealType,
                label = { it.label },
                onSelect = { mealType = it },
                modifier = Modifier.fillMaxWidth().padding(20.dp, 0.dp, 20.dp, 12.dp),
                fontSize = 11.5.sp,
            )
        }

        OutlinedTextField(
            value = entryText,
            onValueChange = { entryText = it },
            placeholder = { Text(if (entryType == EntryType.FOOD) "What did you eat?" else "What did you do?") },
            modifier = Modifier.fillMaxWidth().padding(20.dp, 14.dp).height(140.dp),
        )

        if (recentSuggestions.isNotEmpty()) {
            Text(
                "RECENT",
                modifier = Modifier.padding(20.dp, 2.dp, 20.dp, 8.dp),
                fontSize = 10.5.sp,
                letterSpacing = 0.8.sp,
                color = NocturneColors.Neutral500,
            )
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                recentSuggestions.forEach { suggestion ->
                    TextButton(
                        onClick = { entryText = suggestion },
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(NocturneColors.Surface, RoundedCornerShape(8.dp)),
                    ) {
                        Text(
                            suggestion,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                if (entryText.isNotBlank()) {
                    onLog(entryType, entryText.trim(), entryTime, if (entryType == EntryType.FOOD) mealType else null)
                }
            },
            enabled = entryText.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(20.dp, 12.dp, 20.dp, 20.dp).height(46.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NocturneColors.Accent),
        ) {
            Text("Save", fontSize = 15.sp)
        }
    }
}

/** Squared segmented toggle matching the design's `.seg`/`.seg-opt` classes — a bordered
 * rectangle divided by hairlines, with the selected segment getting its own inset border. */
@Composable
private fun <T> SegmentedToggle(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.sp,
) {
    Row(
        modifier = modifier
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, NocturneColors.Divider, RoundedCornerShape(8.dp)),
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) {
                Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(NocturneColors.Divider))
            }
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(if (isSelected) Modifier.border(1.dp, NocturneColors.Accent) else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(option) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    fontSize = fontSize,
                    color = if (isSelected) NocturneColors.Accent else NocturneColors.Text,
                )
            }
        }
    }
}

@Composable
private fun TimeField(time: LocalTime, onChange: (LocalTime) -> Unit) {
    var text by remember(time) { mutableStateOf(DateTimeFormatter.ofPattern("HH:mm").format(time)) }
    BasicTextField(
        value = text,
        onValueChange = { input ->
            text = input
            runCatching { LocalTime.parse(input, DateTimeFormatter.ofPattern("HH:mm")) }
                .onSuccess(onChange)
        },
        textStyle = LocalTextStyle.current.copy(fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface),
        singleLine = true,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(NocturneColors.Accent),
        modifier = Modifier.width(60.dp).wrapContentHeight(),
    )
}
