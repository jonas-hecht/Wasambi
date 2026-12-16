/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.hecht.wasambi.casambi.HueSaturation
import de.hecht.wasambi.casambi.UnitState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A circle with the hue as angle and the saturation as distance from the center. */
@Composable
fun ColorWheel(
    color: HueSaturation,
    enabled: Boolean,
    onChange: (HueSaturation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnChange by rememberUpdatedState(onChange)
    Canvas(
        modifier
            .aspectRatio(1f)
            .alpha(if (enabled) 1f else 0.4f)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Consuming prevents that the surrounding screen scrolls.
                    down.consume()
                    currentOnChange(colorAt(down.position, size))
                    drag(down.id) {
                        it.consume()
                        currentOnChange(colorAt(it.position, size))
                    }
                }
            },
    ) {
        val radius = size.minDimension / 2
        drawCircle(Brush.sweepGradient(List(7) { Color.hsv(it * 60f % 360f, 1f, 1f) }))
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f))))

        val angle = color.hue * 2 * PI.toFloat()
        val distance = color.saturation * radius
        val thumb = center + Offset(cos(angle) * distance, sin(angle) * distance)
        drawCircle(color.toColor(), radius = 14.dp.toPx(), center = thumb)
        drawCircle(Color.White, radius = 14.dp.toPx(), center = thumb, style = Stroke(3.dp.toPx()))
        drawCircle(Color.Black, radius = 16.dp.toPx(), center = thumb, style = Stroke(1.dp.toPx()))
    }
}

private fun colorAt(position: Offset, size: IntSize): HueSaturation {
    val offset = position - Offset(size.width / 2f, size.height / 2f)
    val turns = atan2(offset.y, offset.x) / (2 * PI.toFloat())
    return HueSaturation(
        hue = (turns + 1) % 1,
        saturation = (offset.getDistance() / (minOf(size.width, size.height) / 2f)).coerceAtMost(1f),
    )
}

private fun HueSaturation.toColor() = Color.hsv(hue.coerceIn(0f, 1f) * 360, saturation.coerceIn(0f, 1f), 1f)

/** An approximation of the light's color for display purposes. */
val UnitState.displayColor: Color
    get() {
        val temperature = temperature
        val color = color
        return when {
            showsTemperature && temperature != null ->
                // Interpolating between typical warm and cold white is good enough for an icon.
                lerp(
                    Color(0xFFFFB46B),
                    Color(0xFFE3ECFF),
                    ((temperature - 2200) / 4300f).coerceIn(0f, 1f),
                )
            color != null -> color.toColor()
            else -> Color(0xFFFFD9A0)
        }
    }
