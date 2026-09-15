package com.lifesync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.MealType
import com.lifesync.data.ParseStatus
import com.lifesync.data.StreakCalculator.StreakState
import com.lifesync.ui.theme.NocturneColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class HomeEntry(
    val id: Long,
    val type: EntryType,
    val text: String?,
    val loggedAt: Instant,
    /** Backed up to Sheets. The raw row is exported before parsing, so this
     *  can be true while the entry is still PENDING — that's the point. */
    val backedUp: Boolean,
    val parseStatus: ParseStatus,
    val parseError: String? = null,
    val meal: Meal? = null,
    val mealType: MealType? = null,
)

@Composable
fun HomeScreen(
    todaysEntries: List<HomeEntry>,
    foodStreak: StreakState,
    workoutStreak: StreakState,
    workoutGraceUsed: Int,
    onOpenFood: () -> Unit,
    onOpenWorkout: () -> Unit,
    onOpenRest: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetryParse: (Long) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val dateLabel = DateTimeFormatter.ofPattern("EEE, MMM d").format(Instant.now().atZone(zone))

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 20.dp, 20.dp, 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "SECOND BRAIN",
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                color = NocturneColors.Accent300,
            )
            Text(dateLabel, fontSize = 12.sp, color = NocturneColors.Neutral500)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(20.dp, 16.dp, 20.dp, 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StreakCard(
                label = "Food streak",
                days = foodStreak.current,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            StreakCard(
                label = "Workout streak",
                days = workoutStreak.current,
                graceText = "$workoutGraceUsed/2 grace used",
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }

        Text(
            "TODAY",
            modifier = Modifier.padding(20.dp, 14.dp, 20.dp, 8.dp),
            fontSize = 11.sp,
            letterSpacing = 1.sp,
            color = NocturneColors.Neutral500,
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            items(todaysEntries, key = { it.id }) { entry -> EntryRow(entry, zone, onRetryParse) }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 14.dp, 20.dp, 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LogButton("Log Food", Icons.Filled.Restaurant, onOpenFood, Modifier.weight(1f))
            LogButton("Log Workout", Icons.Filled.FitnessCenter, onOpenWorkout, Modifier.weight(1f))
            LogButton("Log Rest Day", Icons.Filled.Bedtime, onOpenRest, Modifier.weight(1f))
        }

        BottomNav(onOpenHistory = onOpenHistory, onOpenSettings = onOpenSettings)
    }
}

@Composable
private fun StreakCard(label: String, days: Int, modifier: Modifier = Modifier, graceText: String? = null) {
    Column(
        modifier = modifier
            .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = NocturneColors.Accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(label.uppercase(), fontSize = 10.sp, letterSpacing = 0.8.sp, color = NocturneColors.Neutral400)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$days", fontWeight = FontWeight.Medium, fontSize = 30.sp)
            Spacer(Modifier.size(5.dp))
            Text("days", fontSize = 12.sp, color = NocturneColors.Neutral500)
        }
        if (graceText != null) {
            Text(
                graceText,
                fontSize = 10.sp,
                color = NocturneColors.Accent300,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .border(1.dp, NocturneColors.Accent, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun EntryRow(entry: HomeEntry, zone: ZoneId, onRetryParse: (Long) -> Unit) {
    val icon = when (entry.type) {
        EntryType.FOOD -> Icons.Filled.Restaurant
        EntryType.WORKOUT -> Icons.Filled.FitnessCenter
        EntryType.REST -> Icons.Filled.Bedtime
    }
    val title = when (entry.type) {
        EntryType.FOOD -> entry.mealType?.label ?: "Food"
        EntryType.WORKOUT -> "Workout"
        EntryType.REST -> "Rest day"
    }
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(entry.loggedAt.atZone(zone))

    val status = EntryDisplay.status(entry.type, entry.parseStatus, entry.meal)
    val retryable = status is EntryDisplay.Status.Failed

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NocturneColors.Surface, RoundedCornerShape(8.dp))
            .let { if (retryable) it.clickable { onRetryParse(entry.id) } else it }
            .padding(13.dp, 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(34.dp).background(NocturneColors.Neutral800, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = NocturneColors.Neutral300, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(entry.text, time).joinToString(" · "),
                fontSize = 12.sp,
                color = NocturneColors.Neutral500,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when (status) {
                is EntryDisplay.Status.Macros -> Text(
                    status.text,
                    fontSize = 12.sp,
                    color = NocturneColors.Accent300,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                EntryDisplay.Status.Pending -> Text(
                    "Parsing…",
                    fontSize = 11.sp,
                    color = NocturneColors.Neutral600,
                )
                EntryDisplay.Status.Failed -> Text(
                    "Couldn't parse · Tap to retry",
                    fontSize = 11.sp,
                    color = NocturneColors.Warning,
                )
                null -> Unit
            }
        }
        // Backed up to the Sheets copy — the only thing that survives a lost
        // phone, so it's worth its own indicator independent of parse state.
        Box(
            modifier = Modifier
                .size(9.dp)
                .background(if (entry.backedUp) NocturneColors.Accent500 else Color.Transparent, CircleShape),
        )
    }
}

@Composable
private fun LogButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(64.dp),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, NocturneColors.Accent),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = NocturneColors.Accent200),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, fontSize = 10.5.sp)
        }
    }
}

@Composable
private fun BottomNav(onOpenHistory: () -> Unit, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NocturneColors.Surface),
    ) {
        NavItem("Today", Icons.Filled.Home, selected = true, modifier = Modifier.weight(1f))
        NavItem(
            "History",
            Icons.AutoMirrored.Filled.List,
            selected = false,
            modifier = Modifier.weight(1f),
            onClick = onOpenHistory,
        )
        NavItem(
            "Settings",
            Icons.Filled.Settings,
            selected = false,
            modifier = Modifier.weight(1f),
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun NavItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val color = if (selected) NocturneColors.Accent300 else NocturneColors.Neutral600
        Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 10.5.sp, color = color)
    }
}
