package com.lifesync.widget

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.lifesync.R
import com.lifesync.ui.MainActivity
import com.lifesync.ui.theme.NocturneColors
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Home-screen streak widget, per the Nocturne "Second Brain · Glance widget"
 * design. Three responsive variants: 2x1 compact (counts only), 4x1 wide
 * (counts + status lines), 4x2 full (adds the last-7 strip, grace bar,
 * today's entries and three log actions).
 *
 * Deliberately flat: no gradients, blur, animation or borders. Home-screen
 * widgets are rendered by the launcher process through RemoteViews, which
 * only supports a fixed view set — so every element here maps to a Text,
 * Image, LinearProgressIndicator or Box/Row/Column with a solid fill. The
 * animated treatment lives in the in-app Compose UI instead.
 */
class StreakWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, TALL_SIZE, WIDE_SIZE, FULL_SIZE, FULL_TALL_SIZE),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = StreakWidgetData.load(context)
        provideContent { WidgetBody(data) }
    }

    companion object {
        // SizeMode.Responsive picks the largest declared bucket that *fits*
        // the actual widget, so a bucket wider than the launcher can ever
        // give us is dead code. A Pixel-class portrait home screen reports
        // 280dp at full width (dumpsys: "getMinMaxSizes: Rect(280, 202 -
        // 482, 340)"), so the wide buckets sit under that, not at the
        // design's nominal 320dp.
        val COMPACT_SIZE = DpSize(160.dp, 72.dp)
        // Launchers commonly drop a 2-cell-wide widget into two rows rather
        // than one; without this bucket that placement gets the compact row
        // floating in a half-empty card.
        val TALL_SIZE = DpSize(160.dp, 160.dp)
        val WIDE_SIZE = DpSize(272.dp, 72.dp)
        // A bucket is a promise about how little room the layout needs, and
        // Glance clips rather than scrolls when the promise is wrong. Two
        // full-width buckets, because the two-row placement (~220dp on a
        // Pixel-class phone) fits the summary but not the TODAY row and log
        // actions — those need the three-row placement (~340dp).
        val FULL_SIZE = DpSize(272.dp, 160.dp)
        val FULL_TALL_SIZE = DpSize(272.dp, 250.dp)
    }
}

@androidx.compose.runtime.Composable
private fun WidgetBody(data: StreakWidgetData) {
    // With SizeMode.Responsive, LocalSize.current is always one of the
    // declared buckets, so match them exactly rather than re-deriving
    // thresholds that have to be kept in step with the bucket dimensions.
    val size = LocalSize.current
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(NocturneColors.Surface)
            .cornerRadius(24.dp)
            .clickable(openAppAction(MainActivity.OPEN_HOME))
            .padding(
                horizontal = if (size == StreakWidget.COMPACT_SIZE || size == StreakWidget.TALL_SIZE) 16.dp else 22.dp,
                vertical = 14.dp,
            ),
    ) {
        when (size) {
            StreakWidget.FULL_TALL_SIZE -> FullLayout(data, showActions = true)
            StreakWidget.FULL_SIZE -> FullLayout(data, showActions = false)
            StreakWidget.WIDE_SIZE -> WideLayout(data)
            StreakWidget.TALL_SIZE -> TallLayout(data)
            else -> CompactLayout(data)
        }
    }
}

// ---------------------------------------------------------------- A · 2x1

@androidx.compose.runtime.Composable
private fun CompactLayout(data: StreakWidgetData) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StreakCount(
            days = data.foodStreak,
            label = "FOOD",
            lit = data.foodLoggedToday,
            countSize = 30.sp,
            iconSize = 24.dp,
            modifier = GlanceModifier.defaultWeight(),
        )
        VerticalDivider(height = 32.dp)
        StreakCount(
            days = data.workoutStreak,
            label = "WORKOUT",
            lit = data.workoutCoveredToday,
            countSize = 30.sp,
            iconSize = 24.dp,
            modifier = GlanceModifier.defaultWeight(),
        )
    }
}

// ------------------------------------------------------- A' · 2x2 stacked

/**
 * The compact pair turned vertical, so a two-row placement fills its card.
 * Same content as [CompactLayout] plus the status lines the extra height
 * affords.
 */
