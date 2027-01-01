package com.beizeng.wordapp.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ProgressRing(
    progress: Float,
    color: Color,
    label: String,
    subLabel: String = "",
    size: Dp = 76.dp,
    strokeWidth: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "ring_progress",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val sw = strokeWidth.toPx()
            val inset = sw / 2f
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            drawArc(
                color = palette.border,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = sw, cap = StrokeCap.Round),
            )
            if (animated > 0.005f) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = animated * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = palette.text,
            )
            if (subLabel.isNotBlank()) {
                Text(
                    text = subLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                )
            }
        }
    }
}

private data class ConfettiParticle(
    val angleRad: Float,
    val speed: Float,
    val radius: Float,
    val color: Color,
)

@Composable
fun CelebrationBurst(
    triggerKey: Int,
    modifier: Modifier = Modifier,
) {
    if (triggerKey <= 0) return
    val colors = listOf(
        Color(0xFF2563EB),
        Color(0xFF7C3AED),
        Color(0xFF16A34A),
        Color(0xFFF59E0B),
        Color(0xFFEC4899),
        Color(0xFF06B6D4),
    )
    val particles = remember(triggerKey) {
        List(28) { idx ->
            val angle = (idx * 360f / 28f + (idx % 3) * 7f) * (PI.toFloat() / 180f)
            val spd = 95f + (idx % 5) * 42f
            val rad = 4.5f + (idx % 3) * 2f
            ConfettiParticle(angle, spd, rad, colors[idx % colors.size])
        }
    }
    val anim = remember(triggerKey) { Animatable(0f) }
    LaunchedEffect(triggerKey) {
        anim.snapTo(0f)
        anim.animateTo(1f, animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing))
    }

    if (anim.value < 0.99f) {
        Canvas(modifier = modifier.fillMaxSize()) {
            val t = anim.value
            val cx = size.width / 2f
            val cy = size.height * 0.34f
            val alpha = (1f - t).coerceIn(0f, 1f)
            for (p in particles) {
                val dist = p.speed * t * 1.85f
                val x = cx + cos(p.angleRad) * dist
                val y = cy + sin(p.angleRad) * dist + t * t * 140f
                drawCircle(
                    color = p.color.copy(alpha = alpha),
                    radius = p.radius * (1f - t * 0.35f),
                    center = Offset(x, y),
                )
            }
        }
    }
}
