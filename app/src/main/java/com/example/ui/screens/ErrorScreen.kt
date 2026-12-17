package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.compiler.CertificateKernel
import com.example.ui.CompilerUiState
import com.example.ui.components.MetricBadge
import kotlin.math.max

@Composable
fun ErrorScreen(
    state: CompilerUiState,
    modifier: Modifier = Modifier
) {
    val result = state.compilation
    val layers = result.compiledLayers
    val declaredEps = state.config.declaredEps
    val certifiedEps = result.certifiedErrorBound
    val withinBudget = result.finalErrScaled <= result.declaredEpsScaled

    val propColor = MaterialTheme.colorScheme.secondary
    val weightColor = MaterialTheme.colorScheme.tertiary
    val biasColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    val reqColor = MaterialTheme.colorScheme.primary
    val budgetLineColor = if (withinBudget) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBadge(
                    label = "Input Quant ε₀",
                    value = String.format("%.4f", result.initErrScaled.toDouble() / CertificateKernel.SCALE_FP),
                    modifier = Modifier.weight(1f)
                )
                MetricBadge(
                    label = "Certified Final",
                    value = String.format("%.4f", certifiedEps),
                    highlight = true,
                    modifier = Modifier.weight(1f)
                )
                MetricBadge(
                    label = "Declared Max",
                    value = String.format("%.3f", declaredEps),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Stacked Error Composition Chart vs Declared Threshold Line
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Analytics,
                            contentDescription = "Error composition chart",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Layer-by-Layer Error Composition",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Conservative Lean 4 integer-scaled composition (×10⁹) across layers vs declared ε threshold line.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .padding(16.dp)
                    ) {
                        val maxLayerVal = layers.maxOfOrNull {
                            it.errorBreakdown.composedErrScaled.toDouble() / CertificateKernel.SCALE_FP
                        } ?: 0.1
                        val yMax = max(max(maxLayerVal, declaredEps) * 1.15, 0.05)

                        // Horizontal reference grid
                        for (g in 1..3) {
                            val y = size.height * (1f - g / 4f)
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1f
                            )
                        }

                        // Draw stacked bars
                        val count = layers.size.coerceAtLeast(1)
                        val slotW = size.width / count
                        val barW = (slotW * 0.48f).coerceAtMost(88f)

                        layers.forEachIndexed { idx, cl ->
                            val eb = cl.errorBreakdown
                            val prop = (eb.composedErrScaled - eb.wErrScaled - eb.bErrScaled - eb.reqErrScaled)
                                .toDouble() / CertificateKernel.SCALE_FP
                            val wErr = eb.wErrScaled.toDouble() / CertificateKernel.SCALE_FP
                            val bErr = eb.bErrScaled.toDouble() / CertificateKernel.SCALE_FP
                            val rErr = eb.reqErrScaled.toDouble() / CertificateKernel.SCALE_FP

                            val xLeft = idx * slotW + (slotW - barW) / 2f
                            var cursorY = size.height

                            val segments = listOf(
                                prop to propColor,
                                wErr to weightColor,
                                bErr to biasColor,
                                rErr to reqColor
                            )
                            segments.forEach { (valPart, color) ->
                                val segH = ((valPart / yMax) * size.height).toFloat().coerceAtLeast(0f)
                                if (segH > 0.5f) {
                                    cursorY -= segH
                                    drawRect(
                                        color = color,
                                        topLeft = Offset(xLeft, cursorY),
                                        size = Size(barW, segH)
                                    )
                                }
                            }
                        }

                        // Declared budget dashed line
                        val budgetY = (size.height * (1.0 - declaredEps / yMax)).toFloat().coerceIn(0f, size.height)
                        drawLine(
                            color = budgetLineColor,
                            start = Offset(0f, budgetY),
                            end = Offset(size.width, budgetY),
                            strokeWidth = 3f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LegendItem(propColor, "Propagated")
                        LegendItem(weightColor, "Weight Q")
                        LegendItem(reqColor, "Dyadic Req")
                        LegendItem(budgetLineColor, "Budget ε")
                    }
                }
            }
        }

        // Per-Layer Dyadic & Error Details
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Functions,
                            contentDescription = "Per-layer dyadic requantization",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Dyadic Arithmetic & Residuals",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    layers.forEachIndexed { idx, cl ->
                        val eb = cl.errorBreakdown
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "L${cl.index} ${cl.name}" + if (cl.isConv2d) " [Conv2D]" else " [Linear]",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        text = "M=${cl.multiplierM} >> ${cl.shift}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(
                                text = String.format(
                                    "‖W‖₁=%.3f  |  Δw=%.5f  |  Δb=%.5f  |  Δreq=%.5f",
                                    eb.wL1Max,
                                    eb.weightQuantError,
                                    eb.biasQuantError,
                                    eb.requantError
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = String.format(
                                    "Composed L∞ bound after layer: %.5f (scaled=%d)",
                                    eb.composedErrScaled.toDouble() / CertificateKernel.SCALE_FP,
                                    eb.composedErrScaled
                                ),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