@androidx.compose.runtime.Composable
private fun TallLayout(data: StreakWidgetData) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StreakCount(
            days = data.foodStreak,
            label = "FOOD",
            lit = data.foodLoggedToday,
            status = data.foodStatus,
            statusColor = if (data.foodLoggedToday) NocturneColors.Accent300 else NocturneColors.Neutral500,
            modifier = GlanceModifier.fillMaxWidth(),
        )
        Spacer(GlanceModifier.height(12.dp))
        HorizontalDivider()
        Spacer(GlanceModifier.height(12.dp))
        StreakCount(
            days = data.workoutStreak,
            label = "WORKOUT",
            lit = data.workoutCoveredToday,
            status = data.workoutStatus,
            statusColor = if (data.workoutCoveredToday) NocturneColors.Accent300 else NocturneColors.Neutral500,
            modifier = GlanceModifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------- B · 4x1

@androidx.compose.runtime.Composable
private fun WideLayout(data: StreakWidgetData) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StreakCount(
            days = data.foodStreak,
            label = "FOOD",
            lit = data.foodLoggedToday,
            status = data.foodStatus,
            statusColor = if (data.foodLoggedToday) NocturneColors.Accent300 else NocturneColors.Neutral500,
            modifier = GlanceModifier.defaultWeight(),
        )
        VerticalDivider(height = 44.dp)
        StreakCount(
            days = data.workoutStreak,
            label = "WORKOUT",
            lit = data.workoutCoveredToday,
            status = data.workoutStatus,
            statusColor = if (data.workoutCoveredToday) NocturneColors.Accent300 else NocturneColors.Neutral500,
            modifier = GlanceModifier.defaultWeight(),
        )
    }
}

// ---------------------------------------------------------------- C · 4x2

/**
 * Spacing here is child padding, not Spacers between children: a Glance
 * container renders only its first 10 children, and the Spacer-separated
 * version came to 11 — which silently dropped the log-action row.
 */
@androidx.compose.runtime.Composable
private fun FullLayout(data: StreakWidgetData, showActions: Boolean) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "SECOND BRAIN",
                style = TextStyle(color = ColorProvider(NocturneColors.Accent300), fontSize = 11.sp),
            )
            Spacer(GlanceModifier.defaultWeight())
            Image(
                provider = ImageProvider(R.drawable.ic_cloud_check),
                contentDescription = null,
                colorFilter = ColorFilter.tint(ColorProvider(NocturneColors.Neutral500)),
                modifier = GlanceModifier.size(14.dp),
            )
            Spacer(GlanceModifier.width(6.dp))
            Text(
                "${DATE_FORMAT.format(data.today)} · ${syncLabel(data.lastSyncedAt)}",
                style = TextStyle(color = ColorProvider(NocturneColors.Neutral500), fontSize = 11.sp),
            )
        }

        // The gap is a Spacer, not padding inside the weighted modifier:
        // padding is taken out of the weighted child's own width, which made
        // the left tile narrower than the right and ellipsized its labels.
        Row(modifier = GlanceModifier.fillMaxWidth().padding(bottom = 10.dp)) {
            StreakTile(
                days = data.foodStreak,
                label = "FOOD",
                lit = data.foodLoggedToday,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(10.dp))
            StreakTile(
                days = data.workoutStreak,
                label = "WORKOUT",
                lit = data.workoutCoveredToday,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        // The design pairs these side by side at 320dp; the real widget tops
        // out at 280dp on a portrait phone, so they stack instead.
        LastSevenStrip(data.lastSevenDaysLogged, GlanceModifier.padding(bottom = 10.dp))

        // No bottom margin: it's the last element on the two-row placement,
        // and on the taller one the weighted spacers below own the spacing.
        GraceBar(data.workoutGraceUsed)

        if (showActions) {
            // Takes the leftover height so the actions can sit against the
            // bottom edge instead of leaving a gap under them.
            TodayRowAndActions(data, GlanceModifier.defaultWeight())
        }
    }
}

