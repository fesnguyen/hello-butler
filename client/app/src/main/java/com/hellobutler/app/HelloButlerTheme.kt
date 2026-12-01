// Shares the Cream Forest colors and original Butler identity artwork.
package com.hellobutler.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

internal val Forest = Color(0xFF285E4B)
internal val Cream = Color(0xFFF8F6EF)
internal val Ink = Color(0xFF17201D)
internal val Amber = Color(0xFFC6843B)
internal val Error = Color(0xFFA93D3D)

/** Applies the approved colors to all session surfaces. */
@Composable
internal fun HelloButlerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = Forest,
            onPrimary = Color.White,
            surface = Color(0xFFFFFDF7),
            onSurface = Ink,
            error = Error,
        ),
        content = content,
    )
}

/** Shows the original Butler mark at its native aspect ratio. */
@Composable
internal fun IdentityMark(modifier: Modifier = Modifier, height: Int = 120) {
    Image(
        painter = painterResource(R.drawable.butler_identity),
        contentDescription = "Butler",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(width = 120.dp, height = height.dp),
    )
}
