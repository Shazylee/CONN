package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.compiler.ModelPresets
import com.example.compiler.TargetProfile
import com.example.ui.CompilerUiState
import com.example.ui.components.CertificationStatusPill
import com.example.ui.components.MetricBadge
import com.example.ui.components.SelectablePillChip
import com.example.ui.components.TheoremCheckRow
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompileScreen(
    state: CompilerUiState,
    onSelectPreset: (String) -> Unit,
    onDeclaredEpsChange: (Double) -> Unit,
    onInScaleChange: (Double) -> Unit,
    onOutScaleFactorChange: (Double) -> Unit,
    onAlignmentChange: (Int) -> Unit,
    onUnrollChange: (Int) -> Unit,
    onTargetProfileChange: (TargetProfile) -> Unit,
    onTogglePatchPixel: (Int) -> Unit,
    onUpdateTestInput: (Int, Double) -> Unit,
    onApplyEdgePattern: () -> Unit,
    onRandomizeInputs: () -> Unit,
    onWorstCaseInputs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val result = state.compilation
    val preset = result.preset
    val report = result.verificationReport
    val comparison = state.comparison
    val savingsPct = if (result.naiveBytes > 0) {
        ((1.0 - result.arenaBytes.toDouble() / result.naiveBytes.toDouble()) * 100.0).toInt()
    } else 0

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Schematic Banner
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(
                    1.dp,
                    if (report.allPassed) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                    }
                ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_lattice),
                        contentDescription = stringResource(id = R.string.hero_banner_desc),
                        contentScale = ContentScale.Crop,
                        alpha = 0.42f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.25f),
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = preset.architectureLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            CertificationStatusPill(certified = report.allPassed)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricBadge(
                                label = "Static Arena",
                                value = "${result.arenaBytes} B (-$savingsPct%)",
                                highlight = true,
                                modifier = Modifier.weight(1f)
                            )
                            MetricBadge(
                                label = "Certified ε",
                                value = String.format("%.4f", result.certifiedErrorBound),
                                modifier = Modifier.weight(1f)
                            )
                            MetricBadge(
                                label = "Budget ε",
                                value = String.format("%.3f", state.config.declaredEps),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Preset Selector
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Memory,
                        contentDescription = "Model presets",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Quantized Network Spec",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ModelPresets.all.forEach { p ->
                        val selected = p.id == state.config.presetId
                        Card(
                            modifier = Modifier
                                .width(205.dp)
                                .clickable { onSelectPreset(p.id) }
                                .testTag("preset_${p.id}"),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = p.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (p.isConvNet) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "CONV2D",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = p.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compiler Constraints & Hardware Target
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
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "Compiler parameters",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Compiler & Target Constraints",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    // Target Profile (SIMD vs Scalar)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Target Lowering Profile",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TargetProfile.entries.forEach { profile ->
                                SelectablePillChip(
                                    label = profile.label,
                                    selected = state.config.targetProfile == profile,
                                    onClick = { onTargetProfileChange(profile) },
                                    testTag = "target_${profile.name}",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = state.config.targetProfile.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                    // Declared Error Budget Slider
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Declared Numerical Budget (ε)",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = String.format("%.3f", state.config.declaredEps),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (result.finalErrScaled <= result.declaredEpsScaled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        Slider(
                            value = state.config.declaredEps.toFloat(),
                            onValueChange = { onDeclaredEpsChange(it.toDouble()) },
                            valueRange = 0.02f..0.60f,
                            modifier = Modifier.testTag("declared_eps_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }

                    // Input Scale & Out Scale Factor
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Input Quantization Scale (in_scale)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(0.005, 0.01, 0.02, 0.04).forEach { s ->
                                SelectablePillChip(
                                    label = s.toString(),
                                    selected = abs(state.config.inScale - s) < 1e-6,
                                    onClick = { onInScaleChange(s) },
                                    testTag = "in_scale_$s"
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Activation Out-Scale Multiplier (Saturation vs Precision)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(0.5, 1.0, 1.5, 2.0).forEach { f ->
                                SelectablePillChip(
                                    label = "${f}x",
                                    selected = abs(state.config.outScaleFactor - f) < 1e-6,
                                    onClick = { onOutScaleFactorChange(f) },
                                    testTag = "out_scale_${f}x"
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Arena Alignment",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(4, 16).forEach { a ->
                                    SelectablePillChip(
                                        label = "${a}B",
                                        selected = state.config.alignmentBytes == a ||
                                            (state.config.targetProfile == TargetProfile.CORTEX_M_SIMD && a == 16),
                                        onClick = { onAlignmentChange(a) },
                                        testTag = "align_${a}b",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "MAC Unroll",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1, 4).forEach { u ->
                                    SelectablePillChip(
                                        label = "${u}x",
                                        selected = state.config.unrollFactor == u,
                                        onClick = { onUnrollChange(u) },
                                        testTag = "unroll_${u}x",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Independent Trusted Verifier Kernel Checklist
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VerifiedUser,
                                contentDescription = "Trusted certificate kernel",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Trusted Kernel Proofs",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "${report.checks.count { it.passed }}/${report.checks.size} QED",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (report.allPassed) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    report.checks.forEach { check ->
                        TheoremCheckRow(check = check)
                    }
                }
            }
        }

        // Live fp32 Reference vs Compiled Edge Equivalence Tester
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Science,
                                contentDescription = "Live equivalence tester",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Live fp32 vs Edge int8 Check",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onApplyEdgePattern,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("edge_pattern_btn"),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (preset.isConvNet) "Edge Patch" else "Preset", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onRandomizeInputs,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("random_input_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shuffle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Random", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onWorstCaseInputs,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("corner_input_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Corner", maxLines = 1)
                        }
                    }

                    if (preset.isConvNet) {
                        Text(
                            text = "Tap any cell in the ${preset.inputH}×${preset.inputW} patch to cycle pixel intensity (-0.85 / 0.0 / +0.85):",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (r in 0 until preset.inputH) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (c in 0 until preset.inputW) {
                                        val idx = r * preset.inputW + c
                                        val v = state.testInputs.getOrElse(idx) { 0.0 }
                                        val norm = ((v + 1.0) / 2.0).coerceIn(0.0, 1.0).toFloat()
                                        val cellColor = Color(
                                            red = 0.04f + 0.15f * norm,
                                            green = 0.10f + 0.78f * norm,
                                            blue = 0.22f + 0.50f * norm
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .aspectRatio(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(cellColor)
                                                .border(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                                    RoundedCornerShape(6.dp)
                                                )
                                                .clickable { onTogglePatchPixel(idx) }
                                                .testTag("patch_cell_$idx"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = String.format("%+.1f", v),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (norm > 0.55f) Color(0xFF04141F) else Color(0xFFE6F1FF)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        preset.inputLabels.forEachIndexed { idx, label ->
                            val value = state.testInputs.getOrElse(idx) { 0.0 }
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(text = label, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        text = String.format("%+.2f (q=%d)", value, comparison.quantizedInputs.getOrElse(idx) { 0 }),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Slider(
                                    value = value.toFloat(),
                                    onValueChange = { onUpdateTestInput(idx, it.toDouble()) },
                                    valueRange = -1.0f..1.0f,
                                    modifier = Modifier.testTag("input_slider_$idx")
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                    // Output Comparison Rows
                    preset.outputLabels.forEachIndexed { idx, label ->
                        val refVal = comparison.refOutputsFp.getOrElse(idx) { 0.0 }
                        val edgeQ = comparison.edgeOutputsQ.getOrElse(idx) { 0 }
                        val edgeDequant = comparison.edgeOutputsDequant.getOrElse(idx) { 0.0 }
                        val err = comparison.perOutputAbsError.getOrElse(idx) { 0.0 }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = String.format("fp32=%+.4f  |  int8=%d (%+.4f)", refVal, edgeQ, edgeDequant),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = String.format("Δ=%.4f", err),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Soundness Sandwich Summary: Observed <= Certified <= Budget
                    val obs = comparison.observedMaxError
                    val cert = result.certifiedErrorBound
                    val budget = state.config.declaredEps
                    val ratio = if (cert > 0) (obs / cert).coerceIn(0.0, 1.0).toFloat() else 0f

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Observed L∞ Error vs Certified Bound",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = String.format("%.4f ≤ %.4f ≤ %.3f", obs, cert, budget),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (obs <= cert && cert <= budget) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }
    }
}