/** The 4x2-and-taller extras: today's summary plus the three log actions. */
@androidx.compose.runtime.Composable
private fun TodayRowAndActions(data: StreakWidgetData, modifier: GlanceModifier = GlanceModifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Three equal-weight spacers — above the TODAY row, between it and
        // the actions, and below them — so the leftover height is shared
        // evenly rather than pooling in one gap.
        Spacer(GlanceModifier.defaultWeight())

        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(NocturneColors.Background)
                .cornerRadius(14.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "TODAY",
                maxLines = 1,
                style = TextStyle(color = ColorProvider(NocturneColors.Neutral500), fontSize = 10.sp),
                modifier = GlanceModifier.padding(end = 12.dp),
            )
            Text(
                data.todayMealsLabel,
                maxLines = 1,
                style = TextStyle(color = ColorProvider(NocturneColors.Neutral300), fontSize = 12.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
            Text(
                if (data.workoutCoveredToday) "Workout done" else "No workout",
                maxLines = 1,
                style = TextStyle(color = ColorProvider(NocturneColors.Neutral500), fontSize = 12.sp),
            )
        }

        Spacer(GlanceModifier.defaultWeight())

        Row(modifier = GlanceModifier.fillMaxWidth()) {
            // Short labels: three icon+text buttons at the design's wording
            // overflow a 272dp card.
            LogAction(
                "Food",
                R.drawable.ic_fork_knife,
                MainActivity.OPEN_LOG_FOOD,
                accented = true,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(8.dp))
            LogAction(
                "Workout",
                R.drawable.ic_barbell,
                MainActivity.OPEN_LOG_WORKOUT,
                accented = true,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(GlanceModifier.width(8.dp))
            LogAction(
                "Rest",
                R.drawable.ic_moon,
                MainActivity.OPEN_LOG_REST,
                accented = false,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        Spacer(GlanceModifier.defaultWeight())
    }
}

// ------------------------------------------------------------------ parts

/**
 * Flame + count + label, optionally with a status line. The flame's tint is
 * the whole today/not-today signal: accent when today is covered,
 * neutral-700 when it isn't.
 */
@androidx.compose.runtime.Composable
private fun StreakCount(
    days: Int,
    label: String,
    lit: Boolean,
    modifier: GlanceModifier = GlanceModifier,
    status: String? = null,
    statusColor: Color = NocturneColors.Neutral500,
    countSize: androidx.compose.ui.unit.TextUnit = 32.sp,
    iconSize: androidx.compose.ui.unit.Dp = 30.dp,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Flame(lit, iconSize)
        Spacer(GlanceModifier.width(11.dp))
        Column {
            CountLine(days, countSize, if (status == null) "d" else "days")
            Text(label, maxLines = 1, style = TextStyle(color = ColorProvider(NocturneColors.Neutral400), fontSize = 11.sp))
            if (status != null) {
                Text(status, maxLines = 1, style = TextStyle(color = ColorProvider(statusColor), fontSize = 11.sp))
            }
        }
    }
}

/** The 4x2 variant's inset tile — same content on the darker bg ground. */
@androidx.compose.runtime.Composable
private fun StreakTile(days: Int, label: String, lit: Boolean, modifier: GlanceModifier = GlanceModifier) {
    Row(
        modifier = modifier
            .background(NocturneColors.Background)
            .cornerRadius(16.dp)
            // Tighter than the design's 320dp tile: at 272dp the card gives
            // each tile ~125dp, and 14dp insets + a 30dp flame left too
            // little for "days" and "WORKOUT" to render unellipsized.
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Flame(lit, 24.dp)
        Spacer(GlanceModifier.width(9.dp))
        Column {
            CountLine(days, 28.sp, "days")
            Text(label, maxLines = 1, style = TextStyle(color = ColorProvider(NocturneColors.Neutral400), fontSize = 11.sp))
        }
    }
}

@androidx.compose.runtime.Composable
private fun Flame(lit: Boolean, size: androidx.compose.ui.unit.Dp) {
    Image(
        provider = ImageProvider(R.drawable.ic_fire),
        contentDescription = null,
        colorFilter = ColorFilter.tint(
            ColorProvider(if (lit) NocturneColors.Accent else NocturneColors.Neutral700),
        ),
        modifier = GlanceModifier.size(size),
    )
}

@androidx.compose.runtime.Composable
private fun CountLine(days: Int, countSize: androidx.compose.ui.unit.TextUnit, unit: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            "$days",
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(NocturneColors.Text),
                fontSize = countSize,
                fontWeight = FontWeight.Medium,
            ),
            modifier = GlanceModifier.padding(end = 4.dp),
        )
        // maxLines matters: without it a narrow tile breaks "days" across
        // two lines as "day" / "s".
        Text(
            unit,
            maxLines = 1,
            style = TextStyle(color = ColorProvider(NocturneColors.Neutral500), fontSize = 11.sp),
        )
    }
}

