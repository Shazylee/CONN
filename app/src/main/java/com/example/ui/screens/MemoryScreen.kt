package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.compiler.BufferSlot
import com.example.compiler.CertificateKernel
import com.example.ui.CompilerUiState
import com.example.ui.components.MetricBadge
import kotlin.math.max

@Composable
fun MemoryScreen(
    state: CompilerUiState,
    onSelectSlot: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    val result = state.compilation
    val slots = result.slots
    val nSteps = result.compiledLayers.size.coerceAtLeast(1)
    val selectedSlot = slots.firstOrNull { it.tensorId == state.selectedSlotId }
    val savingsPct = if (result.naiveBytes > 0) {
        ((1.0 - result.arenaBytes.toDouble() / result.naiveBytes.toDouble()) * 100.0).toInt()
    } else 0

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outline
    val surfaceVar = MaterialTheme.colorScheme.surfaceVariant

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Arena Summary Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBadge(
                    label = "Packed Arena",
                    value = "${result.arenaBytes} B",
                    highlight = true,
                    modifier = Modifier.weight(1f)
                )
                MetricBadge(
                    label = "Naive Static",
                    value = "${result.naiveBytes} B",
                    modifier = Modifier.weight(1f)
                )
                MetricBadge(
                    label = "SRAM Saved",
                    value = "$savingsPct%",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Interactive 2D Arena Liveness Canvas
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Memory,
                            contentDescription = "Arena liveness map",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Static Arena Liveness & Reuse Map",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Horizontal axis: byte offsets [0 .. ${result.arenaBytes}). Vertical rows: execution steps. Co-live blocks never overlap; sequential slots reuse SRAM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((nSteps * 52 + 24).dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(surfaceVar.copy(alpha = 0.45f))
                            .padding(12.dp)
                    ) {
                        val totalBytes = result.arenaBytes.coerceAtLeast(1).toFloat()
                        val rowHeight = (size.height - 16f) / nSteps
                        val palette = listOf(
                            primaryColor,
                            secondaryColor,
                            tertiaryColor,
                            primaryColor.copy(alpha = 0.72f),
                            secondaryColor.copy(alpha = 0.72f)
                        )

                        // Step background grid lines
                        for (step in 0 until nSteps) {
                            val y = step * rowHeight + 4f
                            drawLine(
                                color = outlineColor.copy(alpha = 0.3f),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 1f
                            )
                        }

                        // Draw each BufferSlot spanning [birth..death] vertically and [offset..offset+size) horizontally
                        slots.forEachIndexed { idx, slot ->
                            val xStart = (slot.offset / totalBytes) * size.width
                            val blockW = ((slot.size / totalBytes) * size.width).coerceAtLeast(8f)
                            val yStart = slot.birth * rowHeight + 8f
                            val spanRows = (slot.death - slot.birth + 1).coerceAtLeast(1)
                            val blockH = (spanRows * rowHeight - 12f).coerceAtLeast(18f)

                            val baseColor = if (slot.isScratchPad) tertiaryColor else palette[idx % palette.size]
                            val isSelected = slot.tensorId == state.selectedSlotId

                            drawRoundRect(
                                color = baseColor.copy(alpha = if (isSelected) 0.92f else 0.62f),
                                topLeft = Offset(xStart, yStart),
                                size = Size(blockW, blockH),
                                cornerRadius = CornerRadius(10f, 10f)
                            )
                            drawRoundRect(
                                color = if (isSelected) Color.White else baseColor,
                                topLeft = Offset(xStart, yStart),
                                size = Size(blockW, blockH),
                                cornerRadius = CornerRadius(10f, 10f),
                                style = Stroke(width = if (isSelected) 3.5f else 1.5f)
                            )
                        }
                    }

                    // Legend
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        LegendDot(color = primaryColor, text = "Activation Tensor")
                        LegendDot(color = tertiaryColor, text = "Conv2D 2D Pad Buffer")
                    }

                    // Tappable Slot Chips
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        slots.forEach { slot ->
                            SlotDetailRow(
                                slot = slot,
                                selected = slot.tensorId == state.selectedSlotId,
                                onClick = { onSelectSlot(slot.tensorId) }
                            )
                        }
                    }

                    if (selectedSlot != null) {
                        val coLive = slots.filter {
                            it.tensorId != selectedSlot.tensorId &&
                                !(it.death < selectedSlot.birth || selectedSlot.death < it.birth)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Disjointness Witness: ${selectedSlot.label}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Byte slice [${selectedSlot.offset} .. ${selectedSlot.offset + selectedSlot.size}) | Liveness steps [${selectedSlot.birth} .. ${selectedSlot.death}]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = if (coLive.isEmpty()) {
                                        "No simultaneously live tensors."
                                    } else {
                                        "Verified disjoint from co-live: " + coLive.joinToString {
                                            "${it.label.substringBefore(' ')}[${it.offset}..${it.offset + it.size})"
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Conv2D 2D Spatial Padding & Stride Safety Witnesses
        val convWitnesses = result.compiledLayers.mapNotNull { it.spatialWitness }
        if (convWitnesses.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GridOn,
                                contentDescription = "Conv2D spatial proofs",
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Conv2D Spatial & Stride Proofs",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        convWitnesses.forEach { w ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "${w.layerName}: ${w.inH}×${w.inW}×${w.inC} → ${w.outH}×${w.outW}×${w.outC}",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = "kernel=${w.kH}×${w.kW}  pad=${w.pad}  stride=${w.stride}  padded=${w.paddedH}×${w.paddedW}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                    Text(
                                        text = "Max read idx ${w.maxInputIndexRead} < ${w.allocatedReadSlotSize}B | Max write idx ${w.maxOutputIndexWritten} < ${w.allocatedOutputSlotSize}B",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Running Partial-Sum Int32 & SIMD Lane Headroom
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
                            imageVector = Icons.Filled.Security,
                            contentDescription = "Accumulator overflow headroom",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Accumulator & __SMLAD Lane Bounds",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    result.compiledLayers.forEach { cl ->
                        val absMax = max(kotlin.math.abs(cl.minPartialSum), kotlin.math.abs(cl.maxPartialSum))
                        val i32Ratio = (absMax.toDouble() / CertificateKernel.I32_MAX.toDouble())
                            .coerceIn(0.004, 1.0).toFloat()

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "L${cl.index} ${cl.name}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "i32 [${cl.minPartialSum}, ${cl.maxPartialSum}]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { i32Ratio },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Text(
                                text = "__SMLAD pair ∈ [${cl.minSimdLanePair}, ${cl.maxSimdLanePair}] ⊂ [-32768, 32767]",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SlotDetailRow(
    slot: BufferSlot,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("arena_slot_${slot.tensorId}"),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = slot.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "live=[${slot.birth}, ${slot.death}]",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "@${slot.offset} (+${slot.size}B)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (slot.isScratchPad) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
            )
        }
    }
}
