package com.lifesync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.RawEntry
import com.lifesync.ui.theme.NocturneColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Number of trailing calendar days (including today) the History tab covers. */
const val HISTORY_WINDOW_DAYS = 10

private enum class DayActivity { WORKOUT, REST, NONE }

/**
 * Read-only rollups of the last [HISTORY_WINDOW_DAYS] days. Built from the same
 * `meals`/`raw_entries` Flows Home already collects — no new DAO queries, since
 * the window is small and the aggregation is cheap to do in Kotlin.
 */
@Composable
fun HistoryScreen(
    meals: List<Meal>,
    entries: List<RawEntry>,
    onBack: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val today = LocalDate.now(zone)
    val days = (HISTORY_WINDOW_DAYS - 1).downTo(0).map { today.minusDays(it.toLong()) }

    val mealsByDay = meals.groupBy { it.loggedAt.atZone(zone).toLocalDate() }
    val macrosByDay = days.map { day ->
        val dayMeals = mealsByDay[day].orEmpty()
        Triple(
            dayMeals.sumOf { it.proteinG },
            dayMeals.sumOf { it.carbsG },
            dayMeals.sumOf { it.fatG },
        )
    }

    val activityByDay = days.map { day ->
        val dayEntries = entries.filter { it.loggedAt.atZone(zone).toLocalDate() == day }
        when {
            dayEntries.any { it.entryType == EntryType.WORKOUT } -> DayActivity.WORKOUT
            dayEntries.any { it.entryType == EntryType.REST } -> DayActivity.REST
            else -> DayActivity.NONE
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "History",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Medium,
                fontSize = 17.sp,
            )
            Box(modifier = Modifier.width(34.dp))
        }

        Text(
            "LAST $HISTORY_WINDOW_DAYS DAYS",
            modifier = Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp),
            fontSize = 11.sp,
            letterSpacing = 1.sp,
            color = NocturneColors.Neutral500,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp),
        ) {
            Text("FOOD · MACROS", fontSize = 11.sp, letterSpacing = 0.8.sp, color = NocturneColors.Neutral400)
            MacroLegend(modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
            MacroBreakdownChart(days = days, macrosByDay = macrosByDay, zone = zone)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp),
        ) {
            Text("WORKOUTS · ACTIVITY", fontSize = 11.sp, letterSpacing = 0.8.sp, color = NocturneColors.Neutral400)
            WorkoutActivityStrip(
                days = days,
                activityByDay = activityByDay,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                Icons.Filled.MonitorWeight,
                contentDescription = null,
                tint = NocturneColors.Neutral600,
                modifier = Modifier.size(22.dp).padding(bottom = 4.dp),
            )
            Text("Weight tracking coming soon", fontSize = 12.sp, color = NocturneColors.Neutral500)
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun MacroLegend(modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LegendDot("Protein", NocturneColors.Accent400)
        LegendDot("Carbs", NocturneColors.Accent200)
        LegendDot("Fat", NocturneColors.Neutral500)
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.size(5.dp))
        Text(label, fontSize = 11.sp, color = NocturneColors.Neutral400)
    }
}

/** Stacked bars of daily protein/carbs/fat grams, tallest day scaled to fill the chart. */
@Composable
private fun MacroBreakdownChart(
    days: List<LocalDate>,
    macrosByDay: List<Triple<Double, Double, Double>>,
    zone: ZoneId,
) {
    val maxTotal = macrosByDay.maxOfOrNull { (p, c, f) -> p + c + f }?.takeIf { it > 0 } ?: 1.0
    val dayLabelFormat = DateTimeFormatter.ofPattern("d")

    Row(
        modifier = Modifier.fillMaxWidth().height(140.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        days.zip(macrosByDay).forEach { (day, macros) ->
            val (protein, carbs, fat) = macros
            Column(
                modifier = Modifier.weight(1f).fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val total = protein + carbs + fat
                    if (total <= 0) return@Canvas
                    val barHeight = (total / maxTotal).toFloat() * size.height
                    val barWidth = size.width
                    val left = 0f
                    var top = size.height - barHeight

                    val segments = listOf(
                        fat to NocturneColors.Neutral500,
                        carbs to NocturneColors.Accent200,
                        protein to NocturneColors.Accent400,
                    )
                    segments.forEach { (grams, color) ->
                        val segHeight = (grams / total).toFloat() * barHeight
                        drawRect(
                            color = color,
                            topLeft = Offset(left, top),
                            size = Size(barWidth, segHeight),
                        )
                        top += segHeight
                    }
                }
                Text(
                    dayLabelFormat.format(day),
                    fontSize = 9.sp,
                    color = if (day == LocalDate.now(zone)) NocturneColors.Accent300 else NocturneColors.Neutral600,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** One chip per day: filled = workout logged, outlined = rest day logged, empty = neither. */
@Composable
private fun WorkoutActivityStrip(
    days: List<LocalDate>,
    activityByDay: List<DayActivity>,
    modifier: Modifier = Modifier,
) {
    val dayLabelFormat = DateTimeFormatter.ofPattern("d")
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.zip(activityByDay).forEach { (day, activity) ->
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(
                            when (activity) {
                                DayActivity.WORKOUT -> NocturneColors.Accent
                                DayActivity.REST -> NocturneColors.Accent900
                                DayActivity.NONE -> NocturneColors.Neutral900
                            },
                            CircleShape,
                        ),
                )
                Text(
                    dayLabelFormat.format(day),
                    fontSize = 9.sp,
                    color = NocturneColors.Neutral600,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
