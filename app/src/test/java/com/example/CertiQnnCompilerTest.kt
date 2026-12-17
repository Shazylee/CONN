package com.example

import com.example.compiler.CertiQnnCompiler
import com.example.compiler.CompilerConfig
import com.example.compiler.ModelPresets
import com.example.compiler.TargetProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CertiQnnCompilerTest {

    @Test
    fun visionCnn_conv2dWithPaddingStrideAndSimd_certifiesAllTheorems() {
        val config = CompilerConfig(
            presetId = "vision_cnn",
            declaredEps = 0.25,
            inScale = 0.01,
            outScaleFactor = 1.0,
            alignmentBytes = 16,
            targetProfile = TargetProfile.CORTEX_M_SIMD
        )
        val result = CertiQnnCompiler.compile(config)

        assertTrue("Expected all verification theorems to pass", result.verificationReport.allPassed)
        assertTrue("Expected arena reuse savings", result.arenaBytes < result.naiveBytes)
        assertTrue("Expected 2D padded scratch slot", result.slots.any { it.isScratchPad })
        assertTrue("Expected SIMD C helper in code", result.cCode.contains("simd_mac_pair"))
        assertTrue("Expected __SMLAD intrinsic guard", result.cCode.contains("__SMLAD"))
        assertTrue(
            "Expected Conv2D spatial theorem in Lean 4 cert",
            result.leanCertificate.contains("theorem conv2d_spatial_bounds_certified")
        )
        assertTrue(
            "Expected SIMD lane safety theorem in Lean 4 cert",
            result.leanCertificate.contains("theorem simd_smlad_lane_safe")
        )
    }

    @Test
    fun allPresets_observedInferenceErrorNeverExceedsCertifiedBound() {
        val rng = Random(42)
        for (preset in ModelPresets.all) {
            val config = CompilerConfig(
                presetId = preset.id,
                declaredEps = preset.defaultDeclaredEps,
                inScale = preset.defaultInScale,
                targetProfile = TargetProfile.CORTEX_M_SIMD
            )
            val result = CertiQnnCompiler.compile(config)
            assertTrue("Preset ${preset.id} should certify", result.verificationReport.allPassed)

            val dim = preset.layers.first().inDim
            repeat(25) {
                val input = List(dim) { rng.nextDouble(-0.98, 0.98) }
                val comp = CertiQnnCompiler.runComparison(result, input)
                assertTrue(
                    "Observed ${comp.observedMaxError} exceeded certified ${result.certifiedErrorBound} for ${preset.id}",
                    comp.observedMaxError <= result.certifiedErrorBound + 1e-9
                )
            }
        }
    }

    @Test
    fun tightDeclaredBudget_rejectsCertificateAndReportsFailure() {
        val config = CompilerConfig(
            presetId = "tiny_mlp",
            declaredEps = 0.005,
            inScale = 0.01,
            targetProfile = TargetProfile.C99_ACSL
        )
        val result = CertiQnnCompiler.compile(config)
        assertFalse("Budget of 0.005 should be rejected", result.verificationReport.allPassed)
        val budgetCheck = result.verificationReport.checks.first {
            it.theoremName == "numerical_error_within_budget"
        }
        assertFalse("Budget theorem should fail", budgetCheck.passed)
    }
}
