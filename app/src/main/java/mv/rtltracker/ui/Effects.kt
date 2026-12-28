package mv.rtltracker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mv.rtltracker.R
import kotlin.math.PI
import kotlin.math.sin

@Composable
private fun wavePhase(millis: Int = 4200): Float {
    val phase by rememberInfiniteTransition(label = "waves").animateFloat(
        0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(millis, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    return phase
}

/** A lagoon gradient with slow layered waves behind a title. */
@Composable
fun WaveHeader(title: String, subtitle: String, content: @Composable () -> Unit = {}) {
    val phase = wavePhase()
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(DeepSea, Lagoon.copy(alpha = 0.35f))))
            .drawBehind {
                for (layer in 0..2) {
                    val path = Path()
                    val base = size.height - (26 - layer * 8).dp.toPx()
                    path.moveTo(0f, size.height)
                    var x = 0f
                    while (x <= size.width + 16f) {
                        val y = base + sin(x / (70.dp.toPx() + layer * 30f) + phase + layer * 2f) * 6.dp.toPx()
                        path.lineTo(x, y)
                        x += 16f
                    }
                    path.lineTo(size.width, size.height)
                    path.close()
                    drawPath(path, Teal.copy(alpha = 0.10f + layer * 0.07f))
                }
            }
            .statusBarsPadding()
            .padding(20.dp, 16.dp, 20.dp, 36.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Sand)
        content()
    }
}

/** Rows rise and fade in the first time they appear. */
@Composable
fun Modifier.appear(index: Int): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(minOf(index, 8) * 35L)
        progress.animateTo(1f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    return graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        translationY = (1f - progress.value) * 48.dp.toPx()
    }
}

/** Opening animation: the boat sails in over the waves. */
@Composable
fun Splash(onDone: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val phase = wavePhase(1800)
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(1100))
        kotlinx.coroutines.delay(350)
        onDone()
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(DeepSea, Color(0xFF07303A)))), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            for (ring in 0..2) {
                val t = (progress.value + ring * 0.25f) % 1f
                drawCircle(Teal.copy(alpha = (1f - t) * 0.25f), radius = 60.dp.toPx() + t * 200.dp.toPx(), center = Offset(size.width / 2, size.height / 2))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.foundation.Image(
                painterResource(R.drawable.ic_bus), null,
                Modifier.size(180.dp).graphicsLayer {
                    translationX = (progress.value - 1f) * 300.dp.toPx()
                    translationY = sin(phase) * 6.dp.toPx()
                    rotationZ = sin(phase) * 3f
                },
            )
            Text("Dhoni", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Buses, islands and skies of the Maldives", color = Sand, modifier = Modifier.height(24.dp))
        }
    }
}
