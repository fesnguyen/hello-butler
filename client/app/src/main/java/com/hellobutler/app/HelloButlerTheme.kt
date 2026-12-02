// Shares the Cream Forest colors and original Butler identity artwork.
package com.hellobutler.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Forest = Color(0xFF185743)
internal val Cream = Color(0xFFF7F4EB)
internal val Ink = Color(0xFF17201D)
internal val Amber = Color(0xFFC6843B)
internal val Error = Color(0xFFA93D3D)
internal val Surface = Color(0xFFFFFDF7)
internal val SurfaceVariant = Color(0xFFEEEAE2)
internal val PrimaryContainer = Color(0xFFD1E9DC)
internal val OnPrimaryContainer = Color(0xFF12392D)
internal val AmberSurface = Color(0xFFF5E8D8)
internal val AmberInk = Color(0xFF834A14)
internal val Secondary = Color(0xFF66583F)
internal val SecondaryContainer = Color(0xFFE9DCC6)
internal val Outline = Color(0xFF747B75)
internal val SubtleBorder = Color(0xFFD8D6CD)

private val ButlerTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 38.sp, lineHeight = 44.sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
)

private val ButlerShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(28.dp),
)

/** Applies the approved colors to all session surfaces. */
@Composable
internal fun HelloButlerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Forest,
            onPrimary = Color.White,
            primaryContainer = PrimaryContainer,
            onPrimaryContainer = OnPrimaryContainer,
            secondary = Secondary,
            onSecondary = Color.White,
            secondaryContainer = SecondaryContainer,
            onSecondaryContainer = Ink,
            surface = Surface,
            onSurface = Ink,
            surfaceVariant = SurfaceVariant,
            surfaceTint = Forest,
            surfaceContainer = Surface,
            surfaceContainerHigh = Cream,
            surfaceContainerHighest = SurfaceVariant,
            onSurfaceVariant = Ink,
            outline = Outline,
            outlineVariant = SubtleBorder,
            background = Cream,
            onBackground = Ink,
            error = Error,
        ),
        typography = ButlerTypography,
        shapes = ButlerShapes,
        content = content,
    )
}

/** Shows the original Butler mark at its native aspect ratio. */
@Composable
internal fun IdentityMark(modifier: Modifier = Modifier, height: Int = 120, width: Int = 120) {
    Image(
        painter = painterResource(R.drawable.butler_identity),
        contentDescription = "Butler",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(width = width.dp, height = height.dp),
    )
}


/** Shows the centered bell and title on Profile and Personal Context pages. */
@Composable
internal fun ButlerPageHeading(title: String, onBack: () -> Unit, enabled: Boolean = true) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp)) {
        Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            IdentityMark(height = 62, width = 80)
            Text(title, style = MaterialTheme.typography.headlineLarge, color = Ink)
        }
        IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.align(Alignment.TopStart)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink)
        }
    }
}

/** Labels the outlined fields used by sign-in and the settings editors. */
@Composable
internal fun ButlerFieldLabel(label: String, color: Color = Forest) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = color)
}

/** Use the same draft decision from Profile, Context and Event editors. */
@Composable
internal fun UnsavedChangesDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text("Unsaved changes") },
        text = { Text("You have unsaved changes. Would you like to discard them?") },
        dismissButton = { TextButton(onClick = onKeepEditing) { Text("Keep editing") } },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard changes") } },
    )
}
