package com.example.compiler

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Independent Trusted Verifier Kernel.
 * Re-validates emitted arena layout (including Conv2D padded 2D scratch buffers),
 * liveness disjointness, 2D sliding-window spatial bounds, int32 partial-sum bounds,
 * SIMD __SMLAD 16-bit lane safety, saturation freedom, and compositional error budget.
 */
object CertificateKernel {
    const val SCALE_FP: Long = 1_000_000_000L
    const val I32_MIN: Long = -2_147_483_648L
    const val I32_MAX: Long = 2_147_483_647L
    const val I16_MIN: Long = -32_768L
    const val I16_MAX: Long = 32_767L

    fun verify(
        slots: List<BufferSlot>,
        arenaBytes: Int,
        alignmentBytes: Int,
        compiledLayers: List<CompiledLayerInfo>,
        initErrScaled: Long,
        declaredEpsScaled: Long
    ): VerificationCertificateReport {
        val checks = mutableListOf<TheoremCheckResult>()

        // 1. memory_safety_certified
        val outOfBounds = slots.filter { it.offset < 0 || it.offset + it.size > arenaBytes }
        val unaligned = slots.filter { alignmentBytes > 1 && (it.offset % alignmentBytes) != 0 }
        val overlappingPairs = mutableListOf<String>()
        for (i in slots.indices) {
            for (j in i + 1 until slots.size) {
                val a = slots[i]
                val b = slots[j]
                val liveOverlap = !(a.death < b.birth || b.death < a.birth)
                val memDisjoint = (a.offset + a.size <= b.offset) || (b.offset + b.size <= a.offset)
                if (liveOverlap && !memDisjoint) {
                    overlappingPairs.add("T${a.tensorId}[${a.offset}..${a.offset + a.size}) vs T${b.tensorId}[${b.offset}..${b.offset + b.size})")
                }
            }
        }
        val memSafe = outOfBounds.isEmpty() && unaligned.isEmpty() && overlappingPairs.isEmpty()
        val scratchCount = slots.count { it.isScratchPad }
        val memDetail = when {
            outOfBounds.isNotEmpty() -> "Out-of-bounds slots: ${outOfBounds.joinToString { it.label }}"
            unaligned.isNotEmpty() -> "Unaligned offsets for ${alignmentBytes}B SIMD boundary"
            overlappingPairs.isNotEmpty() -> "Aliasing hazard: ${overlappingPairs.first()}"
            else -> "${slots.size} slots ($scratchCount 2D pad) in $arenaBytes B, ${alignmentBytes}B aligned, zero aliasing"
        }
        checks.add(
            TheoremCheckResult(
                theoremName = "memory_safety_certified",
                title = "Arena & 2D Pad Disjointness",
                passed = memSafe,
                detail = memDetail
            )
        )

        // 2. conv2d_spatial_bounds_certified
        val convWitnesses = compiledLayers.mapNotNull { it.spatialWitness }
        val badSpatial = convWitnesses.filter { w ->
            val maxOh = w.outH - 1
            val maxOw = w.outW - 1
            val maxIh = maxOh * w.stride + (w.kH - 1)
            val maxIw = maxOw * w.stride + (w.kW - 1)
            val spatialFit = (w.outH > 0 && w.outW > 0) &&
                (maxIh < w.paddedH) && (maxIw < w.paddedW) &&
                (w.maxInputIndexRead < w.allocatedReadSlotSize) &&
                (w.maxOutputIndexWritten < w.allocatedOutputSlotSize)
            !spatialFit
        }
        val spatialSafe = badSpatial.isEmpty()
        val spatialDetail = if (convWitnesses.isEmpty()) {
            "Linear graph (0 Conv2D sliding-window tensors)"
        } else if (spatialSafe) {
            "${convWitnesses.size} Conv2D window/pad bounds verified strictly inside arena slots"
        } else {
            "Spatial OOB in ${badSpatial.joinToString { it.layerName }}"
        }
        checks.add(
            TheoremCheckResult(
                theoremName = "conv2d_spatial_bounds_certified",
                title = "Conv2D Padding & Stride Spatial Safety",
                passed = spatialSafe,
                detail = spatialDetail
            )
        )

        // 3. no_int32_overflow & simd_smlad_lane_safe
        val overflowLayers = compiledLayers.filter {
            it.minPartialSum < I32_MIN || it.maxPartialSum > I32_MAX
        }
        val simdUnsafeLayers = compiledLayers.filter {
            it.minSimdLanePair < I16_MIN || it.maxSimdLanePair > I16_MAX
        }
        val worstLo = compiledLayers.minOfOrNull { it.minPartialSum } ?: 0L
        val worstHi = compiledLayers.maxOfOrNull { it.maxPartialSum } ?: 0L
        val laneLo = compiledLayers.minOfOrNull { it.minSimdLanePair } ?: 0L
        val laneHi = compiledLayers.maxOfOrNull { it.maxSimdLanePair } ?: 0L
        val noOverflow = overflowLayers.isEmpty() && simdUnsafeLayers.isEmpty()
        checks.add(
            TheoremCheckResult(
                theoremName = "no_int32_overflow",
                title = "Int32 Accumulator & SIMD Lane Safety",
                passed = noOverflow,
                detail = if (noOverflow) {
                    "Partial sums [$worstLo, $worstHi] ⊂ i32; __SMLAD pairs [$laneLo, $laneHi] ⊂ i16"
                } else {
                    "Overflow risk in ${(overflowLayers + simdUnsafeLayers).joinToString { it.name }}"
                }
            )
        )

        // 4. no_silent_saturation
        val satLayers = compiledLayers.filter { it.saturationDetected }
        val noSat = satLayers.isEmpty()
        val maxUnclamped = compiledLayers.maxOfOrNull { it.maxUnclampedQ } ?: 0
        val minUnclamped = compiledLayers.minOfOrNull { it.minUnclampedQ } ?: 0
        checks.add(
            TheoremCheckResult(
                theoremName = "no_silent_saturation",
                title = "Requantization Saturation Guard",
                passed = noSat,
                detail = if (noSat) {
                    "Unclamped range [$minUnclamped, $maxUnclamped] fits int8 without clipping loss"
                } else {
                    "Silent int8 clipping in ${satLayers.joinToString { it.name }} (widen out_scale)"
                }
            )
        )

        // 5. numerical_error_within_budget (exact replay of Lean 4 stepErr)
        var errCursor = initErrScaled
        for (cl in compiledLayers) {
            val eb = cl.errorBreakdown
            errCursor = ((eb.wL1Scaled * errCursor + SCALE_FP - 1L) / SCALE_FP) +
                eb.wErrScaled + eb.bErrScaled + eb.reqErrScaled
        }
        val withinBudget = errCursor <= declaredEpsScaled
        val errDisplay = String.format("%.4f", errCursor.toDouble() / SCALE_FP)
        val declDisplay = String.format("%.4f", declaredEpsScaled.toDouble() / SCALE_FP)
        checks.add(
            TheoremCheckResult(
                theoremName = "numerical_error_within_budget",
                title = "Compositional L∞ Error Budget",
                passed = withinBudget,
                detail = if (withinBudget) {
                    "Certified ε = $errDisplay ≤ declared $declDisplay"
                } else {
                    "Budget exceeded: certified ε = $errDisplay > declared $declDisplay"
                }
            )
        )

        return VerificationCertificateReport(
            allPassed = checks.all { it.passed },
            checks = checks,
            verifiedFinalErrScaled = errCursor,
            declaredEpsScaled = declaredEpsScaled
        )
    }
}

