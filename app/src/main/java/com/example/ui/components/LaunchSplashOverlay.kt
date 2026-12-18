package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LaunchSplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Emblem starts already visible at 1f scale & alpha at exact screen center
    // so there is zero jump from the Android system splash icon.
    val emblemPulse = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    val auraAlpha = remember { Animatable(0f) }
    val starRotation = remember { Animatable(-10f) }
    val textAlpha = remember { Animatable(0f) }
    val textOffsetY = remember { Animatable(18f) }
    val dividerFraction = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    val overlayScale = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        try {
            kotlinx.coroutines.coroutineScope {
                // Stage 1: Gentle aura, halo ring, and subtle pulse around the centered prayer-arch emblem
                launch {
                    auraAlpha.animateTo(1f, tween(420, easing = LinearOutSlowInEasing))
                }
                launch {
                    ringProgress.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
                }
                launch {
                    starRotation.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
                }
                launch {
                    emblemPulse.animateTo(1.06f, tween(260, easing = FastOutSlowInEasing))
                    emblemPulse.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
                }

                // Stage 2: Staggered title reveal cleanly anchored below the centered emblem
                delay(160L)
                launch {
                    textAlpha.animateTo(1f, tween(340, easing = LinearOutSlowInEasing))
                }
                launch {
                    textOffsetY.animateTo(0f, tween(360, easing = FastOutSlowInEasing))
                }
                delay(110L)
                dividerFraction.animateTo(1f, tween(320, easing = FastOutSlowInEasing))

                // Hold briefly, then dissolve smoothly into Today screen
                delay(400L)
                launch {
                    overlayScale.animateTo(1.03f, tween(300, easing = FastOutSlowInEasing))
                }
                overlayAlpha.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
            }
        } finally {
            onFinished()
        }
    }

    val splashEmerald = Color(0xFF0D6C54)
    val emeraldDeep = Color(0xFF063D2B)
    val mintGlow = Color(0xFF4ADEA8)
    val goldAccent = Color(0xFFE4B453)
    val ivoryText = Color(0xFFFFFCF5)
    val mintSubtitle = Color(0xFFB7F4DA)

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = overlayAlpha.value
                scaleX = overlayScale.value
                scaleY = overlayScale.value
            }
            .background(splashEmerald)
            .testTag("launch_splash_overlay")
    ) {
        // Depth radial vignette that fades in smoothly so the initial frame matches @color/splash_emerald_bg
        Canvas(modifier = Modifier.fillMaxSize()) {
            val vignetteRadius = (size.maxDimension * 0.65f).coerceAtLeast(1f)
            if (auraAlpha.value > 0f && size.minDimension > 0f) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            splashEmerald.copy(alpha = 0f),
                            emeraldDeep.copy(alpha = 0.52f * auraAlpha.value)
                        ),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = vignetteRadius
                    )
                )
            }
        }

        // Emblem locked to exact screen center (Alignment.Center) matching system splash screen
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(216.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val outerRadius = (size.minDimension * 0.48f).coerceAtLeast(1f)
                val haloRadius = (size.minDimension * 0.5f).coerceAtLeast(1f)

                // Soft radial mint glow behind the icon
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            mintGlow.copy(alpha = 0.24f * auraAlpha.value),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = haloRadius
                    )
                )

                // Subtle 8-point Islamic geometric star frame rotating gently behind the ring
                rotate(degrees = starRotation.value, pivot = Offset(cx, cy)) {
                    val squareSize = outerRadius * 1.48f
                    val topLeft = Offset(cx - squareSize / 2f, cy - squareSize / 2f)
                    val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                    val starColor = goldAccent.copy(alpha = 0.34f * ringProgress.value)

                    drawRect(
                        color = starColor,
                        topLeft = topLeft,
                        size = Size(squareSize, squareSize),
                        style = stroke
                    )
                    rotate(degrees = 45f, pivot = Offset(cx, cy)) {
                        drawRect(
                            color = starColor,
                            topLeft = topLeft,
                            size = Size(squareSize, squareSize),
                            style = stroke
                        )
                    }
                }

                // Sweeping golden ring wrapping the centered prayer-arch emblem
                drawArc(
                    color = goldAccent.copy(alpha = 0.88f),
                    startAngle = -90f,
                    sweepAngle = 360f * ringProgress.value,
                    useCenter = false,
                    topLeft = Offset(cx - outerRadius * 0.82f, cy - outerRadius * 0.82f),
                    size = Size(outerRadius * 1.64f, outerRadius * 1.64f),
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Identical prayer-arch app icon locked at the center of the halo
            Box(
                modifier = Modifier
                    .size(162.dp)
                    .graphicsLayer {
                        scaleX = emblemPulse.value
                        scaleY = emblemPulse.value
                    }
                    .clip(CircleShape)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_salah_foreground),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.06f
                            scaleY = 1.06f
                        }
                )
            }
        }

        // Title and mosque label anchored cleanly below center without displacing the icon above it
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = 148.dp)
                .padding(horizontal = 32.dp)
                .graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textOffsetY.value
                }
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 30.sp,
                    letterSpacing = (-0.5).sp
                ),
                color = ivoryText
            )

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .width(140.dp * dividerFraction.value.coerceAtLeast(0.01f))
                    .height(2.dp)
                    .clip(RoundedCornerShape(50))
                    .alpha(textAlpha.value)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                goldAccent,
                                Color.Transparent
                            )
                        )
                    )
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.source_mosque),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.3.sp
                ),
                color = mintSubtitle
            )
        }
    }
}
