package com.lifesync.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.data.Exercise
import com.lifesync.data.MuscleGroup
import com.lifesync.data.SetEntry
import com.lifesync.ui.theme.NocturneColors

/**
 * Display-only input unit for the weight column. Storage stays `SetEntry.weightKg`
 * (architecture.md) — this only governs how a typed number is interpreted and how
 * a stored kg value is shown, converting at the UI boundary in both directions.
 */
private enum class WeightUnit { KG, LBS }

private const val KG_PER_LB = 0.45359237

private fun WeightUnit.label(): String = if (this == WeightUnit.LBS) "LBS" else "KG"

private fun kgToDisplay(kg: Double, unit: WeightUnit): Double =
    if (unit == WeightUnit.LBS) kg / KG_PER_LB else kg

private fun displayToKg(value: Double, unit: WeightUnit): Double =
    if (unit == WeightUnit.LBS) value * KG_PER_LB else value

private fun displayWeight(kg: Double, unit: WeightUnit): String = trimWeight(kgToDisplay(kg, unit))

/** One exercise in the running session, with whatever sets have been completed so far. */
data class SessionExerciseUi(
    val sessionExerciseId: Long,
    val name: String,
    val muscleGroup: MuscleGroup,
    val targetSets: Int,
    val completed: List<SetEntry>,
)

/**
 * Artboard 3a — Active Session.
 *
 * Three exits, and they mean different things:
 *  - **✕** leaves the session running. It stays open, keeps its streak credit,
 *    and is picked up again from Room; nothing is lost.
 *  - **Finish** closes it (`endedAt`) and makes it eligible for export.
 *  - **Discard Workout** deletes it outright. Only reachable while the session
 *    is open, so nothing has reached Sheets yet (architecture.md §5).
 *
 * Only *completed* sets are rows in `set_entries`. What's typed into an
 * unchecked row is draft state held here and deliberately not persisted —
 * checking the box is the commit.
 */
@Composable
fun ActiveSessionScreen(
    title: String,
    exercises: List<SessionExerciseUi>,
    library: List<Exercise>,
    onClose: () -> Unit,
    onFinish: () -> Unit,
    onDiscard: () -> Unit,
    onCompleteSet: (sessionExerciseId: Long, setNumber: Int, weightKg: Double?, reps: Int) -> Unit,
    onUncompleteSet: (sessionExerciseId: Long, setNumber: Int) -> Unit,
    onAddExercise: (Exercise) -> Unit,
) {
    // Text typed into unchecked rows, keyed by exercise + set number.
    val weightDrafts = remember { mutableStateMapOf<String, String>() }
    val repsDrafts = remember { mutableStateMapOf<String, String>() }
    // Rows added beyond the target via "Add Set".
    val extraRows = remember { mutableStateMapOf<Long, Int>() }
    var pickerOpen by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    // Input/display unit for the weight column. Storage and export stay kg
    // (architecture.md) — this is a UI-only convenience, not persisted.
    var weightUnit by rememberSaveable { mutableStateOf(WeightUnit.KG) }

    // ✕ and system Back agree: both leave the session running.
    BackHandler(onBack = onClose)

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(WorkoutGutter - 6.dp, 16.dp, WorkoutGutter, 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Leave workout running", modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(Space3 - 6.dp))
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            FinishPill(onClick = onFinish)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = WorkoutGutter),
            contentPadding = PaddingValues(top = Space4, bottom = WorkoutGutter),
            verticalArrangement = Arrangement.spacedBy(Space4),
        ) {
            items(exercises, key = { it.sessionExerciseId }) { exercise ->
                ExerciseSection(
                    exercise = exercise,
                    extraRows = extraRows[exercise.sessionExerciseId] ?: 0,
                    weightDrafts = weightDrafts,
                    repsDrafts = repsDrafts,
                    weightUnit = weightUnit,
                    onToggleWeightUnit = {
                        weightUnit = if (weightUnit == WeightUnit.KG) WeightUnit.LBS else WeightUnit.KG
                    },
                    onAddSet = {
                        extraRows[exercise.sessionExerciseId] =
                            (extraRows[exercise.sessionExerciseId] ?: 0) + 1
                    },
                    onCompleteSet = onCompleteSet,
                    onUncompleteSet = onUncompleteSet,
                )
            }

            item {
                GhostBlockButton("Add Exercise", onClick = { pickerOpen = true }, icon = Icons.Filled.Add)
            }

            item {
                Text(
                    "Discard Workout",
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { confirmDiscard = true }
                        .padding(vertical = 10.dp),
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                    color = NocturneColors.Neutral500,
                )
            }
        }
    }

    if (pickerOpen) {
        ExercisePicker(
            library = library,
            onDismiss = { pickerOpen = false },
            onPick = { onAddExercise(it); pickerOpen = false },
        )
    }

    // Not in the canvas. Discard destroys logged sets with no undo and sits one
    // tap from Finish, so it asks first.
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = NocturneColors.Surface,
            title = { Text("Discard this workout?") },
            text = {
                Text(
                    "Every set you've logged in this session is deleted, and the " +
                        "workout stops counting toward your streak. This can't be undone.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onDiscard() }) {
                    Text("Discard", color = NocturneColors.Warning)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text("Keep going", color = NocturneColors.Accent300)
                }
            },
        )
    }
}

