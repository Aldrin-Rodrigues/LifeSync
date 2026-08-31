package com.lifesync.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifesync.ui.theme.NocturneColors

/**
 * A workout left running. ✕ on the session screen means "leave this going", so
 * Workout Home has to offer a way back in — without it the session is
 * unreachable, still holding streak credit, until the midnight auto-close.
 * Not in the canvas; built from the same card parts as a routine.
 */
data class ActiveSessionSummary(
    val sessionId: Long,
    val title: String,
    val setCount: Int,
)

/** One routine card's worth of data: the name plus its comma-joined exercise preview. */
data class RoutineSummary(
    val id: Long,
    val name: String,
    val exercisePreview: String,
)

/**
 * Artboard 2a — Workout Home.
 *
 * "Start Empty Workout" sits above the routine list, and each routine card
 * carries its own "Start Routine". Both are wired to callbacks here; the
 * session they start is W3.
 */
@Composable
fun WorkoutHomeScreen(
    routines: List<RoutineSummary>,
    activeSession: ActiveSessionSummary?,
    onBack: () -> Unit,
    onStartEmpty: () -> Unit,
    onStartRoutine: (Long) -> Unit,
    onResumeSession: (Long) -> Unit,
    onNewRoutine: () -> Unit,
    onEditRoutine: (Long) -> Unit,
) {
    // No back stack — without this, Back exits the app from a pushed screen.
    BackHandler(onBack = onBack)

    var blockedStart by remember { mutableStateOf(false) }

    // Starting while one is running would stack a second session, each holding
    // its own streak credit and its own unexported raw row. One at a time.
    fun guardedStart(start: () -> Unit) {
        if (activeSession != null) blockedStart = true else start()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        WorkoutNavBar(title = "Workout", onBack = onBack)

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = WorkoutGutter),
            contentPadding = PaddingValues(top = Space4, bottom = WorkoutGutter),
            verticalArrangement = Arrangement.spacedBy(Space4),
        ) {
            if (activeSession != null) {
                item {
                    ResumeCard(
                        session = activeSession,
                        onResume = { onResumeSession(activeSession.sessionId) },
                    )
                }
            }

            item {
                PrimaryBlockButton("Start Empty Workout", onClick = { guardedStart(onStartEmpty) })
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionLabel("Routines")
                    AccentTextAction("New Routine", onClick = onNewRoutine, icon = Icons.Filled.Add)
                }
            }

            if (routines.isEmpty()) {
                item { NoRoutinesCard(onNewRoutine = onNewRoutine) }
            } else {
                items(routines, key = { it.id }) { routine ->
                    RoutineCard(
                        routine = routine,
                        onStart = { guardedStart { onStartRoutine(routine.id) } },
                        onEdit = { onEditRoutine(routine.id) },
                    )
                }
            }
        }
    }

    if (blockedStart && activeSession != null) {
        AlertDialog(
            onDismissRequest = { blockedStart = false },
            containerColor = NocturneColors.Surface,
            title = { Text("Workout already in progress") },
            text = {
                Text(
                    "\"${activeSession.title}\" is still running. Resume it, or finish " +
                        "or discard it from inside, before starting another.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { blockedStart = false; onResumeSession(activeSession.sessionId) },
                ) {
                    Text("Resume", color = NocturneColors.Accent300)
                }
            },
            dismissButton = {
                TextButton(onClick = { blockedStart = false }) {
                    Text("Cancel", color = NocturneColors.Neutral400)
                }
            },
        )
    }
}

/**
 * `.card.rcard` — name, comma-separated exercise preview, and the start action.
 *
 * Tapping the card body opens the builder. The canvas has no explicit edit
 * affordance, and a routine you can create but never revise would be a strange
 * thing to ship; the whole card minus the button is the target.
 */
@Composable
private fun RoutineCard(routine: RoutineSummary, onStart: () -> Unit, onEdit: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nocturneCard()
            .clickable(onClick = onEdit)
            .padding(Space3),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(routine.name, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (routine.exercisePreview.isNotBlank()) {
            Text(
                routine.exercisePreview,
                fontSize = 12.5.sp,
                lineHeight = 17.5.sp,
                color = NocturneColors.Neutral300,
            )
        }
        PrimaryBlockButton("Start Routine", onClick = onStart)
    }
}

/**
 * The canvas draws this card *after* three routines, reading as a standing
 * prompt. It's shown only when there are no routines: the section header
 * already carries a "New Routine" action, so a permanent second copy of the
 * same CTA would be redundant rather than helpful.
 */
@Composable
private fun NoRoutinesCard(onNewRoutine: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nocturneCard()
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("No routines yet", fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(
            "Build one from scratch and it'll show up here, ready to start in one tap.",
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            color = NocturneColors.Text.copy(alpha = 0.8f),
        )
        SecondaryButton("+ New Routine", onClick = onNewRoutine, modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * The way back into a running session. Sits above everything else because a
 * workout in progress is the only thing on this screen that is time-sensitive.
 */
@Composable
private fun ResumeCard(session: ActiveSessionSummary, onResume: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nocturneCard()
            .clickable(onClick = onResume)
            .padding(Space3),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel("In progress")
        Text(session.title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(
            if (session.setCount == 1) "1 set logged" else "${session.setCount} sets logged",
            fontSize = 12.5.sp,
            color = NocturneColors.Neutral300,
        )
        PrimaryBlockButton("Resume Workout", onClick = onResume)
    }
}
