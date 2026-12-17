package com.example.compiler

import kotlin.math.roundToInt

/**
 * Curated quantized neural network presets including Conv2D Vision and MLP edge models.
 */
object ModelPresets {

    private fun quantizeWeights(weightsFp: List<List<Double>>, wScale: Double): List<List<Int>> {
        return weightsFp.map { row ->
            row.map { v -> (v / wScale).roundToInt().coerceIn(-127, 127) }
        }
    }

    val visionCnn: NetworkPreset by lazy {
        // Input: 6x6x1 grayscale micro-patch (36 bytes)
        // Conv0: 3x3, pad=1, stride=2, outC=2 -> padded 8x8x1 (64B), output 3x3x2 (18B)
        val c0Fp = listOf(
            // Edge detector kernel (3x3x1 = 9 weights)
            listOf(0.18, 0.24, 0.18, -0.05, 0.0, 0.05, -0.18, -0.24, -0.18),
            // Blob/center kernel
            listOf(-0.10, 0.12, -0.10, 0.12, 0.30, 0.12, -0.10, 0.12, -0.10)
        )
        val c0Bias = listOf(0.02, -0.01)
        val c0WScale = 0.004

        // Conv1: 2x2, pad=0, stride=1, inC=2, outC=4 -> input 3x3x2, output 2x2x4 (16B)
        // Kernel flat len = 2 * 2 * 2 = 8
        val c1Fp = listOf(
            listOf(0.16, -0.12, 0.14, 0.10, -0.15, 0.18, 0.11, -0.09),
            listOf(-0.14, 0.18, -0.10, 0.16, 0.12, -0.14, 0.15, 0.11),
            listOf(0.12, 0.15, -0.18, 0.14, 0.16, -0.11, -0.13, 0.17),
            listOf(-0.17, 0.11, 0.16, -0.13, 0.14, 0.15, -0.12, 0.18)
        )
        val c1Bias = listOf(0.01, -0.01, 0.02, 0.0)
        val c1WScale = 0.004

        // Linear head: 16 -> 2
        val fcFp = listOf(
            listOf(0.18, -0.14, 0.16, -0.11, 0.15, -0.12, 0.13, -0.10, 0.14, -0.16, 0.11, 0.15, -0.13, 0.12, -0.17, 0.19),
            listOf(-0.15, 0.17, -0.12, 0.18, -0.14, 0.16, -0.11, 0.15, -0.16, 0.13, -0.14, -0.10, 0.19, -0.15, 0.14, -0.12)
        )
        val fcBias = listOf(0.01, -0.01)
        val fcWScale = 0.005

        NetworkPreset(
            id = "vision_cnn",
            title = "Vision Edge CNN",
            subtitle = "Conv2D(p=1,s=2) → Conv2D → Dense (6×6×1)",
            architectureLabel = "6×6×1 → Conv(3×3,p1,s2) → Conv(2×2) → FC(2)",
            isConvNet = true,
            inputH = 6,
            inputW = 6,
            inputC = 1,
            inputLabels = List(36) { idx -> "px[${idx / 6},${idx % 6}]" },
            outputLabels = listOf("Defect", "Nominal"),
            inMin = List(36) { -1.0 },
            inMax = List(36) { 1.0 },
            defaultInScale = 0.01,
            inZp = 0,
            defaultDeclaredEps = 0.25,
            layers = listOf(
                Conv2dLayerSpec(
                    name = "conv0_pad1_s2",
                    inH = 6,
                    inW = 6,
                    inC = 1,
                    outC = 2,
                    kH = 3,
                    kW = 3,
                    stride = 2,
                    pad = 1,
                    weightsFp = c0Fp,
                    biasesFp = c0Bias,
                    weightsQ = quantizeWeights(c0Fp, c0WScale),
                    wScale = c0WScale,
                    outScale = 0.025,
                    outZp = -128,
                    relu = true
                ),
                Conv2dLayerSpec(
                    name = "conv1_2x2",
                    inH = 3,
                    inW = 3,
                    inC = 2,
                    outC = 4,
                    kH = 2,
                    kW = 2,
                    stride = 1,
                    pad = 0,
                    weightsFp = c1Fp,
                    biasesFp = c1Bias,
                    weightsQ = quantizeWeights(c1Fp, c1WScale),
                    wScale = c1WScale,
                    outScale = 0.03,
                    outZp = -128,
                    relu = true
                ),
                LinearLayerSpec(
                    name = "fc_head",
                    inDim = 16,
                    outDim = 2,
                    weightsFp = fcFp,
                    biasesFp = fcBias,
                    weightsQ = quantizeWeights(fcFp, fcWScale),
                    wScale = fcWScale,
                    outScale = 0.04,
                    outZp = 0,
                    relu = false
                )
            )
        )
    }