/**
 * Certifying QNN Compiler supporting Linear + Conv2D (2D padding & strides) + Cortex-M SIMD __SMLAD.
 */
object CertiQnnCompiler {

    private fun ceilScaled(value: Double): Long =
        ceil(value * CertificateKernel.SCALE_FP).toLong().coerceAtLeast(0L)

    private fun alignUp(value: Int, align: Int): Int {
        if (align <= 1) return value
        return ((value + align - 1) / align) * align
    }

    private fun bestDyadic(alpha: Double, maxShift: Int = 30): Pair<Long, Int> {
        var bestM = 0L
        var bestS = 1
        var bestErr = Double.POSITIVE_INFINITY
        for (s in 1..maxShift) {
            val scale = 1L shl s
            val m = (alpha * scale).roundToLong()
            if (m in 0L until (1L shl 31)) {
                val err = abs(alpha - m.toDouble() / scale.toDouble())
                if (err < bestErr) {
                    bestErr = err
                    bestM = m
                    bestS = s
                }
            }
        }
        return bestM to bestS
    }

    private data class ArenaPlan(
        val slots: List<BufferSlot>,
        val activationSlotByIndex: Map<Int, BufferSlot>,
        val padSlotByLayer: Map<Int, BufferSlot>,
        val arenaBytes: Int
    )

    /**
     * Liveness-based greedy first-fit static arena allocator.
     * Allocates both activation tensors T_0..T_L and 2D padded scratch buffers P_l for Conv2D layers with pad > 0.
     */
    private fun allocateArena(preset: NetworkPreset, align: Int): ArenaPlan {
        val nLayers = preset.layers.size
        val activationSlotByIndex = mutableMapOf<Int, BufferSlot>()
        val padSlotByLayer = mutableMapOf<Int, BufferSlot>()
        val allSlots = mutableListOf<BufferSlot>()
        var nextTid = 0

        fun placeSlot(label: String, isScratch: Boolean, birth: Int, death: Int, size: Int): BufferSlot {
            val conflicting = allSlots.filter { !(it.death < birth || death < it.birth) }
                .sortedBy { it.offset }

            var candidate = 0
            for (s in conflicting) {
                if (candidate + size <= s.offset) break
                if (s.offset + s.size > candidate) {
                    candidate = alignUp(s.offset + s.size, align)
                }
            }
            val slot = BufferSlot(
                tensorId = nextTid++,
                label = label,
                isScratchPad = isScratch,
                birth = birth,
                death = death,
                offset = candidate,
                size = size
            )
            allSlots.add(slot)
            return slot
        }

        // Input tensor T_0
        val firstDim = preset.layers.first().inDim
        activationSlotByIndex[0] = placeSlot(
            label = "T0 input",
            isScratch = false,
            birth = 0,
            death = 0,
            size = firstDim
        )

        for ((idx, layer) in preset.layers.withIndex()) {
            // If Conv2D has pad > 0, allocate a padded 2D spatial buffer live during step idx
            if (layer is Conv2dLayerSpec && layer.pad > 0) {
                val padSize = layer.paddedH * layer.paddedW * layer.inC
                val pSlot = placeSlot(
                    label = "P$idx ${layer.name} pad(${layer.paddedH}×${layer.paddedW}×${layer.inC})",
                    isScratch = true,
                    birth = idx,
                    death = idx,
                    size = padSize
                )
                padSlotByLayer[idx] = pSlot
            }

            // Output activation tensor T_{idx+1}
            val outBirth = idx
            val outDeath = if (idx == nLayers - 1) idx else idx + 1
            val label = if (idx == nLayers - 1) {
                "T${idx + 1} output"
            } else {
                "T${idx + 1} ${layer.name}"
            }
            activationSlotByIndex[idx + 1] = placeSlot(
                label = label,
                isScratch = false,
                birth = outBirth,
                death = outDeath,
                size = layer.outDim
            )
        }

        val rawMax = allSlots.maxOfOrNull { it.offset + it.size } ?: 0
        val arenaBytes = alignUp(rawMax, align)
        return ArenaPlan(allSlots, activationSlotByIndex, padSlotByLayer, arenaBytes)
    }

    private fun requantizeSim(accVal: Long, m: Long, shift: Int, outZp: Int, relu: Boolean): Int {
        val prod = accVal * m
        val rc = if (shift > 0) (1L shl (shift - 1)) else 0L
        val denom = 1L shl shift
        val scaled = if (prod >= 0L) {
            (prod + rc) / denom
        } else {
            -((-prod + rc) / denom)
        }
        val q = scaled + outZp.toLong()
        val lo = if (relu) outZp else -128
        return q.coerceIn(lo.toLong(), 127L).toInt()
    }

