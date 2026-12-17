package com.example.compiler

data class GapItem(
    val number: Int,
    val title: String,
    val whatExists: String,
    val whyItBreaks: String,
    val howCertiQnnClosesIt: String
)

object GapKnowledge {
    val items = listOf(
        GapItem(
            number = 1,
            title = "The Semantics Gap",
            whatExists = "Reference models live in fp32 or ideal real math, while edge code runs asymmetric int8/int32 MACs, pre-folded zero-point biases, and dyadic requantization.",
            whyItBreaks = "Standard edge compilers treat quantization lowering as unverified heuristics, while numerical analyzers target scalar expressions rather than tiled tensor loops.",
            howCertiQnnClosesIt = "Lowers into UB-free C99 with explicit int64 dyadic rounding and emits an exact integer rational model checked independently in Lean 4."
        ),
        GapItem(
            number = 2,
            title = "Optimization vs. Memory Aliasing",
            whatExists = "MCU targets (64–256 KB SRAM) require aggressive static arena slot reuse across non-overlapping tensor lifetimes.",
            whyItBreaks = "Automated C verifiers struggle with non-linear index aliasing inside a single uint8/int8 arena[] unless separation witnesses are synthesized.",
            howCertiQnnClosesIt = "Emits explicit [birth, death] liveness intervals and proves pairwise byte-disjointness for every co-live tensor pair via decidable Lean 4 checks."
        ),
        GapItem(
            number = 3,
            title = "Error Composition & Explosion",
            whatExists = "End-to-end equivalence requires tracking input, weight, bias, dyadic approximation, and rounding errors across all layers.",
            whyItBreaks = "Naive interval arithmetic blows up exponentially with depth, while symbolic NN verifiers rarely compose with bit-exact int32 overflow bounds.",
            howCertiQnnClosesIt = "Tracks per-MAC running partial sums for int32 safety and composes L1-amplified layer residuals using conservative fixed-point integer math."
        ),
        GapItem(
            number = 4,
            title = "Certificate & Trusted Base (TCB)",
            whatExists = "Production ML compilers + autotuners + SMT solvers span tens of thousands of complex lines.",
            whyItBreaks = "Calling an untrusted optimizer or heavyweight SMT solver leaves bugs inside the TCB unless a compact proof object is emitted.",
            howCertiQnnClosesIt = "Uses a Proof-Carrying Code architecture: heuristics remain untrusted while a tiny verifier kernel (and Lean 4) checks every theorem."
        ),
        GapItem(
            number = 5,
            title = "Target Lowering & Undefined Behavior",
            whatExists = "Aggressive C compilers (gcc -O3 / clang -O3) exploit signed integer overflow or implementation-defined right-shifts.",
            whyItBreaks = "Even if final accumulator sums fit int32, intermediate unrolled partial sums can overflow, causing silent miscompilation.",
            howCertiQnnClosesIt = "Bounds every intermediate running partial sum inside [-2³¹, 2³¹-1], avoids signed right-shifts, and emits Frama-C ACSL contracts."
        )
    )
}
