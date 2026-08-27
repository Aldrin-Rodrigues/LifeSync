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
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
    onLog: (EntryType, String, LocalTime, MealType?, Uri?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var entryType by remember { mutableStateOf(initialType) }
    var entryText by remember { mutableStateOf("") }
    var entryTime by remember { mutableStateOf(LocalTime.now()) }
    var timeEditing by remember { mutableStateOf(false) }
    var mealType by remember { mutableStateOf(MealType.BREAKFAST) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var photoSheetOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Holds the URI handed to the camera: TakePicture reports success/failure,
    // not the location it wrote to.
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) photoUri = pendingCaptureUri
        pendingCaptureUri = null
    }
    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { picked -> if (picked != null) photoUri = picked }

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

        PillToggle(
            options = listOf(EntryType.FOOD, EntryType.WORKOUT),
            selected = entryType,
            label = { if (it == EntryType.FOOD) "Food" else "Workout" },
            onSelect = { entryType = it },
            modifier = Modifier.fillMaxWidth().padding(20.dp, 10.dp, 20.dp, 14.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .background(NocturneColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp, 13.dp)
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
            JoinedSegments(
                options = MealType.entries,
                selected = mealType,
                label = { it.label },
                onSelect = { mealType = it },
                modifier = Modifier.fillMaxWidth().padding(20.dp, 14.dp, 20.dp, 12.dp),
            )
        }

        OutlinedTextField(
            value = entryText,
            onValueChange = { entryText = it },
            placeholder = { Text(if (entryType == EntryType.FOOD) "What did you eat?" else "What did you do?") },
            modifier = Modifier.fillMaxWidth().padding(20.dp, 14.dp).height(170.dp),
            shape = RoundedCornerShape(16.dp),
        )

        // Food only: a workout photo has nothing to contribute to extraction.
        if (entryType == EntryType.FOOD) {
            PhotoRow(
                photoUri = photoUri,
                onAdd = { photoSheetOpen = true },
                onRemove = { photoUri = null },
            )
        }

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
                            .background(NocturneColors.Surface, RoundedCornerShape(14.dp)),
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
                    onLog(
                        entryType,
                        entryText.trim(),
                        entryTime,
                        if (entryType == EntryType.FOOD) mealType else null,
                        photoUri.takeIf { entryType == EntryType.FOOD },
                    )
                }
            },
            enabled = entryText.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(20.dp, 12.dp, 20.dp, 20.dp).height(48.dp),
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NocturneColors.Accent),
        ) {
            Text("Save", fontSize = 15.sp)
        }
    }

    if (photoSheetOpen) {
        PhotoSourceSheet(
            onDismiss = { photoSheetOpen = false },
            onTakePhoto = {
                photoSheetOpen = false
                val target = MealPhoto.newCaptureUri(context)
                pendingCaptureUri = target
                takePhoto.launch(target)
            },
            onChooseFromGallery = {
                photoSheetOpen = false
                pickPhoto.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
        )
    }
}