    fun compile(config: CompilerConfig): CompilationResult {
        val preset = ModelPresets.byId(config.presetId)
        val effectiveAlign = if (config.targetProfile == TargetProfile.CORTEX_M_SIMD) {
            max(config.alignmentBytes, 16)
        } else {
            config.alignmentBytes
        }

        val plan = allocateArena(preset, effectiveAlign)
        val slots = plan.slots
        val arenaBytes = plan.arenaBytes
        val naiveBytes = slots.sumOf { alignUp(it.size, effectiveAlign) }

        var curQMin = preset.inMin.map { lo ->
            ((lo / config.inScale).roundToInt() + preset.inZp).coerceIn(-128, 127)
        }
        var curQMax = preset.inMax.map { hi ->
            ((hi / config.inScale).roundToInt() + preset.inZp).coerceIn(-128, 127)
        }

        var curScale = config.inScale
        var curZp = preset.inZp
        var curErr = List(preset.layers.first().inDim) { 0.5 * config.inScale }

        val initErrScaled = ceilScaled(curErr.maxOrNull() ?: 0.0)
        var prevErrMaxScaled = initErrScaled

        val compiledLayers = mutableListOf<CompiledLayerInfo>()

        for ((idx, layer) in preset.layers.withIndex()) {
            val effectiveOutScale = (layer.outScale * config.outScaleFactor).coerceAtLeast(1e-5)
            val accScale = layer.wScale * curScale
            val alpha = accScale / effectiveOutScale
            val (m, shift) = bestDyadic(alpha)
            val alphaErr = abs(alpha - m.toDouble() / (1L shl shift).toDouble())

            val inSlot = plan.activationSlotByIndex.getValue(idx)
            val padSlot = plan.padSlotByLayer[idx]
            val outSlot = plan.activationSlotByIndex.getValue(idx + 1)

            val foldedBiases = mutableListOf<Int>()
            var layerMinPartial = 0L
            var layerMaxPartial = 0L
            var minSimdPair = 0L
            var maxSimdPair = 0L

            var maxWL1 = 0.0
            var maxPropErr = 0.0
            var maxWErrTerm = 0.0
            var maxBErr = 0.0
            var maxReqErr = 0.0
            var satDetected = false
            var worstUnclampedHi = Int.MIN_VALUE
            var worstUnclampedLo = Int.MAX_VALUE

            val nextQMin = MutableList(layer.outDim) { 0 }
            val nextQMax = MutableList(layer.outDim) { 0 }
            val nextErr = MutableList(layer.outDim) { 0.0 }

            val denom = 1L shl shift
            val rc = if (shift > 0) (1L shl (shift - 1)) else 0L

            if (layer is Conv2dLayerSpec) {
                val readSlotSize = padSlot?.size ?: inSlot.size
                val maxIh = (layer.outH - 1) * layer.stride + (layer.kH - 1)
                val maxIw = (layer.outW - 1) * layer.stride + (layer.kW - 1)
                val maxInIdxRead = ((maxIh * layer.paddedW + maxIw) * layer.inC + (layer.inC - 1))
                val maxOutIdxWritten = (layer.outH * layer.outW - 1) * layer.outC + (layer.outC - 1)

                val spatialWitness = Conv2dSpatialWitness(
                    layerIndex = idx,
                    layerName = layer.name,
                    inH = layer.inH,
                    inW = layer.inW,
                    inC = layer.inC,
                    pad = layer.pad,
                    stride = layer.stride,
                    kH = layer.kH,
                    kW = layer.kW,
                    outH = layer.outH,
                    outW = layer.outW,
                    outC = layer.outC,
                    paddedH = layer.paddedH,
                    paddedW = layer.paddedW,
                    maxInputIndexRead = maxInIdxRead,
                    allocatedReadSlotSize = readSlotSize,
                    maxOutputIndexWritten = maxOutIdxWritten,
                    allocatedOutputSlotSize = outSlot.size
                )

                for (oc in 0 until layer.outC) {
                    val wSum = layer.weightsQ[oc].sum()
                    val bQ = (layer.biasesFp[oc] / accScale).roundToInt()
                    val bFolded = bQ - curZp * wSum
                    foldedBiases.add(bFolded)
                    val bErr = abs(layer.biasesFp[oc] - accScale * bQ)
                    maxBErr = max(maxBErr, bErr)

                    val wL1 = layer.weightsFp[oc].sumOf { abs(it) }
                    maxWL1 = max(maxWL1, wL1)

                    for (oh in 0 until layer.outH) {
                        for (ow in 0 until layer.outW) {
                            val outFlat = (oh * layer.outW + ow) * layer.outC + oc
                            var rMin = bFolded.toLong()
                            var rMax = bFolded.toLong()
                            layerMinPartial = min(layerMinPartial, rMin)
                            layerMaxPartial = max(layerMaxPartial, rMax)

                            var accMin = bQ.toLong()
                            var accMax = bQ.toLong()
                            var wErrTerm = 0.0
                            var propagated = 0.0

                            // Track pairwise products for __SMLAD 16-bit lane safety
                            val termMinList = mutableListOf<Long>()
                            val termMaxList = mutableListOf<Long>()

                            for (kh in 0 until layer.kH) {
                                for (kw in 0 until layer.kW) {
                                    val ihPad = oh * layer.stride + kh
                                    val iwPad = ow * layer.stride + kw
                                    val ihRaw = ihPad - layer.pad
                                    val iwRaw = iwPad - layer.pad
                                    val isBorderPad = ihRaw < 0 || ihRaw >= layer.inH || iwRaw < 0 || iwRaw >= layer.inW

                                    for (ic in 0 until layer.inC) {
                                        val kFlat = (kh * layer.kW + kw) * layer.inC + ic
                                        val w = layer.weightsQ[oc][kFlat].toLong()

                                        val xLo = if (isBorderPad) curZp else curQMin[(ihRaw * layer.inW + iwRaw) * layer.inC + ic]
                                        val xHi = if (isBorderPad) curZp else curQMax[(ihRaw * layer.inW + iwRaw) * layer.inC + ic]
                                        val xErr = if (isBorderPad) 0.0 else curErr[(ihRaw * layer.inW + iwRaw) * layer.inC + ic]

                                        val p1 = w * xLo.toLong()
                                        val p2 = w * xHi.toLong()
                                        val tMin = min(p1, p2)
                                        val tMax = max(p1, p2)
                                        termMinList.add(tMin)
                                        termMaxList.add(tMax)

                                        rMin += tMin
                                        rMax += tMax
                                        layerMinPartial = min(layerMinPartial, rMin)
                                        layerMaxPartial = max(layerMaxPartial, rMax)

                                        val a1 = w * (xLo - curZp).toLong()
                                        val a2 = w * (xHi - curZp).toLong()
                                        accMin += min(a1, a2)
                                        accMax += max(a1, a2)

                                        val dw = abs(layer.weightsFp[oc][kFlat] - layer.wScale * w)
                                        val hAbsMax = curScale * max(abs(xLo - curZp), abs(xHi - curZp))
                                        wErrTerm += dw * hAbsMax
                                        propagated += abs(layer.weightsFp[oc][kFlat]) * xErr
                                    }
                                }
                            }

                            var pIdx = 0
                            while (pIdx + 1 < termMinList.size) {
                                minSimdPair = min(minSimdPair, termMinList[pIdx] + termMinList[pIdx + 1])
                                maxSimdPair = max(maxSimdPair, termMaxList[pIdx] + termMaxList[pIdx + 1])
                                pIdx += 2
                            }

                            val unclampedHi = if (accMax >= 0) {
                                ((abs(accMax) * m + rc) / denom).toInt() + layer.outZp
                            } else {
                                (-((abs(accMax) * m + rc) / denom)).toInt() + layer.outZp
                            }
                            val unclampedLo = if (accMin >= 0) {
                                ((abs(accMin) * m + rc) / denom).toInt() + layer.outZp
                            } else {
                                (-((abs(accMin) * m + rc) / denom)).toInt() + layer.outZp
                            }
                            worstUnclampedHi = max(worstUnclampedHi, unclampedHi)
                            worstUnclampedLo = min(worstUnclampedLo, unclampedLo)
                            if (unclampedHi > 127 || (!layer.relu && unclampedLo < -128)) {
                                satDetected = true
                            }

                            val qLo = requantizeSim(accMin, m, shift, layer.outZp, layer.relu)
                            val qHi = requantizeSim(accMax, m, shift, layer.outZp, layer.relu)
                            nextQMin[outFlat] = min(qLo, qHi)
                            nextQMax[outFlat] = max(qLo, qHi)

                            val accAbsMax = max(abs(accMin), abs(accMax)).toDouble()
                            val reqErr = effectiveOutScale * (0.5 + alphaErr * accAbsMax)

                            maxPropErr = max(maxPropErr, propagated)
                            maxWErrTerm = max(maxWErrTerm, wErrTerm)
                            maxReqErr = max(maxReqErr, reqErr)
                            nextErr[outFlat] = propagated + wErrTerm + bErr + reqErr
                        }
                    }
                }

                val wL1S = ceilScaled(maxWL1)
                val wErrS = ceilScaled(maxWErrTerm)
                val bErrS = ceilScaled(maxBErr)
                val reqErrS = ceilScaled(maxReqErr)
                val propS = (wL1S * prevErrMaxScaled + CertificateKernel.SCALE_FP - 1L) / CertificateKernel.SCALE_FP
                val composedS = propS + wErrS + bErrS + reqErrS

                val breakdown = LayerErrorBreakdown(
                    layerIndex = idx,
                    layerName = layer.name,
                    isConv2d = true,
                    wL1Max = maxWL1,
                    propagatedError = maxPropErr,
                    weightQuantError = maxWErrTerm,
                    biasQuantError = maxBErr,
                    requantError = maxReqErr,
                    totalErrorAfterLayer = nextErr.maxOrNull() ?: 0.0,
                    wL1Scaled = wL1S,
                    wErrScaled = wErrS,
                    bErrScaled = bErrS,
                    reqErrScaled = reqErrS,
                    composedErrScaled = composedS
                )

                compiledLayers.add(
                    CompiledLayerInfo(
                        index = idx,
                        name = layer.name,
                        isConv2d = true,
                        convSpec = layer,
                        spatialWitness = spatialWitness,
                        inDim = layer.inDim,
                        outDim = layer.outDim,
                        inOffset = inSlot.offset,
                        scratchOffset = padSlot?.offset,
                        outOffset = outSlot.offset,
                        weightsQ = layer.weightsQ,
                        foldedBiases = foldedBiases,
                        multiplierM = m,
                        shift = shift,
                        outScale = effectiveOutScale,
                        outZp = layer.outZp,
                        relu = layer.relu,
                        minPartialSum = layerMinPartial,
                        maxPartialSum = layerMaxPartial,
                        minSimdLanePair = minSimdPair,
                        maxSimdLanePair = maxSimdPair,
                        maxUnclampedQ = worstUnclampedHi,
                        minUnclampedQ = worstUnclampedLo,
                        saturationDetected = satDetected,
                        errorBreakdown = breakdown
                    )
                )
                prevErrMaxScaled = composedS
            } else {
                // Linear layer
                for (i in 0 until layer.outDim) {
                    val wSum = layer.weightsQ[i].sum()
                    val bQ = (layer.biasesFp[i] / accScale).roundToInt()
                    val bFolded = bQ - curZp * wSum
                    foldedBiases.add(bFolded)

                    var rMin = bFolded.toLong()
                    var rMax = bFolded.toLong()
                    layerMinPartial = min(layerMinPartial, rMin)
                    layerMaxPartial = max(layerMaxPartial, rMax)

                    var accMin = bQ.toLong()
                    var accMax = bQ.toLong()
                    var wL1 = 0.0
                    var wErrTerm = 0.0
                    val termMinList = mutableListOf<Long>()
                    val termMaxList = mutableListOf<Long>()

                    for (j in 0 until layer.inDim) {
                        val w = layer.weightsQ[i][j].toLong()
                        val p1 = w * curQMin[j].toLong()
                        val p2 = w * curQMax[j].toLong()
                        val tMin = min(p1, p2)
                        val tMax = max(p1, p2)
                        termMinList.add(tMin)
                        termMaxList.add(tMax)

                        rMin += tMin
                        rMax += tMax
                        layerMinPartial = min(layerMinPartial, rMin)
                        layerMaxPartial = max(layerMaxPartial, rMax)

                        val a1 = w * (curQMin[j] - curZp).toLong()
                        val a2 = w * (curQMax[j] - curZp).toLong()
                        accMin += min(a1, a2)
                        accMax += max(a1, a2)

                        wL1 += abs(layer.weightsFp[i][j])
                        val dw = abs(layer.weightsFp[i][j] - layer.wScale * w)
                        val hAbsMax = curScale * max(abs(curQMin[j] - curZp), abs(curQMax[j] - curZp))
                        wErrTerm += dw * hAbsMax
                    }

                    var pIdx = 0
                    while (pIdx + 1 < termMinList.size) {
                        minSimdPair = min(minSimdPair, termMinList[pIdx] + termMinList[pIdx + 1])
                        maxSimdPair = max(maxSimdPair, termMaxList[pIdx] + termMaxList[pIdx + 1])
                        pIdx += 2
                    }

                    val bErr = abs(layer.biasesFp[i] - accScale * bQ)

                    val unclampedHi = if (accMax >= 0) {
                        ((abs(accMax) * m + rc) / denom).toInt() + layer.outZp
                    } else {
                        (-((abs(accMax) * m + rc) / denom)).toInt() + layer.outZp
                    }
                    val unclampedLo = if (accMin >= 0) {
                        ((abs(accMin) * m + rc) / denom).toInt() + layer.outZp
                    } else {
                        (-((abs(accMin) * m + rc) / denom)).toInt() + layer.outZp
                    }
                    worstUnclampedHi = max(worstUnclampedHi, unclampedHi)
                    worstUnclampedLo = min(worstUnclampedLo, unclampedLo)

                    if (unclampedHi > 127 || (!layer.relu && unclampedLo < -128)) {
                        satDetected = true
                    }

                    val qLo = requantizeSim(accMin, m, shift, layer.outZp, layer.relu)
                    val qHi = requantizeSim(accMax, m, shift, layer.outZp, layer.relu)
                    nextQMin[i] = min(qLo, qHi)
                    nextQMax[i] = max(qLo, qHi)

                    val accAbsMax = max(abs(accMin), abs(accMax)).toDouble()
                    val reqErr = effectiveOutScale * (0.5 + alphaErr * accAbsMax)
                    val propagated = (0 until layer.inDim).sumOf { j ->
                        abs(layer.weightsFp[i][j]) * curErr[j]
                    }

                    maxWL1 = max(maxWL1, wL1)
                    maxPropErr = max(maxPropErr, propagated)
                    maxWErrTerm = max(maxWErrTerm, wErrTerm)
                    maxBErr = max(maxBErr, bErr)
                    maxReqErr = max(maxReqErr, reqErr)
                    nextErr[i] = propagated + wErrTerm + bErr + reqErr
                }

                val wL1S = ceilScaled(maxWL1)
                val wErrS = ceilScaled(maxWErrTerm)
                val bErrS = ceilScaled(maxBErr)
                val reqErrS = ceilScaled(maxReqErr)
                val propS = (wL1S * prevErrMaxScaled + CertificateKernel.SCALE_FP - 1L) / CertificateKernel.SCALE_FP
                val composedS = propS + wErrS + bErrS + reqErrS

                val breakdown = LayerErrorBreakdown(
                    layerIndex = idx,
                    layerName = layer.name,
                    isConv2d = false,
                    wL1Max = maxWL1,
                    propagatedError = maxPropErr,
                    weightQuantError = maxWErrTerm,
                    biasQuantError = maxBErr,
                    requantError = maxReqErr,
                    totalErrorAfterLayer = nextErr.maxOrNull() ?: 0.0,
                    wL1Scaled = wL1S,
                    wErrScaled = wErrS,
                    bErrScaled = bErrS,
                    reqErrScaled = reqErrS,
                    composedErrScaled = composedS
                )

                compiledLayers.add(
                    CompiledLayerInfo(
                        index = idx,
                        name = layer.name,
                        isConv2d = false,
                        convSpec = null,
                        spatialWitness = null,
                        inDim = layer.inDim,
                        outDim = layer.outDim,
                        inOffset = inSlot.offset,
                        scratchOffset = null,
                        outOffset = outSlot.offset,
                        weightsQ = layer.weightsQ,
                        foldedBiases = foldedBiases,
                        multiplierM = m,
                        shift = shift,
                        outScale = effectiveOutScale,
                        outZp = layer.outZp,
                        relu = layer.relu,
                        minPartialSum = layerMinPartial,
                        maxPartialSum = layerMaxPartial,
                        minSimdLanePair = minSimdPair,
                        maxSimdLanePair = maxSimdPair,
                        maxUnclampedQ = worstUnclampedHi,
                        minUnclampedQ = worstUnclampedLo,
                        saturationDetected = satDetected,
                        errorBreakdown = breakdown
                    )
                )
                prevErrMaxScaled = composedS
            }

            curQMin = nextQMin
            curQMax = nextQMax
            curScale = effectiveOutScale
            curZp = layer.outZp
            curErr = nextErr
        }

        val declaredEpsScaled = floor(config.declaredEps * CertificateKernel.SCALE_FP).toLong()
        val verificationReport = CertificateKernel.verify(
            slots = slots,
            arenaBytes = arenaBytes,
            alignmentBytes = effectiveAlign,
            compiledLayers = compiledLayers,
            initErrScaled = initErrScaled,
            declaredEpsScaled = declaredEpsScaled
        )

        val cCode = emitC99Code(config, preset, slots, arenaBytes, effectiveAlign, compiledLayers)
        val leanCert = emitLean4Certificate(
            preset,
            slots,
            arenaBytes,
            compiledLayers,
            initErrScaled,
            declaredEpsScaled
        )

        return CompilationResult(
            config = config,
            preset = preset,
            slots = slots,
            arenaBytes = arenaBytes,
            naiveBytes = naiveBytes,
            compiledLayers = compiledLayers,
            initErrScaled = initErrScaled,
            finalErrScaled = verificationReport.verifiedFinalErrScaled,
            declaredEpsScaled = declaredEpsScaled,
            certifiedErrorBound = verificationReport.verifiedFinalErrScaled.toDouble() / CertificateKernel.SCALE_FP,
            cCode = cCode,
            leanCertificate = leanCert,
            verificationReport = verificationReport
        )
    }

