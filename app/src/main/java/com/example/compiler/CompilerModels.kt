package com.example.compiler

import kotlin.math.abs

/**
 * Pure domain & compiler data structures for CertiQNN (Linear + Conv2D + SIMD).
 */
sealed interface LayerSpec {
    val name: String
    val inDim: Int
    val outDim: Int
    val weightsFp: List<List<Double>> // [outDimOrOutC][inDimOrKernelFlat]
    val biasesFp: List<Double>        // [outDimOrOutC]
    val weightsQ: List<List<Int>>
    val wScale: Double
    val outScale: Double
    val outZp: Int
    val relu: Boolean
}

data class LinearLayerSpec(
    override val name: String,
    override val inDim: Int,
    override val outDim: Int,
    override val weightsFp: List<List<Double>>,
    override val biasesFp: List<Double>,
    override val weightsQ: List<List<Int>>,
    override val wScale: Double,
    override val outScale: Double,
    override val outZp: Int,
    override val relu: Boolean
) : LayerSpec

data class Conv2dLayerSpec(
    override val name: String,
    val inH: Int,
    val inW: Int,
    val inC: Int,
    val outC: Int,
    val kH: Int,
    val kW: Int,
    val stride: Int,
    val pad: Int,
    override val weightsFp: List<List<Double>>, // [outC][kH * kW * inC]
    override val biasesFp: List<Double>,        // [outC]
    override val weightsQ: List<List<Int>>,
    override val wScale: Double,
    override val outScale: Double,
    override val outZp: Int,
    override val relu: Boolean
) : LayerSpec {
    val paddedH: Int get() = inH + 2 * pad
    val paddedW: Int get() = inW + 2 * pad
    val outH: Int get() = (paddedH - kH) / stride + 1
    val outW: Int get() = (paddedW - kW) / stride + 1
    val kernelFlatLen: Int get() = kH * kW * inC
    override val inDim: Int get() = inH * inW * inC
    override val outDim: Int get() = outH * outW * outC
}

data class NetworkPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val architectureLabel: String,
    val isConvNet: Boolean,
    val inputH: Int,
    val inputW: Int,
    val inputC: Int,
    val inputLabels: List<String>,
    val outputLabels: List<String>,
    val inMin: List<Double>,
    val inMax: List<Double>,
    val defaultInScale: Double,
    val inZp: Int,
    val defaultDeclaredEps: Double,
    val layers: List<LayerSpec>
)

enum class TargetProfile(val label: String, val description: String) {
    C99_ACSL("C99 + ACSL", "Frama-C / CompCert verified scalar contracts"),
    CORTEX_M_SIMD("Cortex-M SIMD", "16B aligned __SMLAD dual-16b MAC schedule")
}

data class CompilerConfig(
    val presetId: String = "vision_cnn",
    val declaredEps: Double = 0.25,
    val inScale: Double = 0.01,
    val outScaleFactor: Double = 1.0,
    val alignmentBytes: Int = 16,
    val unrollFactor: Int = 4,
    val targetProfile: TargetProfile = TargetProfile.CORTEX_M_SIMD
)

data class BufferSlot(
    val tensorId: Int,
    val label: String,
    val isScratchPad: Boolean,
    val birth: Int,
    val death: Int,
    val offset: Int,
    val size: Int
)

data class Conv2dSpatialWitness(
    val layerIndex: Int,
    val layerName: String,
    val inH: Int,
    val inW: Int,
    val inC: Int,
    val pad: Int,
    val stride: Int,
    val kH: Int,
    val kW: Int,
    val outH: Int,
    val outW: Int,
    val outC: Int,
    val paddedH: Int,
    val paddedW: Int,
    val maxInputIndexRead: Int,
    val allocatedReadSlotSize: Int,
    val maxOutputIndexWritten: Int,
    val allocatedOutputSlotSize: Int
)

data class LayerErrorBreakdown(
    val layerIndex: Int,
    val layerName: String,
    val isConv2d: Boolean,
    val wL1Max: Double,
    val propagatedError: Double,
    val weightQuantError: Double,
    val biasQuantError: Double,
    val requantError: Double,
    val totalErrorAfterLayer: Double,
    val wL1Scaled: Long,
    val wErrScaled: Long,
    val bErrScaled: Long,
    val reqErrScaled: Long,
    val composedErrScaled: Long
)

data class CompiledLayerInfo(
    val index: Int,
    val name: String,
    val isConv2d: Boolean,
    val convSpec: Conv2dLayerSpec?,
    val spatialWitness: Conv2dSpatialWitness?,
    val inDim: Int,
    val outDim: Int,
    val inOffset: Int,
    val scratchOffset: Int?, // Padded 2D staging buffer offset if pad > 0
    val outOffset: Int,
    val weightsQ: List<List<Int>>,
    val foldedBiases: List<Int>,
    val multiplierM: Long,
    val shift: Int,
    val outScale: Double,
    val outZp: Int,
    val relu: Boolean,
    val minPartialSum: Long,
    val maxPartialSum: Long,
    val minSimdLanePair: Long,
    val maxSimdLanePair: Long,
    val maxUnclampedQ: Int,
    val minUnclampedQ: Int,
    val saturationDetected: Boolean,
    val errorBreakdown: LayerErrorBreakdown
)

data class TheoremCheckResult(
    val theoremName: String,
    val title: String,
    val passed: Boolean,
    val detail: String
)

data class VerificationCertificateReport(
    val allPassed: Boolean,
    val checks: List<TheoremCheckResult>,
    val verifiedFinalErrScaled: Long,
    val declaredEpsScaled: Long
)

data class CompilationResult(
    val config: CompilerConfig,
    val preset: NetworkPreset,
    val slots: List<BufferSlot>,
    val arenaBytes: Int,
    val naiveBytes: Int,
    val compiledLayers: List<CompiledLayerInfo>,
    val initErrScaled: Long,
    val finalErrScaled: Long,
    val declaredEpsScaled: Long,
    val certifiedErrorBound: Double,
    val cCode: String,
    val leanCertificate: String,
    val verificationReport: VerificationCertificateReport
)

data class InferenceComparison(
    val inputsFp: List<Double>,
    val quantizedInputs: List<Int>,
    val refOutputsFp: List<Double>,
    val edgeOutputsQ: List<Int>,
    val edgeOutputsDequant: List<Double>,
    val perOutputAbsError: List<Double>,
    val observedMaxError: Double
) {
    fun maxDiff(): Double = perOutputAbsError.maxOfOrNull { abs(it) } ?: 0.0
}
