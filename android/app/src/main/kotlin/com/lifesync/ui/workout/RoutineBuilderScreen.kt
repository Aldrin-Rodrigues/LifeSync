package com.lifesync.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lifesync.data.Exercise
import com.lifesync.data.MuscleGroup
import com.lifesync.ui.theme.NocturneColors
import kotlin.math.roundToInt

/**
 * A row being edited in the builder. [key] is stable for the lifetime of the
 * edit session so reorder animations and drag tracking don't confuse rows —
 * it is the `routine_exercises` id for a saved row and a negative counter for
 * one added in this session.
 */
data class BuilderExercise(
    val key: Long,
    val exerciseId: Long,
    val name: String,
    val muscleGroup: MuscleGroup,
    val targetSets: Int,
)

/**
 * Artboard 2b — Routine Builder.
 *
 * Draft state lives here, not in Room: a routine is only written on Save, the
 * same way the food log holds a draft until the user commits it. That is the
 * one place in the workout surface where Room isn't the live source of truth,
 * and it is deliberate — an abandoned edit should leave nothing behind.
 */
@Composable
fun RoutineBuilderScreen(
    initialName: String,
    initialExercises: List<BuilderExercise>,
    library: List<Exercise>,
    onBack: () -> Unit,
    onSave: (name: String, exercises: List<BuilderExercise>) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    val exercises = remember { mutableStateListOf<BuilderExercise>().apply { addAll(initialExercises) } }
    var pickerOpen by remember { mutableStateOf(false) }
    var nextKey by remember { mutableStateOf(-1L) }

    BackHandler(onBack = onBack)

    Column(modifier = Modifier.fillMaxSize()) {
        WorkoutNavBar(
            title = if (initialExercises.isEmpty() && initialName.isBlank()) "New Routine" else "Edit Routine",
            onBack = onBack,
            action = {
                AccentTextAction(
                    "Save",
                    onClick = { onSave(name.trim().ifBlank { "Untitled routine" }, exercises.toList()) },
                    fontSize = 14.sp,
                )
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = WorkoutGutter)
                .padding(top = Space4, bottom = WorkoutGutter),
            verticalArrangement = Arrangement.spacedBy(Space4),
        ) {
            RoutineNameField(name, onChange = { name = it })

            ReorderableExerciseList(
                exercises = exercises,
                onMove = { from, to -> exercises.add(to, exercises.removeAt(from)) },
                onSetsChange = { index, sets ->
                    exercises[index] = exercises[index].copy(targetSets = sets)
                },
                onRemove = { index -> exercises.removeAt(index) },
            )

            PrimaryBlockButton(
                "Add Exercise",
                onClick = { pickerOpen = true },
                icon = Icons.Filled.Add,
            )
        }
    }

    if (pickerOpen) {
        ExercisePicker(
            library = library,
            onDismiss = { pickerOpen = false },
            onPick = { exercise ->
                exercises += BuilderExercise(
                    key = nextKey,
                    exerciseId = exercise.id,
                    name = exercise.name,
                    muscleGroup = exercise.muscleGroup,
                    targetSets = DEFAULT_TARGET_SETS,
                )
                nextKey -= 1
                pickerOpen = false
            },
        )
    }
}

/** `.namefield` — a heading-sized field on a single bottom rule. */
@Composable
private fun RoutineNameField(name: String, onChange: (String) -> Unit) {
    Column {
        BasicTextField(
            value = name,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                color = NocturneColors.Text,
                fontSize = 21.sp,
                fontWeight = FontWeight.Medium,
            ),
            cursorBrush = SolidColor(NocturneColors.Accent),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
            decorationBox = { inner ->
                if (name.isEmpty()) {
                    Text(
                        "Routine name",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Medium,
                        color = NocturneColors.Neutral600,
                    )
                }
                inner()
            },
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(NocturneColors.Neutral700))
    }
}

/**
 * The `.exrow` list with long-press drag reordering.
 *
 * Rows are uniform height and a routine is short, so this tracks a single
 * dragged index against a measured row pitch and swaps neighbours as the
 * pointer passes them — no reorderable-list dependency for what is one screen's
 * worth of behaviour.
 */
@Composable
private fun ReorderableExerciseList(
    exercises: List<BuilderExercise>,
    onMove: (from: Int, to: Int) -> Unit,
    onSetsChange: (index: Int, sets: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
) {
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var rowPitchPx by remember { mutableStateOf(0f) }
    val gapPx = with(LocalDensity.current) { Space3.toPx() }

    Column(verticalArrangement = Arrangement.spacedBy(Space3)) {
        exercises.forEachIndexed { index, exercise ->
            val isDragging = draggingIndex == index
            ExerciseRow(
                exercise = exercise,
                onSetsChange = { onSetsChange(index, it) },
                onRemove = { onRemove(index) },
                modifier = Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .offset { IntOffset(0, if (isDragging) dragOffset.roundToInt() else 0) }
                    .onSizeChanged { rowPitchPx = it.height + gapPx },
                dragModifier = Modifier.pointerInput(index, exercises.size) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { draggingIndex = index; dragOffset = 0f },
                        onDragEnd = { draggingIndex = null; dragOffset = 0f },
                        onDragCancel = { draggingIndex = null; dragOffset = 0f },
                        onDrag = { change, amount ->
                            change.consume()
                            val current = draggingIndex ?: return@detectDragGesturesAfterLongPress
                            dragOffset += amount.y
                            if (rowPitchPx <= 0f) return@detectDragGesturesAfterLongPress
                            // Swap once the row has travelled a full pitch, then
                            // rebase the offset so the drag stays under the finger.
                            val steps = (dragOffset / rowPitchPx).roundToInt()
                            if (steps != 0) {
                                val target = (current + steps).coerceIn(0, exercises.lastIndex)
                                if (target != current) {
                                    onMove(current, target)
                                    draggingIndex = target
                                    dragOffset -= (target - current) * rowPitchPx
                                }
                            }
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun ExerciseRow(
    exercise: BuilderExercise,
    onSetsChange: (Int) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(NocturneColors.Neutral800, RoundedCornerShape(RadiusMd))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Icon(
            Icons.Filled.DragIndicator,
            contentDescription = "Reorder",
            tint = NocturneColors.Neutral400,
            modifier = Modifier.size(16.dp).then(dragModifier),
        )
        MuscleGroupIcon(exercise.muscleGroup)
        Column(modifier = Modifier.weight(1f)) {
            Text(exercise.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                exercise.muscleGroup.label,
                fontSize = 10.5.sp,
                color = NocturneColors.Neutral400,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        SetsStepper(exercise.targetSets, onSetsChange)
        Icon(
            Icons.Filled.Close,
            contentDescription = "Remove ${exercise.name}",
            tint = NocturneColors.Neutral400,
            modifier = Modifier
                .size(15.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onRemove,
                ),
        )
    }
}

/** `.stepper` — 22dp square −/+ keys around the target-set count. */
@Composable
private fun SetsStepper(sets: Int, onChange: (Int) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        StepperKey("−", enabled = sets > MIN_TARGET_SETS) { onChange(sets - 1) }
        Text(
            "$sets",
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(14.dp),
        )
        StepperKey("+", enabled = sets < MAX_TARGET_SETS) { onChange(sets + 1) }
    }
}

@Composable
private fun StepperKey(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(NocturneColors.Neutral700)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = if (enabled) NocturneColors.Text else NocturneColors.Neutral600,
        )
    }
}

private const val DEFAULT_TARGET_SETS = 3
private const val MIN_TARGET_SETS = 1
private const val MAX_TARGET_SETS = 20