    val tinyMlp: NetworkPreset by lazy {
        val w0Fp = listOf(
            listOf(0.25, -0.50, 0.125, 0.375),
            listOf(-0.25, 0.25, 0.50, -0.125),
            listOf(0.125, 0.125, -0.25, 0.25),
            listOf(-0.375, 0.50, 0.25, -0.25),
            listOf(0.50, 0.25, -0.125, 0.125),
            listOf(-0.125, -0.25, 0.375, 0.50)
        )
        val b0Fp = listOf(0.05, -0.02, 0.01, 0.0, 0.03, -0.04)
        val w0Scale = 0.005

        val w1Fp = listOf(
            listOf(0.30, -0.20, 0.40, -0.10, 0.25, -0.35),
            listOf(-0.25, 0.35, -0.15, 0.40, -0.30, 0.20)
        )
        val b1Fp = listOf(0.01, -0.01)
        val w1Scale = 0.005

        NetworkPreset(
            id = "tiny_mlp",
            title = "Tiny Classifier",
            subtitle = "2-layer ReLU MLP (4 → 6 → 2)",
            architectureLabel = "4 → 6 (ReLU) → 2",
            isConvNet = false,
            inputH = 1,
            inputW = 4,
            inputC = 1,
            inputLabels = listOf("x[0] Accel X", "x[1] Accel Y", "x[2] Gyro Z", "x[3] Temp"),
            outputLabels = listOf("Class A", "Class B"),
            inMin = listOf(-1.0, -1.0, -1.0, -1.0),
            inMax = listOf(1.0, 1.0, 1.0, 1.0),
            defaultInScale = 0.01,
            inZp = 0,
            defaultDeclaredEps = 0.12,
            layers = listOf(
                LinearLayerSpec(
                    name = "fc0_relu",
                    inDim = 4,
                    outDim = 6,
                    weightsFp = w0Fp,
                    biasesFp = b0Fp,
                    weightsQ = quantizeWeights(w0Fp, w0Scale),
                    wScale = w0Scale,
                    outScale = 0.02,
                    outZp = -128,
                    relu = true
                ),
                LinearLayerSpec(
                    name = "fc1_out",
                    inDim = 6,
                    outDim = 2,
                    weightsFp = w1Fp,
                    biasesFp = b1Fp,
                    weightsQ = quantizeWeights(w1Fp, w1Scale),
                    wScale = w1Scale,
                    outScale = 0.03,
                    outZp = 0,
                    relu = false
                )
            )
        )
    }