    /**
     * Executes both fp32 reference model and bit-exact compiled int8/int32/int64 edge semantics
     * (including Conv2D padded 2D staging buffers and strides).
     */
    fun runComparison(result: CompilationResult, inputsFp: List<Double>): InferenceComparison {
        val preset = result.preset
        val config = result.config

        // 1. Reference fp32 simulation
        var refAct = inputsFp.toList()
        for (layer in preset.layers) {
            if (layer is Conv2dLayerSpec) {
                val outBuf = MutableList(layer.outDim) { 0.0 }
                for (oh in 0 until layer.outH) {
                    for (ow in 0 until layer.outW) {
                        for (oc in 0 until layer.outC) {
                            var sum = layer.biasesFp[oc]
                            for (kh in 0 until layer.kH) {
                                for (kw in 0 until layer.kW) {
                                    val ihRaw = oh * layer.stride + kh - layer.pad
                                    val iwRaw = ow * layer.stride + kw - layer.pad
                                    if (ihRaw in 0 until layer.inH && iwRaw in 0 until layer.inW) {
                                        for (ic in 0 until layer.inC) {
                                            val kFlat = (kh * layer.kW + kw) * layer.inC + ic
                                            val inIdx = (ihRaw * layer.inW + iwRaw) * layer.inC + ic
                                            sum += layer.weightsFp[oc][kFlat] * refAct[inIdx]
                                        }
                                    }
                                }
                            }
                            val outFlat = (oh * layer.outW + ow) * layer.outC + oc
                            outBuf[outFlat] = if (layer.relu) max(0.0, sum) else sum
                        }
                    }
                }
                refAct = outBuf
            } else {
                val next = MutableList(layer.outDim) { 0.0 }
                for (i in 0 until layer.outDim) {
                    var sum = layer.biasesFp[i]
                    for (j in 0 until layer.inDim) {
                        sum += layer.weightsFp[i][j] * refAct[j]
                    }
                    next[i] = if (layer.relu) max(0.0, sum) else sum
                }
                refAct = next
            }
        }

        // 2. Bit-exact compiled edge simulation using static arena array
        val arena = IntArray(result.arenaBytes)
        val qInputs = inputsFp.map { x ->
            ((x / config.inScale).roundToInt() + preset.inZp).coerceIn(-128, 127)
        }
        val inOff = result.slots.first().offset
        for (j in qInputs.indices) {
            arena[inOff + j] = qInputs[j]
        }

        var prevZp = preset.inZp
        for (cl in result.compiledLayers) {
            val conv = cl.convSpec
            if (conv != null) {
                val readBase = if (cl.scratchOffset != null) {
                    // Zero-pad stage into P_l using prevZp
                    val padOff = cl.scratchOffset
                    val padTotal = conv.paddedH * conv.paddedW * conv.inC
                    for (p in 0 until padTotal) {
                        arena[padOff + p] = prevZp
                    }
                    for (ih in 0 until conv.inH) {
                        for (iw in 0 until conv.inW) {
                            for (ic in 0 until conv.inC) {
                                val src = (ih * conv.inW + iw) * conv.inC + ic
                                val dst = ((ih + conv.pad) * conv.paddedW + (iw + conv.pad)) * conv.inC + ic
                                arena[padOff + dst] = arena[cl.inOffset + src]
                            }
                        }
                    }
                    padOff
                } else {
                    cl.inOffset
                }

                for (oh in 0 until conv.outH) {
                    for (ow in 0 until conv.outW) {
                        for (oc in 0 until conv.outC) {
                            var acc = cl.foldedBiases[oc].toLong()
                            for (kh in 0 until conv.kH) {
                                for (kw in 0 until conv.kW) {
                                    val ih = oh * conv.stride + kh
                                    val iw = ow * conv.stride + kw
                                    for (ic in 0 until conv.inC) {
                                        val kFlat = (kh * conv.kW + kw) * conv.inC + ic
                                        val xIdx = (ih * conv.paddedW + iw) * conv.inC + ic
                                        acc += cl.weightsQ[oc][kFlat].toLong() * arena[readBase + xIdx].toLong()
                                    }
                                }
                            }
                            val outFlat = (oh * conv.outW + ow) * conv.outC + oc
                            arena[cl.outOffset + outFlat] = requantizeSim(
                                acc,
                                cl.multiplierM,
                                cl.shift,
                                cl.outZp,
                                cl.relu
                            )
                        }
                    }
                }
            } else {
                for (i in 0 until cl.outDim) {
                    var acc = cl.foldedBiases[i].toLong()
                    for (j in 0 until cl.inDim) {
                        acc += cl.weightsQ[i][j].toLong() * arena[cl.inOffset + j].toLong()
                    }
                    arena[cl.outOffset + i] = requantizeSim(
                        acc,
                        cl.multiplierM,
                        cl.shift,
                        cl.outZp,
                        cl.relu
                    )
                }
            }
            prevZp = cl.outZp
        }

        val lastLayer = result.compiledLayers.last()
        val outOff = lastLayer.outOffset
        val qOutputs = (0 until lastLayer.outDim).map { arena[outOff + it] }
        val dequantOutputs = qOutputs.map { q -> (q - lastLayer.outZp) * lastLayer.outScale }
        val absErrors = refAct.zip(dequantOutputs).map { (r, q) -> abs(r - q) }

        return InferenceComparison(
            inputsFp = inputsFp,
            quantizedInputs = qInputs,
            refOutputsFp = refAct,
            edgeOutputsQ = qOutputs,
            edgeOutputsDequant = dequantOutputs,
            perOutputAbsError = absErrors,
            observedMaxError = absErrors.maxOrNull() ?: 0.0
        )
    }