/** `.pillbtn` — the rounded accent outline carrying Finish. */
@Composable
private fun FinishPill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .border(1.5.dp, NocturneColors.Accent300, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    ) {
        Text(
            "Finish",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = NocturneColors.Accent100,
        )
    }
}

/** `.exsec` — one exercise's header, set table, and Add Set. */
@Composable
private fun ExerciseSection(
    exercise: SessionExerciseUi,
    extraRows: Int,
    weightDrafts: MutableMap<String, String>,
    repsDrafts: MutableMap<String, String>,
    weightUnit: WeightUnit,
    onToggleWeightUnit: () -> Unit,
    onAddSet: () -> Unit,
    onCompleteSet: (Long, Int, Double?, Int) -> Unit,
    onUncompleteSet: (Long, Int) -> Unit,
) {
    val highestCompleted = exercise.completed.maxOfOrNull { it.setNumber } ?: 0
    // Always one blank row past the last completed set, so there is somewhere
    // to log the next one without reaching for Add Set first.
    val rowCount = maxOf(exercise.targetSets, highestCompleted + 1) + extraRows

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MuscleGroupIcon(exercise.muscleGroup, modifier = Modifier.size(28.dp))
            Text(exercise.name, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
        }

        SetHeaderRow(weightUnit = weightUnit, onToggleWeightUnit = onToggleWeightUnit)

        for (setNumber in 1..rowCount) {
            val entry = exercise.completed.firstOrNull { it.setNumber == setNumber }
            val key = "${exercise.sessionExerciseId}:$setNumber"
            SetRow(
                setNumber = setNumber,
                entry = entry,
                weightUnit = weightUnit,
                weightText = weightDrafts[key] ?: prefillWeight(exercise, setNumber, weightUnit),
                repsText = repsDrafts[key] ?: prefillReps(exercise, setNumber),
                onWeightChange = { weightDrafts[key] = it },
                onRepsChange = { repsDrafts[key] = it },
                onToggle = {
                    if (entry != null) {
                        // Keep the values on screen after unchecking, so the row
                        // can be corrected and re-checked rather than retyped.
                        weightDrafts[key] = entry.weightKg?.let { displayWeight(it, weightUnit) }.orEmpty()
                        repsDrafts[key] = entry.reps.toString()
                        onUncompleteSet(exercise.sessionExerciseId, setNumber)
                    } else {
                        val reps = (repsDrafts[key] ?: prefillReps(exercise, setNumber)).toIntOrNull()
                        if (reps != null && reps > 0) {
                            // Blank weight is bodyweight, which is NULL — a real
                            // distinction from 0.0 (architecture.md §3). Typed value
                            // is in whichever unit is selected; stored value is
                            // always kg (architecture.md).
                            val weight = (weightDrafts[key] ?: prefillWeight(exercise, setNumber, weightUnit))
                                .trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                                ?.let { displayToKg(it, weightUnit) }
                            onCompleteSet(exercise.sessionExerciseId, setNumber, weight, reps)
                        }
                    }
                },
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onAddSet,
                )
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = null,
                tint = NocturneColors.Neutral400,
                modifier = Modifier.size(11.dp),
            )
            Text("Add Set", fontSize = 12.5.sp, color = NocturneColors.Neutral400)
        }
    }
}

