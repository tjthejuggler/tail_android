package com.example.tail.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Small shared "kit" of surfaces used by pop-ups and panels that sit outside
 * the habit grid. The grid has its own metallic look; these pieces carry a
 * quieter version of the same idea (dark steel, a lit top edge, a faint tint
 * of the accent colour) so a dialog feels like part of the app instead of a
 * flat grey box.
 *
 * Nothing here changes layout or behaviour — every piece is a background /
 * border treatment or a thin wrapper around existing controls.
 */
object TailSurfaces {
    /** The app's long-standing accent (timer, notes, rename dialogs). */
    val Amber: Color = Color(0xFFFFAA00)
    val Gold: Color = Color(0xFFFFCC44)
    val Green: Color = Color(0xFF88FF88)
    val Red: Color = Color(0xFFFF8888)
    val Blue: Color = Color(0xFF88AAFF)
    val Purple: Color = Color(0xFFBB88FF)

    /** Body text / secondary text tones shared by every dialog. */
    val TextPrimary: Color = Color(0xFFE6E6E6)
    val TextSecondary: Color = Color(0xFF9A9A9A)
    val TextFaint: Color = Color(0xFF666666)

    val PanelShape: Shape = RoundedCornerShape(16.dp)
    val WellShape: Shape = RoundedCornerShape(10.dp)
    val ButtonShape: Shape = RoundedCornerShape(10.dp)
}

private val PanelTop = Color(0xFF2A2A30)
private val PanelBottom = Color(0xFF161619)
private val PanelEdge = Color(0xFF3C3C46)
private val WellTop = Color(0xFF08080A)
private val WellBottom = Color(0xFF16161A)

/** Darken/toward-black helper for accent-tinted fills. */
private fun Color.dim(fraction: Float): Color = Color(
    red = red * fraction,
    green = green * fraction,
    blue = blue * fraction,
    alpha = 1f
)

/**
 * Dialog / card panel: a gentle top-to-bottom steel gradient (light catches
 * the upper edge, so the sheet reads as slightly raised), a thin bevel border
 * that is lit at the top, and — when an [accent] is given — a soft tinted glow
 * bleeding down from the top edge plus a hairline of the accent itself.
 */
fun Modifier.tailPanel(accent: Color? = TailSurfaces.Amber): Modifier {
    val shape = TailSurfaces.PanelShape
    val edge = PanelEdge
    val base = this
        .background(
            Brush.verticalGradient(
                listOf(PanelTop, PanelBottom)
            ),
            shape
        )
        .border(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    (accent ?: edge).copy(alpha = if (accent != null) 0.55f else 1f),
                    edge,
                    edge.copy(alpha = 0.7f)
                )
            ),
            shape
        )
    if (accent == null) return base
    return base.drawWithContent {
        // Soft accent glow under the top edge.
        drawRect(
            brush = Brush.verticalGradient(
                0f to accent.copy(alpha = 0.16f),
                1f to accent.copy(alpha = 0f),
                startY = 0f,
                endY = size.height * 0.22f
            )
        )
        drawContent()
        // Hairline highlight along the top edge, fading out toward the corners.
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(
                    accent.copy(alpha = 0f),
                    accent.copy(alpha = 0.9f),
                    accent.copy(alpha = 0f)
                )
            ),
            topLeft = Offset(size.width * 0.08f, 0f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.84f, 1.5.dp.toPx())
        )
    }
}

/**
 * Recessed well — the "pocket" a wheel picker sits in. Inverse of
 * [tailPanel]: darker than the panel, with a shadowed top edge and a faintly
 * lit bottom edge, so it reads as sunk into the sheet.
 */
fun Modifier.tailWell(
    accent: Color? = null,
    shape: Shape = TailSurfaces.WellShape
): Modifier {
    val edgeTop = Color.Black.copy(alpha = 0.8f)
    val edgeBottom = Color(0xFF3A3A44)
    return this
        .background(
            Brush.verticalGradient(
                listOf(WellTop, WellBottom)
            ),
            shape
        )
        .border(
            1.dp,
            Brush.verticalGradient(listOf(edgeTop, edgeBottom)),
            shape
        )
        .drawWithContent {
            if (accent != null) {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.07f), accent.copy(alpha = 0f))
                    )
                )
            }
            drawContent()
        }
}

/**
 * Tinted, slightly raised chip. Used for the current value of a field
 * ("25 min", "14:30") and for small status pills.
 */
fun Modifier.tailChip(accent: Color, shape: Shape = RoundedCornerShape(8.dp)): Modifier {
    val lit = accent.copy(alpha = 0.22f)
    val body = accent.dim(0.30f)
    return this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(lit, body)), shape)
        .border(1.dp, accent.copy(alpha = 0.45f), shape)
        .drawWithContent {
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0f), accent.copy(alpha = 0.5f), accent.copy(alpha = 0f))
                ),
                topLeft = Offset(size.width * 0.15f, 0f),
                size = androidx.compose.ui.geometry.Size(size.width * 0.7f, 1.dp.toPx())
            )
            drawContent()
        }
}

/** Container colours for a Material button in the same accent family. */
@Composable
fun tailAccentButtonColors(accent: Color) = androidx.compose.material3.ButtonDefaults.buttonColors(
    containerColor = accent.dim(0.34f),
    contentColor = accent,
    disabledContainerColor = Color(0xFF26262A),
    disabledContentColor = Color(0xFF6A6A6A)
)

/**
 * The standard affirmative button: accent-tinted container with a lit top
 * edge and thin accent border. Same signature as the `Button` it replaces.
 */
@Composable
fun TailAccentButton(
    onClick: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val shape = TailSurfaces.ButtonShape
    androidx.compose.material3.Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    if (enabled) listOf(accent.copy(alpha = 0.30f), accent.dim(0.34f))
                    else listOf(Color(0xFF2A2A2E), Color(0xFF222226))
                ),
                shape
            )
            .border(1.dp, if (enabled) accent.copy(alpha = 0.5f) else Color(0xFF3A3A40), shape),
        shape = shape,
        colors = tailAccentButtonColors(accent),
        content = content
    )
}

/**
 * Small field label with a short accent bar in front of it — the label style
 * for structured dialog rows.
 */
@Composable
fun TailFieldLabel(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(12.dp)
                .background(accent, RoundedCornerShape(2.dp))
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = TailSurfaces.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * A dialog's title: the habit / subject name in its accent colour, over an
 * optional secondary line.
 */
@Composable
fun TailDialogTitle(
    title: String,
    accent: Color,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = title,
            color = accent,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp
        )
        if (subtitle != null) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = TailSurfaces.TextSecondary,
                fontSize = 11.sp,
                letterSpacing = 0.3.sp
            )
        }
    }
}

/**
 * A labelled field row: label on the left, the current value as a tappable
 * accent chip on the right. [valueChip] lets the caller pass extra
 * modifiers (e.g. a fixed width so the chip does not jump while editing).
 */
@Composable
fun TailValueRow(
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
    contentPadding: Dp = 0.dp,
    valueChip: Modifier = Modifier
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TailFieldLabel(text = label, accent = accent, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(12.dp))
        Box(
            modifier = valueChip
                .tailChip(accent)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = value,
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
