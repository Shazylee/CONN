package com.example.ui

import androidx.lifecycle.ViewModel
import com.example.compiler.CertiQnnCompiler
import com.example.compiler.CompilationResult
import com.example.compiler.CompilerConfig
import com.example.compiler.InferenceComparison
import com.example.compiler.ModelPresets
import com.example.compiler.NetworkPreset
import com.example.compiler.TargetProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt
import kotlin.random.Random

enum class AppTab {
    COMPILE,
    MEMORY,
    ERROR,
    ARTIFACTS
}

enum class ArtifactViewMode(val label: String) {
    C99_CODE("model_edge.c"),
    LEAN4_CERT("certificate.lean"),
    THE_GAP("The 5 Gaps")
}

data class CompilerUiState(
    val activeTab: AppTab = AppTab.COMPILE,
    val darkTheme: Boolean = true,
    val config: CompilerConfig,
    val compilation: CompilationResult,
    val testInputs: List<Double>,
    val comparison: InferenceComparison,
    val selectedSlotId: Int? = null,
    val artifactMode: ArtifactViewMode = ArtifactViewMode.C99_CODE
)

class CompilerViewModel : ViewModel() {

    private val initialConfig = CompilerConfig()
    private val initialPreset = ModelPresets.byId(initialConfig.presetId)
    private val initialInputs = defaultInputsForPreset(initialPreset)
    private val initialCompilation = CertiQnnCompiler.compile(initialConfig)
    private val initialComparison = CertiQnnCompiler.runComparison(initialCompilation, initialInputs)

    private val _uiState = MutableStateFlow(
        CompilerUiState(
            config = initialConfig,
            compilation = initialCompilation,
            testInputs = initialInputs,
            comparison = initialComparison
        )
    )
    val uiState: StateFlow<CompilerUiState> = _uiState.asStateFlow()

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(darkTheme = !it.darkTheme) }
    }

    fun selectPreset(presetId: String) {
        val preset = ModelPresets.byId(presetId)
        val newConfig = _uiState.value.config.copy(
            presetId = preset.id,
            declaredEps = preset.defaultDeclaredEps,
            inScale = preset.defaultInScale,
            outScaleFactor = 1.0
        )
        val defaultInputs = defaultInputsForPreset(preset)
        recompile(newConfig, defaultInputs, resetSlot = true)
    }

    fun updateDeclaredEps(eps: Double) {
        val rounded = (eps * 1000.0).roundToInt() / 1000.0
        recompile(_uiState.value.config.copy(declaredEps = rounded.coerceIn(0.01, 1.0)))
    }

    fun updateInScale(scale: Double) {
        recompile(_uiState.value.config.copy(inScale = scale))
    }

    fun updateOutScaleFactor(factor: Double) {
        recompile(_uiState.value.config.copy(outScaleFactor = factor))
    }

    fun updateAlignment(bytes: Int) {
        recompile(_uiState.value.config.copy(alignmentBytes = bytes))
    }

    fun updateUnrollFactor(factor: Int) {
        recompile(_uiState.value.config.copy(unrollFactor = factor))
    }

    fun updateTargetProfile(profile: TargetProfile) {
        val newAlign = if (profile == TargetProfile.CORTEX_M_SIMD) 16 else 4
        recompile(
            _uiState.value.config.copy(
                targetProfile = profile,
                alignmentBytes = newAlign
            )
        )
    }

    fun updateTestInput(index: Int, value: Double) {
        val current = _uiState.value.testInputs.toMutableList()
        if (index in current.indices) {
            val clamped = ((value * 100.0).roundToInt() / 100.0).coerceIn(-1.0, 1.0)
            current[index] = clamped
            val comp = CertiQnnCompiler.runComparison(_uiState.value.compilation, current)
            _uiState.update { it.copy(testInputs = current, comparison = comp) }
        }
    }

    fun togglePatchPixel(index: Int) {
        val current = _uiState.value.testInputs.toMutableList()
        if (index in current.indices) {
            val nextVal = when {
                current[index] > 0.4 -> -0.85
                current[index] < -0.4 -> 0.0
                else -> 0.85
            }
            current[index] = nextVal
            val comp = CertiQnnCompiler.runComparison(_uiState.value.compilation, current)
            _uiState.update { it.copy(testInputs = current, comparison = comp) }
        }
    }

    fun applyEdgePattern() {
        val preset = _uiState.value.compilation.preset
        val next = if (preset.isConvNet) {
            List(preset.inputH * preset.inputW * preset.inputC) { idx ->
                val r = idx / preset.inputW
                if (r < preset.inputH / 2) 0.85 else -0.85
            }
        } else {
            List(preset.layers.first().inDim) { idx -> if (idx % 2 == 0) 0.75 else -0.75 }
        }
        val comp = CertiQnnCompiler.runComparison(_uiState.value.compilation, next)
        _uiState.update { it.copy(testInputs = next, comparison = comp) }
    }

    fun randomizeInputs() {
        val dim = _uiState.value.compilation.preset.layers.first().inDim
        val next = List(dim) {
            val raw = Random.nextDouble(-0.98, 0.98)
            (raw * 100.0).roundToInt() / 100.0
        }
        val comp = CertiQnnCompiler.runComparison(_uiState.value.compilation, next)
        _uiState.update { it.copy(testInputs = next, comparison = comp) }
    }

    fun setWorstCaseCornerInputs() {
        val dim = _uiState.value.compilation.preset.layers.first().inDim
        val next = List(dim) { idx -> if (idx % 2 == 0) 0.99 else -0.99 }
        val comp = CertiQnnCompiler.runComparison(_uiState.value.compilation, next)
        _uiState.update { it.copy(testInputs = next, comparison = comp) }
    }

    fun selectSlot(tensorId: Int?) {
        _uiState.update {
            val next = if (it.selectedSlotId == tensorId) null else tensorId
            it.copy(selectedSlotId = next)
        }
    }

    fun selectArtifactMode(mode: ArtifactViewMode) {
        _uiState.update { it.copy(artifactMode = mode) }
    }

    private fun recompile(
        newConfig: CompilerConfig,
        newInputs: List<Double>? = null,
        resetSlot: Boolean = false
    ) {
        val compilation = CertiQnnCompiler.compile(newConfig)
        val inputs = newInputs ?: _uiState.value.testInputs
        val comparison = CertiQnnCompiler.runComparison(compilation, inputs)
        _uiState.update {
            it.copy(
                config = newConfig,
                compilation = compilation,
                testInputs = inputs,
                comparison = comparison,
                selectedSlotId = if (resetSlot) null else it.selectedSlotId
            )
        }
    }

    companion object {
        private fun defaultInputsForPreset(preset: NetworkPreset): List<Double> {
            return if (preset.isConvNet) {
                // Crisp horizontal gradient + center feature on 6x6 patch
                List(preset.inputH * preset.inputW * preset.inputC) { idx ->
                    val r = idx / preset.inputW
                    val c = idx % preset.inputW
                    when {
                        r in 2..3 && c in 2..3 -> 0.90
                        r < 2 -> 0.45
                        else -> -0.60
                    }
                }
            } else {
                List(preset.layers.first().inDim) { idx ->
                    val v = ((idx * 37 % 100) / 100.0) * 1.4 - 0.7
                    (v * 100.0).roundToInt() / 100.0
                }
            }
        }
    }
}