/** `.sethead` — SET / KG|LBS / REPS over the grid. The weight unit doubles as a toggle. */
@Composable
private fun SetHeaderRow(weightUnit: WeightUnit, onToggleWeightUnit: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeaderCell("SET", Modifier.width(28.dp))
        HeaderCell(
            weightUnit.label(),
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onToggleWeightUnit),
            color = NocturneColors.Accent300,
        )
        HeaderCell("REPS", Modifier.weight(1f))
        Spacer(Modifier.width(30.dp))
    }
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier, color: Color = NocturneColors.Neutral400) {
    Text(
        text,
        modifier = modifier,
        fontSize = 10.sp,
        letterSpacing = 0.8.sp,
        color = color,
    )
}

/** `.setrow`, with the `.done` treatment once the set is committed. */
@Composable
private fun SetRow(
    setNumber: Int,
    entry: SetEntry?,
    weightUnit: WeightUnit,
    weightText: String,
    repsText: String,
    onWeightChange: (String) -> Unit,
    onRepsChange: (String) -> Unit,
    onToggle: () -> Unit,
) {
    val done = entry != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (done) NocturneColors.Neutral700 else NocturneColors.Neutral800,
                RoundedCornerShape(8.dp),
            )
            .padding(start = 8.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "$setNumber",
            modifier = Modifier.width(28.dp),
            fontSize = 13.sp,
            color = NocturneColors.Neutral300,
        )
        SetCell(
            value = entry?.weightKg?.let { displayWeight(it, weightUnit) } ?: if (done) "" else weightText,
            onChange = onWeightChange,
            enabled = !done,
            done = done,
            placeholder = "–",
            modifier = Modifier.weight(1f),
        )
        SetCell(
            value = entry?.reps?.toString() ?: repsText,
            onChange = onRepsChange,
            enabled = !done,
            done = done,
            placeholder = "",
            modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.width(30.dp), contentAlignment = Alignment.Center) {
            CheckButton(done = done, onClick = onToggle)
        }
    }
}

/**
 * A weight or reps cell. A committed set is not editable in place — uncheck it
 * first, which is also what makes "rows exist only for sets that happened" hold
 * without a separate edit path.
 */
@Composable
private fun SetCell(
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    done: Boolean,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    BasicTextField(
        value = value,
        onValueChange = { typed -> onChange(typed.filter { it.isDigit() || it == '.' }) },
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(
            color = if (done) NocturneColors.Neutral300 else NocturneColors.Text,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(NocturneColors.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
            .clip(shape)
            .background(NocturneColors.Neutral900)
            .border(1.dp, if (done) NocturneColors.Neutral800 else NocturneColors.Neutral700, shape)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.Center) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, fontSize = 13.sp, color = NocturneColors.Neutral600)
                }
                inner()
            }
        },
    )
}

/** `.checkbtn` — the commit. Filled accent once the set is stored. */
@Composable
private fun CheckButton(done: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (done) NocturneColors.Accent300 else Color.Transparent)
            .border(1.5.dp, if (done) NocturneColors.Accent300 else NocturneColors.Neutral500, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (done) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "Completed — tap to undo",
                tint = NocturneColors.Neutral900,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** `.btn.btn-ghost.btn-block` — accent text, no border. */
@Composable
private fun GhostBlockButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusMd))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NocturneColors.Accent, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = NocturneColors.Accent)
    }
}

/**
 * An unchecked row starts from the last set actually logged for this exercise,
 * which is what you usually repeat. Empty when there's nothing to copy.
 */
private fun prefillWeight(exercise: SessionExerciseUi, setNumber: Int, weightUnit: WeightUnit): String =
    lastBefore(exercise, setNumber)?.weightKg?.let { displayWeight(it, weightUnit) }.orEmpty()

private fun prefillReps(exercise: SessionExerciseUi, setNumber: Int): String =
    lastBefore(exercise, setNumber)?.reps?.toString().orEmpty()

private fun lastBefore(exercise: SessionExerciseUi, setNumber: Int): SetEntry? =
    exercise.completed.filter { it.setNumber < setNumber }.maxByOrNull { it.setNumber }

/** 60.0 -> "60", 62.5 -> "62.5". Trailing ".0" is noise in a narrow cell. */
private fun trimWeight(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