    private fun emitC99Code(
        config: CompilerConfig,
        preset: NetworkPreset,
        slots: List<BufferSlot>,
        arenaBytes: Int,
        align: Int,
        layers: List<CompiledLayerInfo>
    ): String {
        val sb = StringBuilder()
        val inDim0 = preset.layers.first().inDim
        val outDimLast = preset.layers.last().outDim
        val outOffLast = layers.last().outOffset
        val useSimd = config.targetProfile == TargetProfile.CORTEX_M_SIMD

        sb.appendLine("/* Auto-generated by CertiQNN (${config.targetProfile.label}) */")
        sb.appendLine("/* Model: ${preset.title} (${preset.architectureLabel}) | Zero Malloc | Zero UB */")
        sb.appendLine("#include <stdint.h>")
        if (useSimd) {
            sb.appendLine("#if defined(__ARM_FEATURE_SIMD32)")
            sb.appendLine("#include <arm_acle.h>")
            sb.appendLine("#endif")
        }
        sb.appendLine("")
        sb.appendLine("#define ARENA_BYTES $arenaBytes")
        sb.appendLine("#define ARENA_ALIGN $align")
        sb.appendLine("")
        if (useSimd) {
            sb.appendLine("/* Hardware Dual-16b Signed MAC (__SMLAD): proven lane-pair safe in [-32768, 32767] */")
            sb.appendLine("static inline int32_t simd_mac_pair(int8_t w0, int8_t w1, int8_t x0, int8_t x1, int32_t acc) {")
            sb.appendLine("#if defined(__ARM_FEATURE_SIMD32)")
            sb.appendLine("    uint32_t pw = ((uint32_t)(uint16_t)(int16_t)w0) | (((uint32_t)(uint16_t)(int16_t)w1) << 16);")
            sb.appendLine("    uint32_t px = ((uint32_t)(uint16_t)(int16_t)x0) | (((uint32_t)(uint16_t)(int16_t)x1) << 16);")
            sb.appendLine("    return __SMLAD(pw, px, acc);")
            sb.appendLine("#else")
            sb.appendLine("    return acc + ((int32_t)w0 * (int32_t)x0 + (int32_t)w1 * (int32_t)x1);")
            sb.appendLine("#endif")
            sb.appendLine("}")
            sb.appendLine("")
        }
        sb.appendLine("static inline int8_t requantize_act(int32_t acc, int32_t M, int shift, int8_t zp, int do_relu) {")
        sb.appendLine("    int64_t prod = (int64_t)acc * (int64_t)M;")
        sb.appendLine("    int64_t rc = (shift > 0) ? ((int64_t)1 << (shift - 1)) : 0;")
        sb.appendLine("    int64_t scaled = (prod >= 0)")
        sb.appendLine("        ? ((prod + rc) / ((int64_t)1 << shift))")
        sb.appendLine("        : (-((-prod + rc) / ((int64_t)1 << shift)));")
        sb.appendLine("    int64_t q = scaled + (int64_t)zp;")
        sb.appendLine("    int32_t lo = do_relu ? (int32_t)zp : -128;")
        sb.appendLine("    if (q < lo) q = lo;")
        sb.appendLine("    if (q > 127) q = 127;")
        sb.appendLine("    return (int8_t)q;")
        sb.appendLine("}")
        sb.appendLine("")

        for (cl in layers) {
            val flatW = cl.weightsQ.flatten().joinToString(", ")
            val flatB = cl.foldedBiases.joinToString(", ")
            val rows = cl.convSpec?.outC ?: cl.outDim
            val cols = cl.convSpec?.kernelFlatLen ?: cl.inDim
            sb.appendLine("static const int8_t W_${cl.index}[${rows * cols}] = { $flatW };")
            sb.appendLine("static const int32_t B_${cl.index}[$rows] = { $flatB };")
        }

        sb.appendLine("")
        sb.appendLine("/*@ requires \\valid_read(input + (0..${inDim0 - 1}));")
        sb.appendLine("    requires \\valid(output + (0..${outDimLast - 1}));")
        sb.appendLine("    requires \\separated(input + (0..${inDim0 - 1}), output + (0..${outDimLast - 1}));")
        sb.appendLine("    assigns output[0..${outDimLast - 1}];")
        sb.appendLine("*/")
        sb.appendLine("void infer_quantized(const int8_t * restrict input, int8_t * restrict output) {")
        sb.appendLine("    _Alignas($align) int8_t arena[ARENA_BYTES];")
        sb.appendLine("    for (int i = 0; i < $inDim0; ++i) {")
        sb.appendLine("        arena[${slots.first().offset} + i] = input[i];")
        sb.appendLine("    }")

        var prevZp = preset.inZp
        for (cl in layers) {
            val conv = cl.convSpec
            if (conv != null) {
                val readBase = cl.scratchOffset ?: cl.inOffset
                sb.appendLine("    /* Conv2D Layer ${cl.index} (${cl.name}): ${conv.inH}x${conv.inW}x${conv.inC} -> ${conv.outH}x${conv.outW}x${conv.outC}, pad=${conv.pad}, stride=${conv.stride} */")
                sb.appendLine("    /* Running partial sum in [${cl.minPartialSum}, ${cl.maxPartialSum}] | SIMD lane pair in [${cl.minSimdLanePair}, ${cl.maxSimdLanePair}] */")
                sb.appendLine("    {")
                if (cl.scratchOffset != null) {
                    val padTotal = conv.paddedH * conv.paddedW * conv.inC
                    sb.appendLine("        int8_t * restrict pad_buf = &arena[${cl.scratchOffset}];")
                    sb.appendLine("        const int8_t * restrict src = &arena[${cl.inOffset}];")
                    sb.appendLine("        for (int p = 0; p < $padTotal; ++p) { pad_buf[p] = (int8_t)($prevZp); }")
                    sb.appendLine("        for (int ih = 0; ih < ${conv.inH}; ++ih) {")
                    sb.appendLine("            for (int iw = 0; iw < ${conv.inW}; ++iw) {")
                    sb.appendLine("                for (int ic = 0; ic < ${conv.inC}; ++ic) {")
                    sb.appendLine("                    pad_buf[((ih + ${conv.pad}) * ${conv.paddedW} + (iw + ${conv.pad})) * ${conv.inC} + ic] =")
                    sb.appendLine("                        src[(ih * ${conv.inW} + iw) * ${conv.inC} + ic];")
                    sb.appendLine("                }")
                    sb.appendLine("            }")
                    sb.appendLine("        }")
                }
                sb.appendLine("        const int8_t * restrict x = &arena[$readBase];")
                sb.appendLine("        int8_t * restrict y = &arena[${cl.outOffset}];")
                sb.appendLine("        for (int oh = 0; oh < ${conv.outH}; ++oh) {")
                sb.appendLine("            for (int ow = 0; ow < ${conv.outW}; ++ow) {")
                sb.appendLine("                for (int oc = 0; oc < ${conv.outC}; ++oc) {")
                sb.appendLine("                    const int8_t * restrict w_k = &W_${cl.index}[oc * ${conv.kernelFlatLen}];")
                sb.appendLine("                    int32_t acc = B_${cl.index}[oc];")
                sb.appendLine("                    for (int kh = 0; kh < ${conv.kH}; ++kh) {")
                sb.appendLine("                        const int ih = oh * ${conv.stride} + kh;")
                val rowStride = conv.kW * conv.inC
                sb.appendLine("                        const int8_t * restrict x_row = &x[(ih * ${conv.paddedW} + ow * ${conv.stride}) * ${conv.inC}];")
                sb.appendLine("                        const int8_t * restrict w_row = &w_k[kh * $rowStride];")
                if (useSimd && rowStride >= 2) {
                    sb.appendLine("                        int kwc = 0;")
                    sb.appendLine("                        for (; kwc + 1 < $rowStride; kwc += 2) {")
                    sb.appendLine("                            acc = simd_mac_pair(w_row[kwc], w_row[kwc + 1], x_row[kwc], x_row[kwc + 1], acc);")
                    sb.appendLine("                        }")
                    sb.appendLine("                        for (; kwc < $rowStride; ++kwc) {")
                    sb.appendLine("                            acc += (int32_t)w_row[kwc] * (int32_t)x_row[kwc];")
                    sb.appendLine("                        }")
                } else {
                    sb.appendLine("                        for (int kwc = 0; kwc < $rowStride; ++kwc) {")
                    sb.appendLine("                            acc += (int32_t)w_row[kwc] * (int32_t)x_row[kwc];")
                    sb.appendLine("                        }")
                }
                sb.appendLine("                    }")
                sb.appendLine("                    y[(oh * ${conv.outW} + ow) * ${conv.outC} + oc] =")
                sb.appendLine("                        requantize_act(acc, ${cl.multiplierM}, ${cl.shift}, ${cl.outZp}, ${if (cl.relu) 1 else 0});")
                sb.appendLine("                }")
                sb.appendLine("            }")
                sb.appendLine("        }")
                sb.appendLine("    }")
            } else {
                sb.appendLine("    /* Linear Layer ${cl.index} (${cl.name}): partial sum in [${cl.minPartialSum}, ${cl.maxPartialSum}] */")
                sb.appendLine("    {")
                sb.appendLine("        const int8_t * restrict x = &arena[${cl.inOffset}];")
                sb.appendLine("        int8_t * restrict y = &arena[${cl.outOffset}];")
                sb.appendLine("        for (int i = 0; i < ${cl.outDim}; ++i) {")
                sb.appendLine("            const int8_t * restrict w_row = &W_${cl.index}[i * ${cl.inDim}];")
                sb.appendLine("            int32_t acc = B_${cl.index}[i];")
                if (useSimd && cl.inDim >= 2) {
                    sb.appendLine("            int j = 0;")
                    sb.appendLine("            for (; j + 1 < ${cl.inDim}; j += 2) {")
                    sb.appendLine("                acc = simd_mac_pair(w_row[j], w_row[j + 1], x[j], x[j + 1], acc);")
                    sb.appendLine("            }")
                    sb.appendLine("            for (; j < ${cl.inDim}; ++j) {")
                    sb.appendLine("                acc += (int32_t)w_row[j] * (int32_t)x[j];")
                    sb.appendLine("            }")
                } else if (config.unrollFactor >= 4 && cl.inDim >= 4) {
                    sb.appendLine("            int j = 0;")
                    sb.appendLine("            for (; j + 3 < ${cl.inDim}; j += 4) {")
                    sb.appendLine("                acc += (int32_t)w_row[j]     * (int32_t)x[j]")
                    sb.appendLine("                     + (int32_t)w_row[j + 1] * (int32_t)x[j + 1]")
                    sb.appendLine("                     + (int32_t)w_row[j + 2] * (int32_t)x[j + 2]")
                    sb.appendLine("                     + (int32_t)w_row[j + 3] * (int32_t)x[j + 3];")
                    sb.appendLine("            }")
                    sb.appendLine("            for (; j < ${cl.inDim}; ++j) {")
                    sb.appendLine("                acc += (int32_t)w_row[j] * (int32_t)x[j];")
                    sb.appendLine("            }")
                } else {
                    sb.appendLine("            for (int j = 0; j < ${cl.inDim}; ++j) {")
                    sb.appendLine("                acc += (int32_t)w_row[j] * (int32_t)x[j];")
                    sb.appendLine("            }")
                }
                sb.appendLine(
                    "            y[i] = requantize_act(acc, ${cl.multiplierM}, ${cl.shift}, ${cl.outZp}, ${if (cl.relu) 1 else 0});"
                )
                sb.appendLine("        }")
                sb.appendLine("    }")
            }
            prevZp = cl.outZp
        }

        sb.appendLine("    for (int i = 0; i < $outDimLast; ++i) {")
        sb.appendLine("        output[i] = arena[$outOffLast + i];")
        sb.appendLine("    }")
        sb.appendLine("}")
        return sb.toString()
    }

