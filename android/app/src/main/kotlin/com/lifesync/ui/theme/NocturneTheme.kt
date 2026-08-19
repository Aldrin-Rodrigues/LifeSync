package com.lifesync.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// TODO: the mock uses Google Fonts "Inter" for --font-heading/--font-body.
// Pulling that in means either bundling a font file or wiring the Compose
// downloadable-fonts API (needs a Google Fonts provider cert fingerprint) —
// out of scope for this pass, so headings/body both fall back to the system
// font.

private val NocturneShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(14.dp),
)

private val NocturneColorScheme = darkColorScheme(
    background = NocturneColors.Background,
    surface = NocturneColors.Surface,
    onBackground = NocturneColors.Text,
    onSurface = NocturneColors.Text,
    primary = NocturneColors.Accent,
    onPrimary = NocturneColors.Background,
    secondary = NocturneColors.Accent400,
    outline = NocturneColors.Divider,
)

@Composable
fun NocturneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NocturneColorScheme,
        shapes = NocturneShapes,
        content = content,
    )
}
