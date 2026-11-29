package com.hikari.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Keeps Android's built-in system overscroll stretch behavior untouched while
 * removing the custom extra translation/clip bump at scroll boundaries.
 */
@Composable
fun Modifier.hikariWobble(): Modifier = this

@Composable
fun WithoutPlatformOverscroll(content: @Composable () -> Unit) {
    content()
}
