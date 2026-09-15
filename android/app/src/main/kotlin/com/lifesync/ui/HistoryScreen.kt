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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.BodyWeightEntry
import com.lifesync.data.EntryType
import com.lifesync.data.Meal
import com.lifesync.data.MuscleGroup
import com.lifesync.data.RawEntry
import com.lifesync.data.SetMuscleGroupRow
import com.lifesync.ui.theme.NocturneColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Number of trailing calendar days (including today) the History tab covers. */
const val HISTORY_WINDOW_DAYS = 10

/**
 * Read-only rollups of the last [HISTORY_WINDOW_DAYS] days. Built from the same
 * `meals`/`raw_entries` Flows Home already collects — no new DAO queries, since
 * the window is small and the aggregation is cheap to do in Kotlin.
 */
@Composable
fun HistoryScreen(
    meals: List<Meal>,
    entries: List<RawEntry>,
    weightEntries: List<BodyWeightEntry>,
    muscleGroupSets: List<SetMuscleGroupRow>,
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

    val restDays = entries
        .asSequence()
        .filter { it.entryType == EntryType.REST }
        .map { it.loggedAt.atZone(zone).toLocalDate() }
        .toSet()

    val setsByDayAndMuscle = muscleGroupSets
        .groupBy { it.completedAt.atZone(zone).toLocalDate() }
        .mapValues { (_, rows) -> rows.groupingBy { it.muscleGroup }.eachCount() }

    // Weight is logged skippably, at most once per workout, so a day can have
    // zero or several readings — the last one taken that day represents it.
    val weightByDay = weightEntries.groupBy { it.loggedAt.atZone(zone).toLocalDate() }
    val weightsForWindow = days.map { day ->
        weightByDay[day]?.maxByOrNull { it.loggedAt }?.weightKg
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
            Text("WORKOUTS · MUSCLE GROUPS", fontSize = 11.sp, letterSpacing = 0.8.sp, color = NocturneColors.Neutral400)
            MuscleGroupHeatmap(
                days = days,
                setsByDayAndMuscle = setsByDayAndMuscle,
                restDays = restDays,
                zone = zone,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.MonitorWeight,
                    contentDescription = null,
                    tint = NocturneColors.Accent300,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text("WEIGHT", fontSize = 11.sp, letterSpacing = 0.8.sp, color = NocturneColors.Neutral400)
                Spacer(Modifier.weight(1f))
                weightsForWindow.lastOrNull { it != null }?.let { latest ->
                    Text(
                        "${formatWeight(latest)} kg",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = NocturneColors.Accent300,
                    )
                }
            }
            if (weightsForWindow.count { it != null } < 2) {
                Text(
                    "Log a weight after a workout to start a trend line.",
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    fontSize = 12.sp,
                    color = NocturneColors.Neutral500,
                )
            } else {
                WeightTrendChart(
                    days = days,
                    weightsForWindow = weightsForWindow,
                    zone = zone,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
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

private fun formatWeight(kg: Double): String {
    val rounded = (kg * 10).roundToInt() / 10.0
    return if (rounded == rounded.toInt().toDouble()) rounded.toInt().toString() else "%.1f".format(rounded)
}

/**
 * A line connecting each day that has a reading, skipping gaps rather than
 * interpolating through them — a day with no reading is simply absent from
 * the line, not zero.
 */
@Composable
private fun WeightTrendChart(
    days: List<LocalDate>,
    weightsForWindow: List<Double?>,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val present = weightsForWindow.filterNotNull()
    val minWeight = present.min()
    val maxWeight = present.max()
    // A flat trend (or a single point) would otherwise divide by zero; pad the
    // range so the line still has room to draw instead of collapsing to one
    // edge of the chart.
    val range = (maxWeight - minWeight).takeIf { it > 0.01 } ?: 1.0
    val dayLabelFormat = DateTimeFormatter.ofPattern("d")

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(100.dp)) {
            val stepX = if (days.size > 1) size.width / (days.size - 1) else 0f
            val points = weightsForWindow.mapIndexedNotNull { index, weight ->
                if (weight == null) return@mapIndexedNotNull null
                val x = index * stepX
                val y = size.height - ((weight - minWeight) / range).toFloat() * size.height
                Offset(x, y)
            }
            points.zipWithNext().forEach { (a, b) ->
                drawLine(
                    color = NocturneColors.Accent300,
                    start = a,
                    end = b,
                    strokeWidth = 4f,
                    cap = StrokeCap.Round,
                )
            }
            points.forEach { point ->
                drawCircle(color = NocturneColors.Accent300, radius = 5f, center = point)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            days.forEach { day ->
                Text(
                    dayLabelFormat.format(day),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 9.sp,
                    color = if (day == LocalDate.now(zone)) NocturneColors.Accent300 else NocturneColors.Neutral600,
                )
            }
        }
    }
}

private val HEATMAP_ROW_HEIGHT = 20.dp
private val HEATMAP_LABEL_WIDTH = 64.dp

/**
 * Rows are muscle groups (plus a trailing "Rest" row), columns are days.
 * A cell's opacity scales with that day's set count for that muscle group,
 * shared across the whole grid so cross-day/cross-group comparison is
 * meaningful — a lightly-shaded cell really did mean fewer sets, not just a
 * different row's scale.
 */
@Composable
private fun MuscleGroupHeatmap(
    days: List<LocalDate>,
    setsByDayAndMuscle: Map<LocalDate, Map<MuscleGroup, Int>>,
    restDays: Set<LocalDate>,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val muscleGroups = MuscleGroup.entries
    val maxCount = setsByDayAndMuscle.values.flatMap { it.values }.maxOrNull()?.takeIf { it > 0 } ?: 1
    val rowLabels = muscleGroups.map { it.label } + "Rest"

    Column(modifier = modifier.fillMaxWidth()) {
        Row {
            Column(modifier = Modifier.width(HEATMAP_LABEL_WIDTH)) {
                rowLabels.forEach { label ->
                    Text(
                        label,
                        modifier = Modifier.height(HEATMAP_ROW_HEIGHT),
                        fontSize = 10.sp,
                        color = NocturneColors.Neutral500,
                    )
                }
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(HEATMAP_ROW_HEIGHT * rowLabels.size),
            ) {
                val colWidth = size.width / days.size
                val rowHeight = size.height / rowLabels.size
                val gap = 3f

                days.forEachIndexed { col, day ->
                    val daySets = setsByDayAndMuscle[day].orEmpty()
                    muscleGroups.forEachIndexed { row, muscleGroup ->
                        val count = daySets[muscleGroup] ?: 0
                        val color = if (count > 0) {
                            NocturneColors.Accent.copy(alpha = 0.3f + 0.7f * (count.toFloat() / maxCount))
                        } else {
                            NocturneColors.Neutral900
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(col * colWidth + gap / 2, row * rowHeight + gap / 2),
                            size = Size(colWidth - gap, rowHeight - gap),
                            cornerRadius = CornerRadius(3f, 3f),
                        )
                    }
                    val restRow = muscleGroups.size
                    val restColor = if (day in restDays) NocturneColors.Accent900 else NocturneColors.Neutral900
                    drawRoundRect(
                        color = restColor,
                        topLeft = Offset(col * colWidth + gap / 2, restRow * rowHeight + gap / 2),
                        size = Size(colWidth - gap, rowHeight - gap),
                        cornerRadius = CornerRadius(3f, 3f),
                    )
                }
            }
        }
        Row(modifier = Modifier.padding(start = HEATMAP_LABEL_WIDTH)) {
            val dayLabelFormat = DateTimeFormatter.ofPattern("d")
            days.forEach { day ->
                Text(
                    dayLabelFormat.format(day),
                    modifier = Modifier.weight(1f).padding(top = 4.dp),
                    textAlign = TextAlign.Center,
                    fontSize = 9.sp,
                    color = if (day == LocalDate.now(zone)) NocturneColors.Accent300 else NocturneColors.Neutral600,
                )
            }
        }
    }
}
