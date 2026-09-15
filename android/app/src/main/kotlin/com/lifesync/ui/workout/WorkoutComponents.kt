package com.lifesync.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChangeHistory
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Rowing
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.MuscleGroup
import com.lifesync.ui.theme.NocturneColors

/**
 * Shared pieces of the Workout surface, ported from the Nocturne canvas
 * (`Canvas.dc.html`, artboards 2a/2b).
 *
 * Token mapping, so the next person doesn't have to re-derive it:
 *   --space-3 = 8.4dp, --space-4 = 11.2dp, --radius-md = 8dp
 *   .btn-primary is an *outlined* button in Nocturne — accent border and
 *   accent text on a transparent ground, not a filled accent block.
 */

/** `--space-3`. */
internal val Space3 = 8.4.dp

/** `--space-4`. The Workout body's gutter and inter-block gap. */
internal val Space4 = 11.2.dp

/** `.phone-body` uses an 18px side gutter, narrower than the 20dp elsewhere. */
internal val WorkoutGutter = 18.dp

/** `--radius-md`. */
internal val RadiusMd = 8.dp

/**
 * `.navbar` — back chevron, title, then whatever the screen puts on the right.
 * The title is left-aligned beside the chevron here, unlike the centred title
 * on the Log screens; that difference is in the canvas, not an oversight.
 */
@Composable
internal fun WorkoutNavBar(
    title: String,
    onBack: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(WorkoutGutter - 6.dp, 16.dp, WorkoutGutter, 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(Space3 - 6.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        action()
    }
}

/**
 * `.btn.btn-primary.btn-block`.
 *
 * The design system's own padding (`--space-2`, 5.6px vertical) yields a ~28dp
 * control. That is fine on a pointer and too small on a phone, so the height is
 * floored at 44dp — the visual treatment is the canvas's, the touch target is
 * Android's.
 */
@Composable
internal fun PrimaryBlockButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(RadiusMd)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(shape)
            .border(1.dp, NocturneColors.Accent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NocturneColors.Accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = NocturneColors.Accent)
    }
}

/** `.btn.btn-secondary` — divider-coloured border, ordinary text. */
@Composable
internal fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(RadiusMd)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(shape)
            .border(1.dp, NocturneColors.Divider, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** `.sectionhead .h` — the 11px uppercase tracking label. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier,
        fontSize = 11.sp,
        letterSpacing = 0.99.sp,
        fontWeight = FontWeight.SemiBold,
        color = NocturneColors.Neutral300,
    )
}

/** `.newroutine` / `.savelink` — a borderless accent-300 text action. */
@Composable
internal fun AccentTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NocturneColors.Accent300, modifier = Modifier.size(13.dp))
        }
        Text(text, fontSize = fontSize, fontWeight = FontWeight.Medium, color = NocturneColors.Accent300)
    }
}

/**
 * `.mgicon` — the 34dp rounded tile carrying a per-muscle-group glyph.
 *
 * The canvas draws Phosphor icons (`ph-person`, `ph-triangle`, `ph-hand-fist`,
 * `ph-list`) and is not internally consistent about which group gets which —
 * two chest rows carry different glyphs. These are the nearest Material
 * equivalents, assigned one per group so the mapping is at least predictable.
 * `Exercise` deliberately has no icon column: R.drawable ids aren't stable
 * across builds, so the glyph is derived rather than stored (architecture.md §3).
 */
@Composable
internal fun MuscleGroupIcon(group: MuscleGroup, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(34.dp)
            .background(NocturneColors.Neutral700, RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            iconFor(group),
            contentDescription = null,
            tint = NocturneColors.Accent300,
            modifier = Modifier.size(16.dp),
        )
    }
}

private fun iconFor(group: MuscleGroup): ImageVector = when (group) {
    MuscleGroup.CHEST -> Icons.Filled.Person
    MuscleGroup.BACK -> Icons.Filled.Rowing
    MuscleGroup.LEGS -> Icons.Filled.DirectionsWalk
    MuscleGroup.SHOULDERS -> Icons.Filled.ChangeHistory
    MuscleGroup.ARMS -> Icons.Filled.SportsMma
    MuscleGroup.CORE -> Icons.Filled.SelfImprovement
}

/** `.card` — surface ground, `--radius-md`, `--space-3` padding. */
internal fun Modifier.nocturneCard(): Modifier =
    background(NocturneColors.Surface, RoundedCornerShape(RadiusMd))
