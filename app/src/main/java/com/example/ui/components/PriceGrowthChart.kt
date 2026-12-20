package com.example.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.formatUsdCents
import com.example.ui.theme.CoralLoss
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioWhite
import java.io.File
import kotlin.math.roundToInt

data class ChartPoint(
    val dateLabel: String,
    val valueCents: Long,
)

@Composable
fun PriceGrowthChart(
    points: List<ChartPoint>,
    modifier: Modifier = Modifier,
    heightDp: Int = 180,
) {
    if (points.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(heightDp.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Price trend history populates as daily medians are recorded",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val isPositive = points.size < 2 || points.last().valueCents >= points.first().valueCents
    val lineColor = if (isPositive) EmeraldGain else CoralLoss
    val outlineColor = MaterialTheme.colorScheme.outlineVariant

    var inspectedIndex by remember(points) { mutableStateOf<Int?>(null) }
    val activePoint = inspectedIndex?.let { points.getOrNull(it) } ?: points.last()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = activePoint.dateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formatUsdCents(activePoint.valueCents),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = lineColor,
            )
        }
        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
                .pointerInput(points) {
                    detectTapGestures { offset ->
                        if (points.size > 1 && size.width > 0) {
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            inspectedIndex = (ratio * (points.size - 1)).roundToInt()
                        }
                    }
                }
                .pointerInput(points) {
                    detectDragGestures(
                        onDragEnd = { inspectedIndex = null },
                        onDragCancel = { inspectedIndex = null },
                    ) { change, _ ->
                        if (points.size > 1 && size.width > 0) {
                            val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            inspectedIndex = (ratio * (points.size - 1)).roundToInt()
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val padTop = 16f
                val padBottom = 18f
                val padLeft = 8f
                val padRight = 8f
                val chartW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val chartH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                val minVal = points.minOf { it.valueCents }.toFloat()
                val maxVal = points.maxOf { it.valueCents }.toFloat()
                val span = (maxVal - minVal).takeIf { it > 0f } ?: (maxVal * 0.1f).coerceAtLeast(100f)
                val baseMin = (minVal - span * 0.15f).coerceAtLeast(0f)
                val baseMax = maxVal + span * 0.15f
                val totalSpan = (baseMax - baseMin).coerceAtLeast(1f)

                // Dashed horizontal reference lines
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                for (step in 0..3) {
                    val y = padTop + (chartH / 3f) * step
                    drawLine(
                        color = outlineColor.copy(alpha = 0.45f),
                        start = Offset(padLeft, y),
                        end = Offset(size.width - padRight, y),
                        strokeWidth = 1.5f,
                        pathEffect = dashEffect,
                    )
                }

                val coords = points.mapIndexed { idx, pt ->
                    val x = if (points.size == 1) {
                        padLeft + chartW / 2f
                    } else {
                        padLeft + (idx.toFloat() / (points.size - 1).toFloat()) * chartW
                    }
                    val normY = ((pt.valueCents.toFloat() - baseMin) / totalSpan).coerceIn(0f, 1f)
                    val y = padTop + chartH * (1f - normY)
                    Offset(x, y)
                }

                if (coords.size >= 2) {
                    val strokePath = Path().apply {
                        moveTo(coords.first().x, coords.first().y)
                        for (i in 1 until coords.size) {
                            val prev = coords[i - 1]
                            val curr = coords[i]
                            val midX = (prev.x + curr.x) / 2f
                            cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                        }
                    }
                    val fillPath = Path().apply {
                        addPath(strokePath)
                        lineTo(coords.last().x, padTop + chartH)
                        lineTo(coords.first().x, padTop + chartH)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                lineColor.copy(alpha = 0.28f),
                                lineColor.copy(alpha = 0.02f),
                            ),
                            startY = padTop,
                            endY = padTop + chartH,
                        ),
                    )
                    drawPath(
                        path = strokePath,
                        color = lineColor,
                        style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                // Draw dots & inspection cursor
                coords.forEachIndexed { idx, pt ->
                    val isSelected = idx == (inspectedIndex ?: (coords.size - 1))
                    if (isSelected) {
                        drawLine(
                            color = lineColor.copy(alpha = 0.35f),
                            start = Offset(pt.x, padTop),
                            end = Offset(pt.x, padTop + chartH),
                            strokeWidth = 2.5f,
                        )
                        drawCircle(color = Color.White, radius = 11f, center = pt)
                        drawCircle(color = lineColor, radius = 7.5f, center = pt)
                    } else if (coords.size <= 14) {
                        drawCircle(color = lineColor, radius = 4f, center = pt)
                    }
                }
            }
        }
    }
}

@Composable
fun MiniSparkline(
    values: List<Long>,
    modifier: Modifier = Modifier,
) {
    val isUp = values.size < 2 || values.last() >= values.first()
    val strokeColor = if (isUp) EmeraldGain else CoralLoss
    Canvas(modifier = modifier) {
        if (values.size < 2) {
            drawLine(
                color = strokeColor.copy(alpha = 0.5f),
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 3f,
            )
            return@Canvas
        }
        val minV = values.min().toFloat()
        val maxV = values.max().toFloat()
        val span = (maxV - minV).takeIf { it > 0f } ?: 1f
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = (idx.toFloat() / (values.size - 1).toFloat()) * size.width
            val y = size.height - (((v.toFloat() - minV) / span) * (size.height * 0.8f) + size.height * 0.1f)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = strokeColor,
            style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun CardWhiteStudioThumbnail(
    localPath: String,
    thumbnailBase64: String,
    modifier: Modifier = Modifier,
) {
    val localFile = remember(localPath) {
        localPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
    }
    val decodedThumb = remember(thumbnailBase64) {
        if (thumbnailBase64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(thumbnailBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    Surface(
        modifier = modifier.aspectRatio(0.74f),
        color = StudioWhite,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, StudioBorder),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioWhite)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                localFile != null -> {
                    AsyncImage(
                        model = localFile,
                        contentDescription = stringResource(R.string.cd_card_thumbnail),
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                    )
                }
                decodedThumb != null -> {
                    Image(
                        bitmap = decodedThumb,
                        contentDescription = stringResource(R.string.cd_card_thumbnail),
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = stringResource(R.string.cd_card_thumbnail),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
