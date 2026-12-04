package com.hikari.app.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hikari.app.R
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun WebUiPlayerOverlay(
    stateProvider: () -> TState,
    actions: TActions,
    onOpenServers: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenSubs: () -> Unit,
    onOpenSettings: () -> Unit,
    onCycleResize: () -> Unit,
    hasEpisodes: Boolean,
) {
    var st by remember { mutableStateOf(stateProvider()) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            st = stateProvider()
            delay(350L)
        }
    }

    val glassSurface = Color(0x94181B20)
    val glassCircleBg = Color(0x9E1A1D22)
    val glassBorder = Color(0x24FFFFFF)
    val greenAccent = Color(0xFF46BE56)
    val greenLight = Color(0xFF66DC77)
    val greenBadgeFill = Color(0xB323452F)
    val greenBadgeStroke = Color(0xCC46BE56)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { actions.toggleControls() },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xCC090B0E),
                            Color(0x6B090B0E),
                            Color.Transparent,
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0x8A07090C),
                            Color(0xE607090C),
                        )
                    )
                )
        )

        val topBadge = st.badge
            ?.takeIf { b ->
                val px = b.removeSuffix("p").toIntOrNull()
                px == null || px >= 360
            }
            ?: "Auto"

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { actions.back() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_back),
                    contentDescription = "Back",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { actions.toggleLock() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_lock),
                    contentDescription = "Lock controls",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = st.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (st.serverLine.isNotBlank()) {
                    Text(
                        text = st.serverLine,
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(greenBadgeFill)
                    .border(1.dp, greenBadgeStroke, RoundedCornerShape(8.dp))
                    .clickable { onCycleResize() }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = topBadge,
                    color = greenLight,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { onOpenSettings() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_settings),
                    contentDescription = "Settings",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(26.dp),
        ) {
            WebSeekCircleButton(
                forward = false,
                bgColor = glassCircleBg,
                borderColor = glassBorder,
                onClick = { actions.back10() },
            )

            Box(
                modifier = Modifier.size(84.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    greenAccent.copy(alpha = 0.42f),
                                    greenAccent.copy(alpha = 0.14f),
                                    Color.Transparent,
                                )
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .shadow(12.dp, CircleShape, ambientColor = greenAccent, spotColor = greenAccent)
                        .clip(CircleShape)
                        .background(greenAccent)
                        .clickable { actions.togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            id = if (st.playing) R.drawable.hikari_pause else R.drawable.hikari_play
                        ),
                        contentDescription = if (st.playing) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            WebSeekCircleButton(
                forward = true,
                bgColor = glassCircleBg,
                borderColor = glassBorder,
                onClick = { actions.fwd10() },
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 20.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(glassSurface)
                .border(1.dp, glassBorder, RoundedCornerShape(30.dp))
                .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { onCycleResize() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_resize),
                    contentDescription = "Resize",
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpenServers() }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_server),
                    contentDescription = "Servers",
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "Servers",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            if (st.servers.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpenEpisodes() }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_episodes),
                        contentDescription = "Episodes",
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Episodes",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val activeQuality = st.qualities.firstOrNull { it.selected }?.label
                ?.substringBefore(" ")
                ?: topBadge
            val qualityText = "$activeQuality (Quality)"

            val activeAudio = st.audioCurrent?.label?.takeIf {
                it.isNotBlank() && !it.startsWith("Default", ignoreCase = true)
            }
            val audioText = if (activeAudio != null) "$activeAudio (Audio)" else "Audio"

            val activeSub = st.subTracks.firstOrNull { it.selected }?.label
            val subsText = when {
                !st.captionsOn || st.subOff.selected -> "Subs Off"
                !activeSub.isNullOrBlank() -> "$activeSub (Subs)"
                else -> "Subs"
            }

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(glassSurface)
                    .border(1.dp, glassBorder, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WebBottomPillItem(
                    iconRes = R.drawable.ic_quality,
                    label = qualityText,
                    onClick = onOpenQuality,
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(14.dp)
                        .background(Color.White.copy(alpha = 0.22f))
                )
                WebBottomPillItem(
                    iconRes = R.drawable.ic_audio,
                    label = audioText,
                    onClick = onOpenAudio,
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(14.dp)
                        .background(Color.White.copy(alpha = 0.22f))
                )
                WebBottomPillItem(
                    iconRes = R.drawable.ic_subtitles,
                    label = subsText,
                    onClick = onOpenSubs,
                )
            }

            val durMs = st.durMs.coerceAtLeast(0L)
            val liveFraction = if (durMs > 0L) {
                (st.posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
            } else 0f
            val shownFraction = if (dragging) dragFraction else liveFraction
            val shownPosMs = if (dragging && durMs > 0L) {
                (dragFraction * durMs).toLong()
            } else st.posMs

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatWebTime(shownPosMs),
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (st.endsAt.isNotBlank() && st.endsAt != "--:--") {
                        Text(
                            text = "Ends ${st.endsAt.lowercase(Locale.getDefault())}",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Normal,
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = formatWebTime(durMs),
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Slider(
                    value = shownFraction,
                    onValueChange = { f ->
                        dragging = true
                        dragFraction = f
                    },
                    onValueChangeFinished = {
                        if (durMs > 0L) {
                            actions.seekTo((dragFraction * durMs).toLong().coerceIn(0L, durMs))
                        }
                        dragging = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = greenAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                )
            }
        }
    }
}

@Composable
private fun WebBottomPillItem(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            tint = Color.White.copy(alpha = 0.94f),
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.95f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WebSeekCircleButton(
    forward: Boolean,
    bgColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(28.dp)) {
            val strokePx = 2.dp.toPx()
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            val color = Color.White.copy(alpha = 0.92f)
            val radius = (size.minDimension - strokePx) / 2f
            val cx = size.width / 2f
            val cy = size.height / 2f

            // Leave a clean gap near top-center (-90 deg) and place the arrowhead at the end angle
            val startAngle = if (forward) -65f else -115f
            val sweepAngle = if (forward) 300f else -300f
            val endAngle = startAngle + sweepAngle

            drawArc(
                color = color,
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = stroke,
            )

            val endRad = Math.toRadians(endAngle.toDouble())
            val tip = Offset(
                x = cx + radius * kotlin.math.cos(endRad).toFloat(),
                y = cy + radius * kotlin.math.sin(endRad).toFloat(),
            )

            // Unit tangent along the sweep direction at endAngle:
            // For +sweep (CW), tangent is (+cos(end + 90), +sin(end + 90)) = (-sin(end), +cos(end))
            // For -sweep (CCW), tangent is (+sin(end), -cos(end))
            val dirSign = if (sweepAngle >= 0f) 1f else -1f
            val tx = -dirSign * kotlin.math.sin(endRad).toFloat()
            val ty = dirSign * kotlin.math.cos(endRad).toFloat()

            // Back-step along tangent and spread perpendicular to form a clean chevron arrowhead
            val armLen = 4.5.dp.toPx()
            val spread = 0.65f
            val bx = -tx * armLen
            val by = -ty * armLen
            val px = -ty * armLen * spread
            val py = tx * armLen * spread

            drawLine(
                color = color,
                start = tip,
                end = Offset(tip.x + bx + px, tip.y + by + py),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = tip,
                end = Offset(tip.x + bx - px, tip.y + by - py),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = "10",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun formatWebTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