    private fun emitLean4Certificate(
        preset: NetworkPreset,
        slots: List<BufferSlot>,
        arenaBytes: Int,
        layers: List<CompiledLayerInfo>,
        initErrScaled: Long,
        declaredEpsScaled: Long
    ): String {
        val sb = StringBuilder()
        sb.appendLine("-- Auto-generated Machine-Checkable Certificate (Lean 4)")
        sb.appendLine("-- Model: ${preset.title} (${preset.architectureLabel})")
        sb.appendLine("")
        sb.appendLine("structure Slot where")
        sb.appendLine("  tid : Nat")
        sb.appendLine("  birth : Nat")
        sb.appendLine("  death : Nat")
        sb.appendLine("  offset : Nat")
        sb.appendLine("  size : Nat")
        sb.appendLine("  deriving Repr, DecidableEq")
        sb.appendLine("")
        sb.appendLine("def arenaBytes : Nat := $arenaBytes")
        sb.appendLine("")
        sb.appendLine("def inBounds (s : Slot) : Bool :=")
        sb.appendLine("  s.offset + s.size <= arenaBytes")
        sb.appendLine("")
        sb.appendLine("def liveOverlap (a b : Slot) : Bool :=")
        sb.appendLine("  !(a.death < b.birth || b.death < a.birth)")
        sb.appendLine("")
        sb.appendLine("def memDisjoint (a b : Slot) : Bool :=")
        sb.appendLine("  a.offset + a.size <= b.offset || b.offset + b.size <= a.offset")
        sb.appendLine("")
        sb.appendLine("def slots : List Slot := [")
        slots.forEachIndexed { idx, s ->
            val comma = if (idx < slots.lastIndex) "," else ""
            sb.appendLine("  { tid := ${s.tensorId}, birth := ${s.birth}, death := ${s.death}, offset := ${s.offset}, size := ${s.size} }$comma")
        }
        sb.appendLine("]")
        sb.appendLine("")
        sb.appendLine("def allSlotsSafe (xs : List Slot) : Bool :=")
        sb.appendLine("  xs.all (fun a => inBounds a && xs.all (fun b =>")
        sb.appendLine("    if a.tid != b.tid && liveOverlap a b then memDisjoint a b else true))")
        sb.appendLine("")
        sb.appendLine("theorem memory_safety_certified : allSlotsSafe slots = true := by")
        sb.appendLine("  decide")
        sb.appendLine("")

        val convWitnesses = layers.mapNotNull { it.spatialWitness }
        if (convWitnesses.isNotEmpty()) {
            sb.appendLine("structure ConvSpatialSpec where")
            sb.appendLine("  outH : Nat")
            sb.appendLine("  outW : Nat")
            sb.appendLine("  stride : Nat")
            sb.appendLine("  kH : Nat")
            sb.appendLine("  kW : Nat")
            sb.appendLine("  paddedH : Nat")
            sb.appendLine("  paddedW : Nat")
            sb.appendLine("  maxReadIdx : Nat")
            sb.appendLine("  readSlotBytes : Nat")
            sb.appendLine("  maxWriteIdx : Nat")
            sb.appendLine("  writeSlotBytes : Nat")
            sb.appendLine("  deriving Repr, DecidableEq")
            sb.appendLine("")
            sb.appendLine("def convSpecs : List ConvSpatialSpec := [")
            convWitnesses.forEachIndexed { idx, w ->
                val comma = if (idx < convWitnesses.lastIndex) "," else ""
                sb.appendLine(
                    "  { outH := ${w.outH}, outW := ${w.outW}, stride := ${w.stride}, kH := ${w.kH}, kW := ${w.kW}, " +
                        "paddedH := ${w.paddedH}, paddedW := ${w.paddedW}, maxReadIdx := ${w.maxInputIndexRead}, " +
                        "readSlotBytes := ${w.allocatedReadSlotSize}, maxWriteIdx := ${w.maxOutputIndexWritten}, " +
                        "writeSlotBytes := ${w.allocatedOutputSlotSize} }$comma"
                )
            }
            sb.appendLine("]")
            sb.appendLine("")
            sb.appendLine("def convSpatialSafe (c : ConvSpatialSpec) : Bool :=")
            sb.appendLine("  c.outH > 0 && c.outW > 0 &&")
            sb.appendLine("  ((c.outH - 1) * c.stride + (c.kH - 1) < c.paddedH) &&")
            sb.appendLine("  ((c.outW - 1) * c.stride + (c.kW - 1) < c.paddedW) &&")
            sb.appendLine("  (c.maxReadIdx < c.readSlotBytes) && (c.maxWriteIdx < c.writeSlotBytes)")
            sb.appendLine("")
            sb.appendLine("theorem conv2d_spatial_bounds_certified : convSpecs.all convSpatialSafe = true := by")
            sb.appendLine("  decide")
            sb.appendLine("")
        }

        sb.appendLine("def i32Min : Int := ${CertificateKernel.I32_MIN}")
        sb.appendLine("def i32Max : Int := ${CertificateKernel.I32_MAX}")
        sb.appendLine("def i16Min : Int := ${CertificateKernel.I16_MIN}")
        sb.appendLine("def i16Max : Int := ${CertificateKernel.I16_MAX}")
        sb.appendLine("")
        sb.appendLine("def partialBounds : List (Int × Int) := [")
        layers.forEachIndexed { idx, cl ->
            val comma = if (idx < layers.lastIndex) "," else ""
            sb.appendLine("  (${cl.minPartialSum}, ${cl.maxPartialSum})$comma")
        }
        sb.appendLine("]")
        sb.appendLine("")
        sb.appendLine("theorem no_int32_overflow : partialBounds.all (fun (lo, hi) => lo >= i32Min && hi <= i32Max) = true := by")
        sb.appendLine("  decide")
        sb.appendLine("")
        sb.appendLine("def simdLaneBounds : List (Int × Int) := [")
        layers.forEachIndexed { idx, cl ->
            val comma = if (idx < layers.lastIndex) "," else ""
            sb.appendLine("  (${cl.minSimdLanePair}, ${cl.maxSimdLanePair})$comma")
        }
        sb.appendLine("]")
        sb.appendLine("")
        sb.appendLine("theorem simd_smlad_lane_safe : simdLaneBounds.all (fun (lo, hi) => lo >= i16Min && hi <= i16Max) = true := by")
        sb.appendLine("  decide")
        sb.appendLine("")
        sb.appendLine("def scaleFP : Nat := ${CertificateKernel.SCALE_FP}")
        sb.appendLine("def initErrScaled : Nat := $initErrScaled")
        sb.appendLine("def declaredEpsScaled : Nat := $declaredEpsScaled")
        sb.appendLine("")
        sb.appendLine("def stepErr (prevErr wL1 wErr bErr reqErr : Nat) : Nat :=")
        sb.appendLine("  ((wL1 * prevErr + scaleFP - 1) / scaleFP) + wErr + bErr + reqErr")
        sb.appendLine("")

        var prevVar = "initErrScaled"
        for (cl in layers) {
            val eb = cl.errorBreakdown
            val varName = "errAfterLayer${cl.index}"
            sb.appendLine("def $varName : Nat := stepErr $prevVar ${eb.wL1Scaled} ${eb.wErrScaled} ${eb.bErrScaled} ${eb.reqErrScaled}")
            prevVar = varName
        }

        sb.appendLine("")
        sb.appendLine("theorem numerical_error_within_budget : $prevVar <= declaredEpsScaled := by")
        sb.appendLine("  decide")

        return sb.toString()
    }
}