/**
 * Seven fixed cells, oldest first. Today's cell takes the full accent.
 *
 * Gaps are per-cell padding rather than interleaved Spacers: a Glance
 * container only renders its first 10 children, and label + spacer + 7
 * cells + 6 spacers is 15 — which silently truncated the strip to 4 dots.
 */
@androidx.compose.runtime.Composable
private fun LastSevenStrip(days: List<Boolean>, modifier: GlanceModifier = GlanceModifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "LAST 7",
            maxLines = 1,
            style = TextStyle(color = ColorProvider(NocturneColors.Neutral500), fontSize = 10.sp),
            modifier = GlanceModifier.padding(end = 8.dp),
        )
        days.forEachIndexed { index, logged ->
            val isToday = index == days.lastIndex
            val fill = when {
                isToday && logged -> NocturneColors.Accent
                logged -> NocturneColors.Accent700
                else -> NocturneColors.Neutral800
            }
            Box(
                GlanceModifier
                    .padding(end = if (index == days.lastIndex) 0.dp else 4.dp)
                    .size(8.dp)
                    .background(fill)
                    .cornerRadius(2.dp),
            ) {}
        }
    }
}

@androidx.compose.runtime.Composable
private fun GraceBar(used: Int, modifier: GlanceModifier = GlanceModifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                "Grace days used",
                style = TextStyle(color = ColorProvider(NocturneColors.Neutral400), fontSize = 11.sp),
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                "$used of ${StreakWidgetData.WORKOUT_GRACE_DAYS}",
                style = TextStyle(color = ColorProvider(NocturneColors.Accent300), fontSize = 11.sp),
            )
        }
        Spacer(GlanceModifier.height(5.dp))
        LinearProgressIndicator(
            progress = used.toFloat() / StreakWidgetData.WORKOUT_GRACE_DAYS,
            modifier = GlanceModifier.fillMaxWidth().height(6.dp),
            color = ColorProvider(NocturneColors.Accent),
            backgroundColor = ColorProvider(NocturneColors.Neutral800),
        )
    }
}

/**
 * Glance can't draw a 1dp outline, so the design's outlined buttons become
 * a tinted fill from the accent ramp's dark steps — the readme's guidance
 * for tinted fills on this ground.
 */
@androidx.compose.runtime.Composable
private fun LogAction(
    label: String,
    iconRes: Int,
    target: String,
    accented: Boolean,
    modifier: GlanceModifier = GlanceModifier,
) {
    val tint = if (accented) NocturneColors.Accent200 else NocturneColors.Neutral400
    Row(
        modifier = modifier
            .background(if (accented) NocturneColors.Accent900 else NocturneColors.Neutral900)
            .cornerRadius(12.dp)
            .clickable(openAppAction(target))
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(tint)),
            modifier = GlanceModifier.size(15.dp),
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(label, maxLines = 1, style = TextStyle(color = ColorProvider(tint), fontSize = 12.sp))
    }
}

@androidx.compose.runtime.Composable
private fun HorizontalDivider() {
    Box(
        GlanceModifier
            .fillMaxWidth()
            .height(1.dp)
            .background(NocturneColors.Neutral800),
    ) {}
}

@androidx.compose.runtime.Composable
private fun VerticalDivider(height: androidx.compose.ui.unit.Dp) {
    Box(
        GlanceModifier
            .width(1.dp)
            .height(height)
            .background(NocturneColors.Neutral800),
    ) {}
}

@androidx.compose.runtime.Composable
private fun openAppAction(target: String) =
    androidx.glance.appwidget.action.actionStartActivity(
        MainActivity.deepLink(LocalContext.current, target),
    )

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM")

private fun syncLabel(lastSyncedAt: Instant?): String {
    if (lastSyncedAt == null) return "not synced"
    val minutes = Duration.between(lastSyncedAt, Instant.now()).toMinutes()
    return when {
        minutes < 1 -> "synced just now"
        minutes < 60 -> "synced ${minutes}m ago"
        minutes < 24 * 60 -> "synced ${minutes / 60}h ago"
        else -> "synced ${minutes / (24 * 60)}d ago"
    }
}
