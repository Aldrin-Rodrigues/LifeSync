package com.lifesync.ui.theme

import androidx.compose.ui.graphics.Color

/** Ported 1:1 from the Nocturne design system's `nocturne-styles.css` custom properties. */
object NocturneColors {
    val Background = Color(0xFF161826)
    val Surface = Color(0xFF232532)
    val Text = Color(0xFFE9E9ED)
    val Divider = Color(0x29E9E9ED)

    val Accent = Color(0xFF9184D9)
    val Accent100 = Color(0xFFF5F4FF)
    val Accent200 = Color(0xFFE7E5FE)
    val Accent300 = Color(0xFFD2CEFD)
    val Accent400 = Color(0xFFB5ABFC)
    val Accent500 = Color(0xFF968AE0)
    val Accent700 = Color(0xFF5D5294)
    val Accent800 = Color(0xFF423A6A)
    val Accent900 = Color(0xFF2B2741)

    val Neutral100 = Color(0xFFF3F5FE)
    val Neutral200 = Color(0xFFE4E7F5)
    val Neutral300 = Color(0xFFCFD3E5)
    val Neutral400 = Color(0xFFB2B6CA)
    val Neutral500 = Color(0xFF9397AB)
    val Neutral600 = Color(0xFF75798C)
    val Neutral700 = Color(0xFF595D6C)
    val Neutral800 = Color(0xFF3F424D)
    val Neutral900 = Color(0xFF292B31)

    // Not from Nocturne — the design system has no error/warning role, and a
    // failed parse needs to read as different from ordinary muted text.
    // Chosen to sit alongside the accent hues rather than clash with them.
    val Warning = Color(0xFFE0A08A)
}