    val motorAnomaly: NetworkPreset by lazy {
        // 1D/2D Temporal Patch 4x2x1 -> Conv2D(2x2, pad=1, stride=1, outC=2) -> 5x3x2?
        // Let's keep Motor Anomaly as a crisp 3-layer sensor MLP (6 -> 8 -> 4 -> 2)
        val w0Fp = listOf(
            listOf(0.18, -0.22, 0.14, 0.08, -0.15, 0.21),
            listOf(-0.16, 0.24, -0.11, 0.19, 0.12, -0.09),
            listOf(0.21, 0.11, -0.26, 0.14, -0.18, 0.10),
            listOf(-0.12, -0.19, 0.22, 0.16, 0.20, -0.14),
            listOf(0.15, -0.13, 0.09, -0.24, 0.18, 0.22),
            listOf(-0.23, 0.17, 0.15, -0.11, 0.14, 0.19),
            listOf(0.11, 0.20, -0.17, 0.23, -0.12, -0.16),
            listOf(-0.19, 0.12, 0.25, -0.15, 0.21, 0.08)
        )
        val b0Fp = listOf(0.02, -0.01, 0.03, 0.0, -0.02, 0.01, 0.02, -0.03)
        val w0Scale = 0.004

        val w1Fp = listOf(
            listOf(0.22, -0.14, 0.18, -0.12, 0.16, -0.20, 0.11, 0.15),
            listOf(-0.15, 0.21, -0.13, 0.19, -0.14, 0.17, 0.20, -0.12),
            listOf(0.14, 0.18, 0.20, -0.16, 0.12, -0.15, -0.19, 0.22),
            listOf(-0.19, 0.12, -0.17, 0.24, 0.15, 0.11, -0.13, 0.16)
        )
        val b1Fp = listOf(0.01, -0.02, 0.02, -0.01)
        val w1Scale = 0.004

        val w2Fp = listOf(
            listOf(0.28, -0.22, 0.19, -0.14),
            listOf(-0.24, 0.26, -0.15, 0.21)
        )
        val b2Fp = listOf(0.01, -0.01)
        val w2Scale = 0.005

        NetworkPreset(
            id = "motor_anomaly",
            title = "Motor Anomaly",
            subtitle = "3-layer bearing fault MLP (6 → 8 → 4 → 2)",
            architectureLabel = "6 → 8 (ReLU) → 4 (ReLU) → 2",
            isConvNet = false,
            inputH = 1,
            inputW = 6,
            inputC = 1,
            inputLabels = listOf(
                "x[0] RMS Vib",
                "x[1] Peak Hz",
                "x[2] Kurtosis",
                "x[3] Current",
                "x[4] Stator °C",
                "x[5] Flux"
            ),
            outputLabels = listOf("Nominal", "Fault"),
            inMin = List(6) { -1.0 },
            inMax = List(6) { 1.0 },
            defaultInScale = 0.01,
            inZp = 0,
            defaultDeclaredEps = 0.25,
            layers = listOf(
                LinearLayerSpec(
                    name = "enc0_relu",
                    inDim = 6,
                    outDim = 8,
                    weightsFp = w0Fp,
                    biasesFp = b0Fp,
                    weightsQ = quantizeWeights(w0Fp, w0Scale),
                    wScale = w0Scale,
                    outScale = 0.025,
                    outZp = -128,
                    relu = true
                ),
                LinearLayerSpec(
                    name = "enc1_relu",
                    inDim = 8,
                    outDim = 4,
                    weightsFp = w1Fp,
                    biasesFp = b1Fp,
                    weightsQ = quantizeWeights(w1Fp, w1Scale),
                    wScale = w1Scale,
                    outScale = 0.03,
                    outZp = -128,
                    relu = true
                ),
                LinearLayerSpec(
                    name = "head_out",
                    inDim = 4,
                    outDim = 2,
                    weightsFp = w2Fp,
                    biasesFp = b2Fp,
                    weightsQ = quantizeWeights(w2Fp, w2Scale),
                    wScale = w2Scale,
                    outScale = 0.035,
                    outZp = 0,
                    relu = false
                )
            )
        )
    }

    val all: List<NetworkPreset> = listOf(visionCnn, tinyMlp, motorAnomaly)

    fun byId(id: String): NetworkPreset = all.firstOrNull { it.id == id } ?: visionCnn
}