/** The dashed "Add photo" affordance, or the attached thumbnail with a remove badge. */
@Composable
private fun PhotoRow(photoUri: Uri?, onAdd: () -> Unit, onRemove: () -> Unit) {
    if (photoUri == null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp, 0.dp, 20.dp, 4.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onAdd)
                .dashedBorder(NocturneColors.Neutral700, RoundedCornerShape(16.dp))
                .padding(16.dp, 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.PhotoCamera,
                contentDescription = null,
                tint = NocturneColors.Neutral600,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text("Add photo (optional)", fontSize = 14.sp, color = NocturneColors.Neutral500)
        }
    } else {
        Box(modifier = Modifier.padding(20.dp, 0.dp, 20.dp, 4.dp)) {
            val thumbnail = rememberThumbnail(photoUri)
            val frame = Modifier
                .padding(6.dp)
                .size(72.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, NocturneColors.Neutral800, RoundedCornerShape(14.dp))
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = "Attached meal photo",
                    contentScale = ContentScale.Crop,
                    modifier = frame,
                )
            } else {
                // Decoding failed or the image is gone; the entry still saves.
                Box(modifier = frame.background(NocturneColors.Neutral900))
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(NocturneColors.Surface)
                    .border(1.dp, NocturneColors.Neutral700, CircleShape)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Remove photo",
                    tint = NocturneColors.Neutral300,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSourceSheet(
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onChooseFromGallery: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NocturneColors.Surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(22.dp, 0.dp, 22.dp, 26.dp)) {
            Text("Add Photo", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(5.dp))
            // Deliberately not "stays on your device": the photo IS sent to
            // Gemini to estimate macros. What's true is that it never reaches
            // the Sheets backup (architecture.md §5).
            Text(
                "Photo is optional. It's used once to estimate macros, then kept " +
                    "on your device — never added to your backup.",
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = NocturneColors.Neutral600,
            )
            Spacer(Modifier.height(18.dp))
            PhotoSourceOption(Icons.Filled.PhotoCamera, "Take Photo", onTakePhoto)
            Spacer(Modifier.height(10.dp))
            PhotoSourceOption(Icons.Filled.PhotoLibrary, "Choose from Gallery", onChooseFromGallery)
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(NocturneColors.Background)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Cancel", fontSize = 15.sp, color = NocturneColors.Neutral500)
            }
        }
    }
}

@Composable
private fun PhotoSourceOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(NocturneColors.Neutral900)
            .clickable(onClick = onClick)
            .padding(16.dp, 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(NocturneColors.Accent900),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = NocturneColors.Accent300, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp)
    }
}

/**
 * The `.seg2` control: separate rounded pills with a gap between them, used for
 * the Food/Workout choice. Distinct from [JoinedSegments] — the design treats a
 * top-level mode switch and an in-form segment strip differently.
 */
@Composable
private fun <T> PillToggle(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(modifier = modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(if (isSelected) NocturneColors.Accent.copy(alpha = 0.06f) else Color.Transparent)
                    .border(
                        if (isSelected) 1.5.dp else 1.dp,
                        if (isSelected) NocturneColors.Accent else NocturneColors.Divider,
                        shape,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(option) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    fontSize = fontSize,
                    color = if (isSelected) NocturneColors.Accent300 else NocturneColors.Neutral300,
                )
            }
        }
    }
}

/**
 * The `.meals` control: one rounded strip divided by hairlines, used for the
 * meal-type tabs. The selected cell takes its corner rounding from its position
 * so an end selection follows the container's curve instead of cutting across it.
 */
@Composable
private fun <T> JoinedSegments(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.5.sp,
) {
    val radius = 14.dp
    val container = RoundedCornerShape(radius)
    Row(
        modifier = modifier
            .height(IntrinsicSize.Min)
            .clip(container)
            .border(1.dp, NocturneColors.Divider, container),
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) {
                Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(NocturneColors.Divider))
            }
            val isSelected = option == selected
            val cellShape = when {
                options.size == 1 -> container
                index == 0 -> RoundedCornerShape(topStart = radius, bottomStart = radius)
                index == options.lastIndex -> RoundedCornerShape(topEnd = radius, bottomEnd = radius)
                else -> RoundedCornerShape(0.dp)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (isSelected) {
                            Modifier.border(1.5.dp, NocturneColors.Accent, cellShape)
                        } else {
                            Modifier
                        },
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(option) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    fontSize = fontSize,
                    color = if (isSelected) NocturneColors.Accent300 else NocturneColors.Neutral300,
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


/** Decodes a downscaled preview once per URI; full-size meal photos are megapixels. */
@Composable
private fun rememberThumbnail(uri: Uri): ImageBitmap? {
    val context = LocalContext.current
    return remember(uri) {
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(
                    stream,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = 8 },
                )?.asImageBitmap()
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Compose has no dashed border modifier; the design calls for one on the affordance. */
private fun Modifier.dashedBorder(color: Color, shape: Shape) = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(
        outline = outline,
        color = color,
        style = Stroke(
            width = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f)),
        ),
    )
}
