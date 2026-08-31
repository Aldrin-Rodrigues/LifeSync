package com.lifesync.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.Exercise
import com.lifesync.data.MuscleGroup
import com.lifesync.ui.theme.NocturneColors

/**
 * The library picker behind "Add Exercise".
 *
 * Not drawn in `Canvas.dc.html` — the builder's Add action needs somewhere to
 * go, so this is assembled from the design system's own parts (surface sheet,
 * `.exrow` styling, the muscle-group tile) rather than invented. Grouped by
 * muscle group in [MuscleGroup] declaration order, which is the order the seed
 * library uses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExercisePicker(
    library: List<Exercise>,
    onDismiss: () -> Unit,
    onPick: (Exercise) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = NocturneColors.Surface,
        dragHandle = null,
    ) {
        Column(modifier = Modifier.fillMaxHeight(0.85f)) {
            Text(
                "Add Exercise",
                modifier = Modifier.padding(WorkoutGutter, 18.dp, WorkoutGutter, 4.dp),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(horizontal = WorkoutGutter),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(Space3),
            ) {
                MuscleGroup.entries.forEach { group ->
                    val inGroup = library.filter { it.muscleGroup == group }
                    if (inGroup.isEmpty()) return@forEach

                    item(key = "header-${group.wireValue}") {
                        SectionLabel(group.label, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                    }
                    items(inGroup, key = { it.id }) { exercise ->
                        PickerRow(exercise, onClick = { onPick(exercise) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(exercise: Exercise, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NocturneColors.Neutral800, RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        MuscleGroupIcon(exercise.muscleGroup)
        Text(exercise.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
