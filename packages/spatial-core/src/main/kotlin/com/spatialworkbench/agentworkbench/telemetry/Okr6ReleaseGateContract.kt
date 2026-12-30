package com.spatialworkbench.agentworkbench.telemetry

import java.math.BigDecimal
import java.text.Normalizer
import java.util.ArrayList
import java.util.Collections
import java.util.function.Predicate

/**
 * Immutable list snapshot; mutating the caller's original list afterwards cannot reach it.
 * Every read delegates to a fresh [ArrayList] behind [Collections.unmodifiableList], so
 * `set`, `add`, `remove`, `clear`, `sort`, `replaceAll` and iterator mutation throw
 * [UnsupportedOperationException] at every size, including empty lists. Kotlin's interface
 * delegation does not forward the Java 8 default `removeIf`, so it is overridden explicitly:
 * the inherited default would silently return `false` on an empty list or a non-matching
 * predicate. Equality is list-content equality, so value containers such as
 * [Okr6ReleaseGateContract.KrVerdict] stay comparable.
 */
class FrozenList<out T> private constructor(
    private val delegate: List<T>,
    snapshot: Boolean,
) : List<T> by delegate {
    constructor(items: List<T>) : this(Collections.unmodifiableList(ArrayList(items)), true)

    init {
        require(snapshot) { "FrozenList must be built from the validated snapshot" }
    }

    /**
     * Unconditional [UnsupportedOperationException] at every size and for every predicate.
     * Declared without `override` because Kotlin's mapped `List` hides Java 8 collection defaults;
     * on the JVM this public method still takes precedence over `Iterable.removeIf`.
     */
    fun removeIf(filter: Predicate<in T>): Boolean =
        throw UnsupportedOperationException("FrozenList is read-only")

    override fun equals(other: Any?): Boolean = delegate == other

    override fun hashCode(): Int = delegate.hashCode()

    override fun toString(): String = delegate.toString()
}

/**
 * Immutable map snapshot; mutating the caller's original map afterwards cannot reach it.
 * Every operation delegates to a fresh [LinkedHashMap] behind [Collections.unmodifiableMap], so
 * `put`, `remove`, `clear`, `putAll`, `replaceAll`, `removeIf`, `compute*`, `merge` and
 * entry/iterator mutation throw [UnsupportedOperationException] at every size. Equality is
 * map-content equality, so value containers such as [Okr6ReleaseGateContract.SafetyReport] stay
 * comparable.
 */
class FrozenMap<K, out V> private constructor(
    private val delegate: Map<K, V>,
    snapshot: Boolean,
) : Map<K, V> by delegate {
    constructor(items: Map<K, V>) : this(Collections.unmodifiableMap(LinkedHashMap(items)), true)

    init {
        require(snapshot) { "FrozenMap must be built from the validated snapshot" }
    }

    override fun equals(other: Any?): Boolean = delegate == other

    override fun hashCode(): Int = delegate.hashCode()

    override fun toString(): String = delegate.toString()
}

/**
 * OKR6 release gate (SW-2027-OKR6): deterministic, offline, fail-closed evaluation of a release
 * candidate against KR9-KR16 and the four-week dogfooding / independent-veto gate.
 *
 * Every evaluator returns a [KrVerdict]; nothing throws on evidence that is merely insufficient
 * or failing. Constructors reject structurally invalid evidence (NaN, infinity, negative values,
 * blank or placeholder identities, out-of-domain rates) so a `.copy(...)` cannot smuggle them
 * past the gate. Collection fields store an immutable snapshot, so mutating the caller's original
 * list or map afterwards cannot change what was validated. All threshold comparisons
 * cross-multiply [BigDecimal] values, so a value exactly on the boundary passes or fails exactly
 * as the written threshold says, with no Float rounding.
 */
object Okr6ReleaseGateContract {
    /** Minimum samples per streaming scenario (3 rounds x 60 s). */
    const val KR9_MIN_SAMPLES_PER_SCENARIO: Int = 3
    /** Required duration of one streaming sample in seconds. */
    const val KR9_SAMPLE_DURATION_SECONDS: Int = 60
    /** Minimum fault-injection rounds for the reconnect report. */
    const val KR12_MIN_FAULT_ROUNDS: Int = 100
    /** Minimum runs per long-run scenario (30 min x 3). */
    const val KR12_MIN_LONG_RUNS: Int = 3
    /** Required duration of one long-run sample in minutes. */
    const val KR12_LONG_RUN_MINUTES: Int = 30
    /** Minimum fault-injection rounds for the clipboard / key-release report. */
    const val KR11_MIN_FAULT_ROUNDS: Int = 100
    /** Clipboard directions (desktop -> headset, headset -> desktop) that must both be measured. */
    const val KR11_REQUIRED_CLIPBOARD_DIRECTIONS: Int = 2
    /** Frozen pre-registered dispatch-to-independent-acceptance cycle baseline in minutes (P50, n=35). */
    const val KR13_DISPATCH_CYCLE_BASELINE_MINUTES: Double = 106.85
    /** Minimum pre-registered dispatch cycle samples for a median. */
    const val KR13_MIN_DISPATCH_SAMPLES: Int = 5
    /** Minimum capability count the SDK / FFI / control protocol contract must cover. */
    const val KR14_MIN_REQUIRED_CAPABILITIES: Int = 31
    /** Minimum samples for a warm-build or cold-CI median. */
    const val KR16_MIN_BUILD_SAMPLES: Int = 5
    /** Minimum pipeline runs before an instability rate below 2 % can be claimed. */
    const val KR16_MIN_INSTABILITY_RUNS: Int = 100
    /** Frozen cold-CI baseline in minutes (P50, n=25). */
    const val KR16_COLD_CI_BASELINE_MINUTES: Double = 4.12
    /** Approved debug APK budget in bytes unless a larger budget is explicitly granted. */
    const val DEBUG_APK_MAX_BYTES: Long = 61_645_137L
    /** Consecutive dogfooding weeks required. */
    const val WEEKLY_REQUIRED_WEEKS: Int = 4
    /** Minimum sessions per dogfooding week. */
    const val WEEKLY_MIN_SESSIONS_PER_WEEK: Int = 3
    /** Minimum minutes per dogfooding session. */
    const val WEEKLY_MIN_SESSION_MINUTES: Int = 30
    /** Minimum same-person cross-machine handover / review pairs. */
    const val WEEKLY_MIN_HANDOVER_PAIRS: Int = 10
    /** Distinct real consumers required before a library-sampling evaluation may run. */
    const val MIN_REAL_CONSUMERS: Int = 2

    /** Private unmodifiable backing set; no external writable alias exists. */
    private val REQUIRED_KR_IDS_INTERNAL: Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(listOf("KR9", "KR10", "KR11", "KR12", "KR13", "KR14", "KR15", "KR16")))

    /** The eight engineering / performance KRs a candidate verdict set must cover exactly. */
    val REQUIRED_KR_IDS: Set<String> get() = REQUIRED_KR_IDS_INTERNAL

    private val HUNDRED = BigDecimal(100)
    private val COLD_CI_BASELINE_SECONDS = BigDecimal.valueOf(KR16_COLD_CI_BASELINE_MINUTES).multiply(BigDecimal(60))
    private val DISPATCH_CYCLE_BASELINE_MINUTES = BigDecimal.valueOf(KR13_DISPATCH_CYCLE_BASELINE_MINUTES)

    // ---------------------------------------------------------------- verdicts

    /** Terminal status of one KR evaluation. */
    enum class KrStatus { PASSED, FAILED, INSUFFICIENT_SAMPLES }

    /**
     * Outcome of one KR. [kr] is the normalised KR id (trimmed, upper-case). [reasons] is empty
     * when [status] is PASSED and lists every failed rule otherwise.
     */
    data class KrVerdict(private val rawKr: String, val status: KrStatus, val reasons: FrozenList<String>) {
        constructor(rawKr: String, status: KrStatus, reasons: List<String>) : this(rawKr, status, FrozenList(reasons))

        /** Normalised KR id: only outer plain ASCII spaces are trimmed, then upper-cased. */
        val kr: String = normalizeKrId(rawKr)

        init {
            require(rawKr.isNotBlank()) { "kr must not be blank" }
            requireNoForbiddenIdentityChars("kr", rawKr)
            if (status == KrStatus.PASSED) {
                require(reasons.isEmpty()) { "a PASSED verdict carries no reasons" }
            } else {
                require(reasons.isNotEmpty()) { "a non-PASSED verdict must explain why" }
                require(reasons.all { it.isNotBlank() }) { "reasons must not be blank" }
            }
        }

        val isPass: Boolean get() = status == KrStatus.PASSED
    }

    /** Terminal status of the whole candidate. */
    enum class ReleaseStatus {
        PASSED,
        PERSONAL_CANDIDATE_ONLY,
        INSUFFICIENT_SAMPLES,
        FAILED,
        VETOED,
        BLOCKED,
    }

    /** Overall decision; [reasons] is empty only for PASSED. */
    data class ReleaseDecision(val status: ReleaseStatus, val reasons: FrozenList<String>) {
        constructor(status: ReleaseStatus, reasons: List<String>) : this(status, FrozenList(reasons))

        init {
            if (status == ReleaseStatus.PASSED) {
                require(reasons.isEmpty()) { "a PASSED decision carries no reasons" }
            } else {
                require(reasons.isNotEmpty()) { "a non-PASSED decision must explain why" }
                require(reasons.all { it.isNotBlank() }) { "reasons must not be blank" }
            }
        }
    }

    // ---------------------------------------------------------------- numeric and identity defence

    /** Finite, non-negative measurement. NaN, infinities and negatives are rejected. */
    private fun measure(name: String, value: Double): Double {
        require(value.isFinite()) { "$name must be finite, was $value" }
        require(value >= 0.0) { "$name must be non-negative, was $value" }
        return if (value == 0.0) 0.0 else value
    }

    /** Finite measurement strictly above zero, required wherever a reduction must be proven. */
    private fun positive(name: String, value: Double): Double {
        measure(name, value)
        require(value > 0.0) { "$name must be positive, was $value" }
        return value
    }

    /** Measurement constrained to `0.0..1.0`. */
    private fun fraction(name: String, value: Double): Double {
        measure(name, value)
        require(value <= 1.0) { "$name must be at most 1.0, was $value" }
        return value
    }

    /** Raw percentage `0.0..100.0` validated before any division so `-Double.MIN_VALUE` cannot underflow to `-0.0`. */
    private fun percent(name: String, raw: Double): Double {
        require(raw.isFinite()) { "$name must be finite, was $raw" }
        require(raw >= 0.0 && raw <= 100.0) { "$name must be within 0..100, was $raw" }
        return normalizeZero(raw)
    }

    /** Collapses IEEE-754 negative zero to positive zero after range validation. */
    private fun normalizeZero(value: Double): Double = if (value == 0.0) 0.0 else value

    /**
     * KR id normalisation: only outer plain ASCII spaces are trimmed, then upper-cased. A raw id
     * carrying a forbidden control, format, combining or invisible character is left non-matching
     * (and [KrVerdict.init] rejects it outright), so it can never alias a required KR.
     */
    private fun normalizeKrId(raw: String): String =
        if (containsForbiddenIdentityChars(raw)) raw.uppercase() else raw.trim { it == ' ' }.uppercase()

    private fun count(name: String, value: Int): Int {
        require(value >= 0) { "$name must be non-negative, was $value" }
        return value
    }

    private fun positiveCount(name: String, value: Int): Int {
        require(value > 0) { "$name must be positive, was $value" }
        return value
    }

    private fun positiveBytes(name: String, value: Long): Long {
        require(value > 0L) { "$name must be positive, was $value" }
        return value
    }

    private fun dec(value: Double): BigDecimal = BigDecimal.valueOf(measure("value", value))

    private fun dec(value: Long): BigDecimal = BigDecimal.valueOf(value)

    /**
     * Placeholder words that carry no identity, matched after stripping whitespace and punctuation
     * so `"n / a"`, `"n.a."` and `"--"` collapse onto the same entries. The Chinese placeholders are
     * listed explicitly even though the ASCII-only charset already rejects every non-ASCII character.
     */
    private val PLACEHOLDER_IDENTITIES: Set<String> = setOf(
        "unknown", "n/a", "na", "none", "null", "nil", "undefined", "tbd", "todo",
        "anonymous", "placeholder", "-", "--", "?", "??", "...",
        "未知", "暂无", "无", "待定", "未填写",
    )

    /** The only characters a controlled identifier may contain after NFKC normalisation. */
    private val IDENTIFIER_CHARS: Set<Char> = ('a'..'z').toSet() + ('0'..'9').toSet() + setOf('.', '_', '-')

    private fun isPlaceholder(normalised: String): Boolean {
        if (normalised in PLACEHOLDER_IDENTITIES) return true
        val stripped = normalised.filter { it.isLetterOrDigit() }
        return stripped in PLACEHOLDER_IDENTITIES || stripped.isEmpty()
    }

    /**
     * NFKC-normalised, trimmed, lower-case form of a controlled identifier. Rejects any control,
     * format, enclosing or combining mark (NUL, zero-width space, U+034F CGJ, U+3164 hangul filler,
     * U+2800 braille blank, combining accents), any non-ASCII homoglyph (for example Cyrillic
     * `\u0430cme`), and every English or Chinese placeholder word.
     */
    private fun identity(name: String, value: String): String {
        requireNoForbiddenIdentityChars(name, value)
        val normalised = Normalizer.normalize(value.trim { it == ' ' }, Normalizer.Form.NFKC).lowercase()
        require(normalised.isNotEmpty()) { "$name must not be blank" }
        normalised.forEach { ch ->
            val type = Character.getType(ch)
            require(
                type != Character.CONTROL.toInt() &&
                    type != Character.FORMAT.toInt() &&
                    type != Character.NON_SPACING_MARK.toInt() &&
                    type != Character.ENCLOSING_MARK.toInt() &&
                    type != Character.UNASSIGNED.toInt()
            ) { "$name contains a control, format or combining character (U+%04X)".format(ch.code) }
            require(ch in IDENTIFIER_CHARS) { "$name must be ASCII [a-z0-9._-], found '${ch}' (U+%04X)".format(ch.code) }
        }
        require(!isPlaceholder(normalised)) { "$name must not be a placeholder '$normalised'" }
        return normalised
    }

    /**
     * Pre-trim rejection of raw identity characters: every Cc control (including `\t`, `\n`, `\r`,
     * `\u001F`, NUL), Cf format, Mn non-spacing mark, Me enclosing mark, isolated UTF-16 surrogate,
     * every Co private-use and Cn unassigned code point (for example U+2065, U+0378, U+FDD0,
     * U+FFFE, U+FFFF), every invisible whitespace other than plain ASCII space `' '`, and every
     * invisible filler (U+115F, U+1160, U+2800, U+3164, U+FFA0) is refused before any trimming or
     * NFKC can hide it.
     */
    private fun requireNoForbiddenIdentityChars(name: String, value: String) {
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch.isHighSurrogate()) {
                require(index + 1 < value.length && value[index + 1].isLowSurrogate()) {
                    "$name contains an isolated UTF-16 high surrogate (U+%04X)".format(ch.code)
                }
            } else if (ch.isLowSurrogate()) {
                require(false) { "$name contains an isolated UTF-16 low surrogate (U+%04X)".format(ch.code) }
            }
            val codePoint = value.codePointAt(index)
            require(!isForbiddenIdentityCodePoint(codePoint)) {
                "$name contains a control, format, combining or invisible whitespace character (U+%04X)".format(codePoint)
            }
            index += Character.charCount(codePoint)
        }
    }

    /** True when the raw string carries any character an identity must reject before trimming. */
    private fun containsForbiddenIdentityChars(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch.isHighSurrogate()) {
                if (index + 1 >= value.length || !value[index + 1].isLowSurrogate()) return true
            } else if (ch.isLowSurrogate()) {
                return true
            }
            val codePoint = value.codePointAt(index)
            if (isForbiddenIdentityCodePoint(codePoint)) return true
            index += Character.charCount(codePoint)
        }
        return false
    }

    /**
     * One shared rule for raw identity characters: any Cc control, Cf format, Mn/Me mark,
     * surrogate, private-use (Co) or unassigned (Cn, for example U+2065, U+0378, U+FDD0,
     * U+FFFE, U+FFFF) code point, ISO control, whitespace other than plain ASCII space `' '`, or
     * invisible filler (Hangul Fillers U+115F / U+1160 / U+3164 / U+FFA0, Braille Pattern Blank
     * U+2800; these are Lo/Lm letters with no visible glyph, so Character type alone does not
     * catch them) is forbidden.
     */
    private fun isForbiddenIdentityCodePoint(codePoint: Int): Boolean {
        if (
            codePoint == 0x115F ||
            codePoint == 0x1160 ||
            codePoint == 0x2800 ||
            codePoint == 0x3164 ||
            codePoint == 0xFFA0
        ) return true
        val type = Character.getType(codePoint)
        if (
            type == Character.CONTROL.toInt() ||
            type == Character.FORMAT.toInt() ||
            type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            type == Character.SURROGATE.toInt() ||
            type == Character.PRIVATE_USE.toInt() ||
            type == Character.UNASSIGNED.toInt()
        ) return true
        if (Character.isISOControl(codePoint)) return true
        return codePoint != ' '.code && (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint))
    }

    private fun vendorIdentity(name: String, value: String): String = identity(name, value)

    /** True when `candidate` is at least [reductionPercent] percent below `baseline`. */
    private fun reducedByAtLeast(baseline: BigDecimal, candidate: BigDecimal, reductionPercent: Int): Boolean {
        if (baseline.signum() <= 0) return false // no reduction can be proven against a zero baseline
        return baseline.subtract(candidate).multiply(HUNDRED) >= baseline.multiply(BigDecimal(reductionPercent))
    }

    private fun reducedByAtLeast(baseline: Double, candidate: Double, reductionPercent: Int): Boolean =
        reducedByAtLeast(dec(baseline), dec(candidate), reductionPercent)

    /** True when `candidate` exceeds `baseline` by at most [regressionPercent] percent. */
    private fun regressedByAtMost(baseline: BigDecimal, candidate: BigDecimal, regressionPercent: Int): Boolean =
        candidate.multiply(HUNDRED) <= baseline.multiply(HUNDRED.add(BigDecimal(regressionPercent)))

    private fun regressedByAtMost(baseline: Double, candidate: Double, regressionPercent: Int): Boolean =
        regressedByAtMost(dec(baseline), dec(candidate), regressionPercent)

    /** True when `part` is at most [percent] percent of `whole` (exact integer cross-multiplication). */
    private fun atMostPercentOf(part: Int, whole: Int, percent: Int): Boolean =
        BigDecimal(part).multiply(HUNDRED) <= BigDecimal(whole).multiply(BigDecimal(percent))

    /** Exact median of a non-empty sample list. */
    private fun median(name: String, values: List<Double>): BigDecimal {
        val sorted = values.map { dec(it) }.sorted()
        require(sorted.isNotEmpty()) { "$name must contain at least one sample" }
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) sorted[mid - 1].add(sorted[mid]).divide(BigDecimal(2)) else sorted[mid]
    }

    /** Small scoped builder so each KR evaluator reads top-to-bottom with early exits. */
    private class KrScope(val kr: String) {
        val problems = mutableListOf<String>()
        val shortages = mutableListOf<String>()

        /** FAILED wins over INSUFFICIENT_SAMPLES so an early sample shortage can never hide a detected failure. */
        fun conclude(): KrVerdict = when {
            problems.isNotEmpty() -> KrVerdict(kr, KrStatus.FAILED, problems + shortages)
            shortages.isNotEmpty() -> KrVerdict(kr, KrStatus.INSUFFICIENT_SAMPLES, shortages)
            else -> KrVerdict(kr, KrStatus.PASSED, emptyList())
        }
    }

    private inline fun kr(id: String, block: KrScope.() -> Unit): KrVerdict {
        val scope = KrScope(id)
        scope.block()
        return scope.conclude()
    }

    // ---------------------------------------------------------------- KR9 (KR2.1)

    /** Streaming scenario that must be sampled for KR9. */
    enum class StreamingScenario { STATIC_MULTI_WINDOW, FAST_VIDEO, CONTINUOUS_INTERACTION }

    /**
     * One 60 s streaming round comparing baseline and candidate under identical quality, bitrate,
     * refresh rate, scene and device. Jitter percentiles satisfy `p99 >= p95 >= p50` on each side;
     * dropped-frame rates are fractions in `0.0..1.0`. [discardedSlowFrames] counts slow frames
     * removed from the capture; the gate requires zero so candidates cannot pass by trimming.
     */
    data class JitterSample(
        val p50JitterBaselineMs: Double,
        val p50JitterCandidateMs: Double,
        val p95JitterBaselineMs: Double,
        val p95JitterCandidateMs: Double,
        val p99JitterBaselineMs: Double,
        val p99JitterCandidateMs: Double,
        val droppedFrameRateBaseline: Double,
        val droppedFrameRateCandidate: Double,
        val durationSeconds: Int,
        val discardedSlowFrames: Int,
    ) {
        init {
            positive("p50JitterBaselineMs", p50JitterBaselineMs)
            measure("p50JitterCandidateMs", p50JitterCandidateMs)
            positive("p95JitterBaselineMs", p95JitterBaselineMs)
            measure("p95JitterCandidateMs", p95JitterCandidateMs)
            positive("p99JitterBaselineMs", p99JitterBaselineMs)
            measure("p99JitterCandidateMs", p99JitterCandidateMs)
            fraction("droppedFrameRateBaseline", droppedFrameRateBaseline)
            fraction("droppedFrameRateCandidate", droppedFrameRateCandidate)
            positive("droppedFrameRateBaseline", droppedFrameRateBaseline)
            require(p99JitterBaselineMs >= p95JitterBaselineMs && p95JitterBaselineMs >= p50JitterBaselineMs) {
                "baseline jitter must satisfy p99 >= p95 >= p50"
            }
            require(p99JitterCandidateMs >= p95JitterCandidateMs && p95JitterCandidateMs >= p50JitterCandidateMs) {
                "candidate jitter must satisfy p99 >= p95 >= p50"
            }
            require(durationSeconds == KR9_SAMPLE_DURATION_SECONDS) {
                "durationSeconds must be $KR9_SAMPLE_DURATION_SECONDS, was $durationSeconds"
            }
            count("discardedSlowFrames", discardedSlowFrames)
        }
    }

    /** All rounds recorded for one [StreamingScenario]; [samples] is an immutable snapshot. */
    data class ScenarioSamples(val scenario: StreamingScenario, val samples: FrozenList<JitterSample>) {
        constructor(scenario: StreamingScenario, samples: List<JitterSample>) : this(scenario, FrozenList(samples))

        init {
            require(samples.isNotEmpty()) { "samples for $scenario must not be empty" }
        }
    }

    /** KR9 evidence: one [ScenarioSamples] per scenario; [scenarios] is an immutable snapshot. */
    data class Kr9Evidence(val scenarios: FrozenList<ScenarioSamples>) {
        constructor(scenarios: List<ScenarioSamples>) : this(FrozenList(scenarios))

        init {
            require(scenarios.isNotEmpty()) { "scenarios must not be empty" }
            require(scenarios.map { it.scenario }.toSet().size == scenarios.size) { "scenarios must be unique" }
        }
    }

    /** KR9: each scenario needs 3 x 60 s; P95 jitter -20 %, dropped-frame rate -50 %, P99 jitter regression <= 5 %. */
    fun evaluateKr9(evidence: Kr9Evidence): KrVerdict = kr("KR9") {
        StreamingScenario.values().forEach { scenario ->
            val group = evidence.scenarios.firstOrNull { it.scenario == scenario }
            if (group == null) {
                shortages += "missing scenario $scenario"
            } else {
                if (group.samples.size < KR9_MIN_SAMPLES_PER_SCENARIO) {
                    shortages += "$scenario has ${group.samples.size} samples, needs $KR9_MIN_SAMPLES_PER_SCENARIO"
                }
                group.samples.forEachIndexed { index, s ->
                    val tag = "$scenario[$index]"
                    if (s.discardedSlowFrames != 0) problems += "$tag discarded ${s.discardedSlowFrames} slow frames"
                    if (!reducedByAtLeast(s.p95JitterBaselineMs, s.p95JitterCandidateMs, 20)) {
                        problems += "$tag P95 jitter reduction below 20 %"
                    }
                    if (!reducedByAtLeast(s.droppedFrameRateBaseline, s.droppedFrameRateCandidate, 50)) {
                        problems += "$tag dropped-frame rate reduction below 50 %"
                    }
                    if (!regressedByAtMost(s.p99JitterBaselineMs, s.p99JitterCandidateMs, 5)) {
                        problems += "$tag P99 jitter regression above 5 %"
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- KR10 (KR2.2)

    /**
     * Encode-to-present latency for one camera path at identical quality. Median and P95 must
     * each drop >= 15 % against the baseline; percentiles satisfy `p95 >= median`.
     */
    data class LatencyComparison(
        val baselineMedianMs: Double,
        val baselineP95Ms: Double,
        val candidateMedianMs: Double,
        val candidateP95Ms: Double,
    ) {
        init {
            positive("baselineMedianMs", baselineMedianMs)
            positive("baselineP95Ms", baselineP95Ms)
            measure("candidateMedianMs", candidateMedianMs)
            measure("candidateP95Ms", candidateP95Ms)
            require(baselineP95Ms >= baselineMedianMs) { "baseline latency must satisfy p95 >= median" }
            require(candidateP95Ms >= candidateMedianMs) { "candidate latency must satisfy p95 >= median" }
        }
    }

    /**
     * KR10 evidence. [hardwareDecodeCoveragePercent] is the share of approved decode paths that
     * ran on the hardware path (`0.0..100.0`). [hevcFallbackSwitches] must be exactly one and
     * [hevcFallbackLatencyMs] at most 1000 to prove a single H.264 switch within one second of an
     * HEVC initialisation failure (no silent downgrade, no retry storm).
     */
    data class Kr10Evidence(
        val internalLatency: LatencyComparison,
        val externalLatency: LatencyComparison,
        val hardwareDecodeCoveragePercent: Double,
        val hevcFallbackSwitches: Int,
        val hevcFallbackLatencyMs: Long,
    ) {
        init {
            percent("hardwareDecodeCoveragePercent", hardwareDecodeCoveragePercent)
            count("hevcFallbackSwitches", hevcFallbackSwitches)
            require(hevcFallbackLatencyMs >= 0) { "hevcFallbackLatencyMs must be non-negative" }
        }
    }

    /** KR10: internal and external latency each -15 % on median and P95, 100 % hardware decode, one <= 1 s HEVC fallback. */
    fun evaluateKr10(evidence: Kr10Evidence): KrVerdict = kr("KR10") {
        listOf("internal" to evidence.internalLatency, "external" to evidence.externalLatency).forEach { (path, latency) ->
            if (!reducedByAtLeast(latency.baselineMedianMs, latency.candidateMedianMs, 15)) {
                problems += "$path median latency reduction below 15 %"
            }
            if (!reducedByAtLeast(latency.baselineP95Ms, latency.candidateP95Ms, 15)) {
                problems += "$path P95 latency reduction below 15 %"
            }
        }
        if (dec(evidence.hardwareDecodeCoveragePercent).compareTo(HUNDRED) != 0) {
            problems += "hardware decode coverage ${evidence.hardwareDecodeCoveragePercent} % is not 100 %"
        }
        if (evidence.hevcFallbackSwitches != 1 || evidence.hevcFallbackLatencyMs > 1_000L) {
            problems += "HEVC fallback must be exactly one switch within 1000 ms"
        }
    }

    // ---------------------------------------------------------------- KR11 (KR2.3)

    /**
     * KR11 evidence. [clipboardP95Ms] is the clipboard round-trip P95, [focusLossReleaseP95Ms] the
     * key release P95 after focus loss and similar exits, and [clipboardDirectionsCovered] counts
     * the measured clipboard directions (desktop -> headset and headset -> desktop).
     * [faultRounds] is the number of injection rounds; [residualClipboardSessions] and
     * [stuckKeys] must both be zero across all of them. Correctness rates are percentages.
     */
    class Kr11Evidence private constructor(
        val clipboardP95Ms: Double,
        val focusLossReleaseP95Ms: Double,
        val clipboardRoundTripCorrectPercent: Double,
        val shortcutCorrectPercent: Double,
        val clipboardDirectionsCovered: Int,
        val faultRounds: Int,
        val residualClipboardSessions: Int,
        val stuckKeys: Int,
        validated: Validated,
    ) {
        init {
            require(validated === Validated) { "Kr11Evidence must be built from validated values" }
        }
        constructor(
            clipboardP95Ms: Double,
            focusLossReleaseP95Ms: Double,
            clipboardRoundTripCorrectPercent: Double,
            shortcutCorrectPercent: Double,
            clipboardDirectionsCovered: Int,
            faultRounds: Int,
            residualClipboardSessions: Int,
            stuckKeys: Int,
        ) : this(
            measure("clipboardP95Ms", clipboardP95Ms),
            measure("focusLossReleaseP95Ms", focusLossReleaseP95Ms),
            validatePercent("clipboardRoundTripCorrectPercent", clipboardRoundTripCorrectPercent),
            validatePercent("shortcutCorrectPercent", shortcutCorrectPercent),
            validateDirections(clipboardDirectionsCovered),
            count("faultRounds", faultRounds),
            count("residualClipboardSessions", residualClipboardSessions),
            count("stuckKeys", stuckKeys),
            Validated,
        )

        fun copy(
            clipboardP95Ms: Double = this.clipboardP95Ms,
            focusLossReleaseP95Ms: Double = this.focusLossReleaseP95Ms,
            clipboardRoundTripCorrectPercent: Double = this.clipboardRoundTripCorrectPercent,
            shortcutCorrectPercent: Double = this.shortcutCorrectPercent,
            clipboardDirectionsCovered: Int = this.clipboardDirectionsCovered,
            faultRounds: Int = this.faultRounds,
            residualClipboardSessions: Int = this.residualClipboardSessions,
            stuckKeys: Int = this.stuckKeys,
        ): Kr11Evidence = Kr11Evidence(
            clipboardP95Ms,
            focusLossReleaseP95Ms,
            clipboardRoundTripCorrectPercent,
            shortcutCorrectPercent,
            clipboardDirectionsCovered,
            faultRounds,
            residualClipboardSessions,
            stuckKeys,
        )

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Kr11Evidence) return false
            return clipboardP95Ms.toRawBits() == other.clipboardP95Ms.toRawBits() &&
                focusLossReleaseP95Ms.toRawBits() == other.focusLossReleaseP95Ms.toRawBits() &&
                clipboardRoundTripCorrectPercent.toRawBits() == other.clipboardRoundTripCorrectPercent.toRawBits() &&
                shortcutCorrectPercent.toRawBits() == other.shortcutCorrectPercent.toRawBits() &&
                clipboardDirectionsCovered == other.clipboardDirectionsCovered &&
                faultRounds == other.faultRounds &&
                residualClipboardSessions == other.residualClipboardSessions &&
                stuckKeys == other.stuckKeys
        }

        override fun hashCode(): Int {
            var result = clipboardP95Ms.toRawBits().hashCode()
            result = 31 * result + focusLossReleaseP95Ms.toRawBits().hashCode()
            result = 31 * result + clipboardRoundTripCorrectPercent.toRawBits().hashCode()
            result = 31 * result + shortcutCorrectPercent.toRawBits().hashCode()
            result = 31 * result + clipboardDirectionsCovered
            result = 31 * result + faultRounds
            result = 31 * result + residualClipboardSessions
            result = 31 * result + stuckKeys
            return result
        }

        override fun toString(): String =
            "Kr11Evidence(clipboardP95Ms=$clipboardP95Ms, focusLossReleaseP95Ms=$focusLossReleaseP95Ms, " +
                "clipboardRoundTripCorrectPercent=$clipboardRoundTripCorrectPercent, shortcutCorrectPercent=$shortcutCorrectPercent, " +
                "clipboardDirectionsCovered=$clipboardDirectionsCovered, faultRounds=$faultRounds, " +
                "residualClipboardSessions=$residualClipboardSessions, stuckKeys=$stuckKeys)"

        private object Validated

        private companion object {
            fun validatePercent(name: String, raw: Double): Double {
                percent(name, raw)
                fraction("${name}_fraction", normalizeZero(raw) / 100.0)
                return normalizeZero(raw)
            }

            fun validateDirections(value: Int): Int {
                positiveCount("clipboardDirectionsCovered", value)
                require(value <= KR11_REQUIRED_CLIPBOARD_DIRECTIONS) {
                    "clipboardDirectionsCovered must be at most $KR11_REQUIRED_CLIPBOARD_DIRECTIONS"
                }
                return value
            }
        }
    }

    /** KR11: clipboard P95 <= 300 ms, focus-loss release <= 100 ms, 100 % correctness, 100 rounds with zero residue and zero stuck keys. */
    fun evaluateKr11(evidence: Kr11Evidence): KrVerdict = kr("KR11") {
        if (evidence.faultRounds < KR11_MIN_FAULT_ROUNDS) {
            shortages += "fault rounds ${evidence.faultRounds} below $KR11_MIN_FAULT_ROUNDS"
        }
        if (evidence.clipboardDirectionsCovered < KR11_REQUIRED_CLIPBOARD_DIRECTIONS) {
            shortages += "clipboard directions covered ${evidence.clipboardDirectionsCovered}, needs $KR11_REQUIRED_CLIPBOARD_DIRECTIONS"
        }
        if (dec(evidence.clipboardP95Ms) > BigDecimal(300)) problems += "clipboard P95 ${evidence.clipboardP95Ms} ms above 300 ms"
        if (dec(evidence.focusLossReleaseP95Ms) > BigDecimal(100)) problems += "focus-loss release P95 ${evidence.focusLossReleaseP95Ms} ms above 100 ms"
        val roundTrip = normalizeZero(evidence.clipboardRoundTripCorrectPercent)
        val shortcut = normalizeZero(evidence.shortcutCorrectPercent)
        if (dec(roundTrip).compareTo(HUNDRED) != 0) {
            problems += "clipboard round-trip correctness $roundTrip % is not 100 %"
        }
        if (dec(shortcut).compareTo(HUNDRED) != 0) {
            problems += "shortcut correctness $shortcut % is not 100 %"
        }
        if (evidence.residualClipboardSessions != 0) problems += "residual clipboard sessions ${evidence.residualClipboardSessions} must be 0"
        if (evidence.stuckKeys != 0) problems += "stuck keys ${evidence.stuckKeys} must be 0"
    }

    // ---------------------------------------------------------------- KR12 (KR2.4)

    /** Fault-injection report; percentiles satisfy `p95 >= p50`. */
    data class ReconnectReport(
        val faultRounds: Int,
        val backoffCompliantRounds: Int,
        val residualSessions: Int,
        val recoveryFirstFrameP50Ms: Double,
        val recoveryFirstFrameP95Ms: Double,
        val cancelP95Ms: Double,
    ) {
        init {
            count("faultRounds", faultRounds)
            count("backoffCompliantRounds", backoffCompliantRounds)
            require(backoffCompliantRounds <= faultRounds) { "backoffCompliantRounds must not exceed faultRounds" }
            count("residualSessions", residualSessions)
            measure("recoveryFirstFrameP50Ms", recoveryFirstFrameP50Ms)
            measure("recoveryFirstFrameP95Ms", recoveryFirstFrameP95Ms)
            measure("cancelP95Ms", cancelP95Ms)
            require(recoveryFirstFrameP95Ms >= recoveryFirstFrameP50Ms) { "recovery first frame must satisfy p95 >= p50" }
        }
    }

    /** Long-run scenario for the 30 min x 3 soak. */
    enum class SoakScenario { IDLE, STREAMING, AGENT, VOICE }

    /**
     * One 30-minute soak run comparing peak memory (bytes) and average power against positive
     * baselines. Memory is compared as an exact 64-bit integer, never through Double.
     */
    data class SoakSample(
        val peakMemoryBaselineBytes: Long,
        val peakMemoryCandidateBytes: Long,
        val averagePowerBaselineWatts: Double,
        val averagePowerCandidateWatts: Double,
        val durationMinutes: Int,
        val unexplainedThrottleEvents: Int,
    ) {
        init {
            positiveBytes("peakMemoryBaselineBytes", peakMemoryBaselineBytes)
            require(peakMemoryCandidateBytes >= 0) { "peakMemoryCandidateBytes must be non-negative" }
            positive("averagePowerBaselineWatts", averagePowerBaselineWatts)
            measure("averagePowerCandidateWatts", averagePowerCandidateWatts)
            require(durationMinutes == KR12_LONG_RUN_MINUTES) {
                "durationMinutes must be $KR12_LONG_RUN_MINUTES, was $durationMinutes"
            }
            count("unexplainedThrottleEvents", unexplainedThrottleEvents)
        }
    }

    /** All runs recorded for one [SoakScenario]; [runs] is an immutable snapshot. */
    data class SoakRuns(val scenario: SoakScenario, val runs: FrozenList<SoakSample>) {
        constructor(scenario: SoakScenario, runs: List<SoakSample>) : this(scenario, FrozenList(runs))

        init {
            require(runs.isNotEmpty()) { "runs for $scenario must not be empty" }
        }
    }

    /** KR12 evidence; [soakScenarios] is an immutable snapshot. */
    data class Kr12Evidence(val reconnect: ReconnectReport, val soakScenarios: FrozenList<SoakRuns>) {
        constructor(reconnect: ReconnectReport, soakScenarios: List<SoakRuns>) : this(reconnect, FrozenList(soakScenarios))

        init {
            require(soakScenarios.isNotEmpty()) { "soakScenarios must not be empty" }
            require(soakScenarios.map { it.scenario }.toSet().size == soakScenarios.size) { "soakScenarios must be unique" }
        }
    }

    /** KR12: 100 fault rounds compliant, zero residual sessions, bounded recovery/cancel, 4 x (30 min x 3) soak within growth caps. */
    fun evaluateKr12(evidence: Kr12Evidence): KrVerdict = kr("KR12") {
        val r = evidence.reconnect
        if (r.faultRounds < KR12_MIN_FAULT_ROUNDS) shortages += "fault rounds ${r.faultRounds} below $KR12_MIN_FAULT_ROUNDS"
        if (r.backoffCompliantRounds != r.faultRounds) problems += "backoff compliance ${r.backoffCompliantRounds}/${r.faultRounds} is not 100 %"
        if (r.residualSessions != 0) problems += "residual sessions ${r.residualSessions} must be 0"
        if (dec(r.recoveryFirstFrameP50Ms) > BigDecimal(2_000)) problems += "recovery first-frame P50 ${r.recoveryFirstFrameP50Ms} ms above 2000 ms"
        if (dec(r.recoveryFirstFrameP95Ms) > BigDecimal(5_000)) problems += "recovery first-frame P95 ${r.recoveryFirstFrameP95Ms} ms above 5000 ms"
        if (dec(r.cancelP95Ms) > BigDecimal(100)) problems += "cancel P95 ${r.cancelP95Ms} ms above 100 ms"
        SoakScenario.values().forEach { scenario ->
            val group = evidence.soakScenarios.firstOrNull { it.scenario == scenario }
            if (group == null) {
                shortages += "missing soak scenario $scenario"
                return@forEach
            }
            if (group.runs.size < KR12_MIN_LONG_RUNS) {
                shortages += "$scenario has ${group.runs.size} soak runs, needs $KR12_MIN_LONG_RUNS"
            }
            group.runs.forEachIndexed { index, run ->
                val tag = "$scenario[$index]"
                if (run.unexplainedThrottleEvents != 0) problems += "$tag has ${run.unexplainedThrottleEvents} unexplained thermal throttles"
                if (!regressedByAtMost(dec(run.peakMemoryBaselineBytes), dec(run.peakMemoryCandidateBytes), 10)) {
                    problems += "$tag peak memory growth above 10 %"
                }
                if (!regressedByAtMost(run.averagePowerBaselineWatts, run.averagePowerCandidateWatts, 5)) {
                    problems += "$tag average power growth above 5 %"
                }
            }
        }
    }

    // ---------------------------------------------------------------- KR13-KR15 (KR3.1-KR3.3)

    /**
     * Vendor avoidance shared by KR13-KR15: the reviewer's vendor must differ from the author's.
     * Both names are NFKC-normalised, trimmed and lower-cased before comparison, so `Acme` and
     * `ａｃｍｅ` are one vendor, while `acme\u200B` is rejected outright. Both sides go through the
     * controlled ASCII identifier rule: control/format/combining/filler characters and non-ASCII
     * homoglyphs (for example Cyrillic `\u0430cme`) are illegal, and English or Chinese placeholder
     * words (`unknown`, `n/a`, `none`, `null`, `nil`, `undefined`, `tbd`, `todo`, `anonymous`,
     * `placeholder`, `-`, `--`, `?`, `??`, `...`, `未知`, `暂无`, `无`, `待定`, `未填写`) are
     * rejected because they prove nothing.
     */
    data class VendorAvoidance(val authorVendor: String, val reviewerVendor: String) {
        /** Normalised author vendor. */
        val normalizedAuthor: String = vendorIdentity("authorVendor", authorVendor)
        /** Normalised reviewer vendor. */
        val normalizedReviewer: String = vendorIdentity("reviewerVendor", reviewerVendor)

        val isIndependent: Boolean get() = normalizedAuthor != normalizedReviewer
    }

    /**
     * One pre-registered dispatch-to-independent-acceptance cycle. [executorId] is the party that
     * did the work and [reviewerId] the party that independently accepted it; they must differ.
     */
    data class DispatchCycleSample(
        val requirementId: String,
        val executorId: String,
        val reviewerId: String,
        val preRegistered: Boolean,
        val dispatchToAcceptanceMinutes: Double,
    ) {
        /** Normalised requirement id, used for de-duplication across samples. */
        val normalizedRequirementId: String = identity("requirementId", requirementId)
        /** Normalised executor id. */
        val normalizedExecutorId: String = identity("executorId", executorId)
        /** Normalised reviewer id. */
        val normalizedReviewerId: String = identity("reviewerId", reviewerId)

        init {
            require(normalizedExecutorId != normalizedReviewerId) {
                "dispatch cycle $normalizedRequirementId was accepted by its own executor"
            }
            require(preRegistered) { "dispatch cycle $normalizedRequirementId must be pre-registered" }
            positive("dispatchToAcceptanceMinutes", dispatchToAcceptanceMinutes)
        }
    }

    /**
     * KR13 evidence. [dispatchCycles] is an immutable snapshot of pre-registered cycle samples;
     * their normalised requirement ids must be unique, so one requirement cannot be replicated to
     * clear the sample threshold.
     */
    data class Kr13Evidence(
        val p0Requirements: Int,
        val withExecutablePositiveAndNegativeCases: Int,
        val withReverificationReceipts: Int,
        val p0DefectsFound: Int,
        val escapedP0Defects: Int,
        val vendor: VendorAvoidance,
        val dispatchCycles: FrozenList<DispatchCycleSample>,
    ) {
        constructor(
            p0Requirements: Int,
            withExecutablePositiveAndNegativeCases: Int,
            withReverificationReceipts: Int,
            p0DefectsFound: Int,
            escapedP0Defects: Int,
            vendor: VendorAvoidance,
            dispatchCycles: List<DispatchCycleSample>,
        ) : this(p0Requirements, withExecutablePositiveAndNegativeCases, withReverificationReceipts, p0DefectsFound, escapedP0Defects, vendor, FrozenList(dispatchCycles))

        init {
            count("p0Requirements", p0Requirements)
            count("withExecutablePositiveAndNegativeCases", withExecutablePositiveAndNegativeCases)
            require(withExecutablePositiveAndNegativeCases <= p0Requirements) { "examples exceed p0Requirements" }
            count("withReverificationReceipts", withReverificationReceipts)
            require(withReverificationReceipts <= p0Requirements) { "receipts exceed p0Requirements" }
            count("p0DefectsFound", p0DefectsFound)
            count("escapedP0Defects", escapedP0Defects)
            require(escapedP0Defects <= p0DefectsFound) { "escapedP0Defects exceed p0DefectsFound" }
            require(dispatchCycles.map { it.normalizedRequirementId }.toSet().size == dispatchCycles.size) {
                "dispatchCycles must cover distinct requirementId values"
            }
        }
    }

    /**
     * KR13: 100 % P0 examples and receipts, P0 escape rate <= 5 % over a non-empty defect
     * population, and a pre-registered dispatch cycle median at least 30 % below 106.85 minutes.
     * Zero recorded defects or too few cycle samples leave the rate unproven.
     */
    fun evaluateKr13(evidence: Kr13Evidence): KrVerdict = kr("KR13") {
        if (evidence.p0Requirements == 0) shortages += "no P0 requirements recorded"
        if (!evidence.vendor.isIndependent) problems += "reviewer vendor ${evidence.vendor.reviewerVendor} matches author vendor"
        if (evidence.withExecutablePositiveAndNegativeCases != evidence.p0Requirements) {
            problems += "executable positive/negative examples ${evidence.withExecutablePositiveAndNegativeCases}/${evidence.p0Requirements} is not 100 %"
        }
        if (evidence.withReverificationReceipts != evidence.p0Requirements) {
            problems += "re-verification receipts ${evidence.withReverificationReceipts}/${evidence.p0Requirements} is not 100 %"
        }
        if (evidence.p0DefectsFound == 0) {
            shortages += "no P0 defects observed, escape rate denominator is 0"
        } else if (!atMostPercentOf(evidence.escapedP0Defects, evidence.p0DefectsFound, 5)) {
            problems += "P0 escape rate ${evidence.escapedP0Defects}/${evidence.p0DefectsFound} above 5 %"
        }
        if (evidence.dispatchCycles.size < KR13_MIN_DISPATCH_SAMPLES) {
            shortages += "${evidence.dispatchCycles.size} dispatch cycle samples, needs $KR13_MIN_DISPATCH_SAMPLES"
        } else if (!reducedByAtLeast(
                DISPATCH_CYCLE_BASELINE_MINUTES,
                median("dispatchCycles", evidence.dispatchCycles.map { it.dispatchToAcceptanceMinutes }),
                30,
            )
        ) {
            problems += "dispatch-to-independent-acceptance median reduction below 30 % against $KR13_DISPATCH_CYCLE_BASELINE_MINUTES min"
        }
    }

    /** KR14 evidence: SDK / FFI / control-protocol contract coverage and breaking-change interception. */
    data class Kr14Evidence(
        val requiredCapabilities: Int,
        val coveredCapabilities: Int,
        val breakingChanges: Int,
        val interceptedBreakingChanges: Int,
        val unexplainedVersionDrifts: Int,
        val vendor: VendorAvoidance,
    ) {
        init {
            require(requiredCapabilities >= KR14_MIN_REQUIRED_CAPABILITIES) {
                "requiredCapabilities must be at least $KR14_MIN_REQUIRED_CAPABILITIES, was $requiredCapabilities"
            }
            count("coveredCapabilities", coveredCapabilities)
            require(coveredCapabilities <= requiredCapabilities) { "coveredCapabilities exceed requiredCapabilities" }
            count("breakingChanges", breakingChanges)
            count("interceptedBreakingChanges", interceptedBreakingChanges)
            require(interceptedBreakingChanges <= breakingChanges) { "interceptedBreakingChanges exceed breakingChanges" }
            count("unexplainedVersionDrifts", unexplainedVersionDrifts)
        }
    }

    /**
     * KR14: 100 % coverage and interception, zero unexplained version drift, independent reviewer.
     * With no breaking change ever attempted the interception rate has no denominator.
     */
    fun evaluateKr14(evidence: Kr14Evidence): KrVerdict = kr("KR14") {
        if (!evidence.vendor.isIndependent) problems += "reviewer vendor ${evidence.vendor.reviewerVendor} matches author vendor"
        if (evidence.coveredCapabilities != evidence.requiredCapabilities) {
            problems += "contract coverage ${evidence.coveredCapabilities}/${evidence.requiredCapabilities} is not 100 %"
        }
        if (evidence.breakingChanges == 0) shortages += "no breaking changes attempted, interception rate denominator is 0"
        if (evidence.interceptedBreakingChanges != evidence.breakingChanges) {
            problems += "breaking-change interception ${evidence.interceptedBreakingChanges}/${evidence.breakingChanges} is not 100 %"
        }
        if (evidence.unexplainedVersionDrifts != 0) problems += "unexplained version drifts ${evidence.unexplainedVersionDrifts} must be 0"
    }

    /** The six real-device scripts that must be kept and traced for every candidate. */
    enum class DeviceScript { SCRIPT_01, SCRIPT_02, SCRIPT_03, SCRIPT_04, SCRIPT_05, SCRIPT_06 }

    /** The four wearing / experience items that must be measured separately on a real device. */
    enum class ExperienceItem { EYE_HAND_TRACKING, PASSTHROUGH, BINOCULAR_COMFORT, THERMAL }

    /** Kind of regression receipt. */
    enum class ReceiptKind { EMULATOR, REAL_DEVICE_SCRIPT, EXPERIENCE }

    /** Outcome recorded on a regression receipt. */
    enum class ReceiptResult { PASSED, FAILED, NOT_RUN }

    /**
     * One regression receipt. [deviceScript] is required for [ReceiptKind.REAL_DEVICE_SCRIPT] and
     * [experience] for [ReceiptKind.EXPERIENCE]; both must be absent otherwise. [itemId] is
     * normalised through the controlled ASCII identifier rule before de-duplication.
     */
    data class RegressionReceipt(
        val itemId: String,
        val kind: ReceiptKind,
        val result: ReceiptResult,
        val expired: Boolean,
        val vendor: VendorAvoidance,
        val deviceScript: DeviceScript? = null,
        val experience: ExperienceItem? = null,
    ) {
        /** Normalised item id; rejects control/format/combining characters and placeholder words. */
        val normalizedItemId: String = identity("itemId", itemId)

        init {
            when (kind) {
                ReceiptKind.REAL_DEVICE_SCRIPT -> {
                    require(deviceScript != null) { "receipt $itemId of kind REAL_DEVICE_SCRIPT must name its device script" }
                    require(experience == null) { "receipt $itemId of kind REAL_DEVICE_SCRIPT must not name an experience" }
                }
                ReceiptKind.EXPERIENCE -> {
                    require(experience != null) { "receipt $itemId of kind EXPERIENCE must name its experience item" }
                    require(deviceScript == null) { "receipt $itemId of kind EXPERIENCE must not name a device script" }
                }
                ReceiptKind.EMULATOR -> {
                    require(deviceScript == null && experience == null) { "emulator receipt $itemId must not name a script or experience" }
                }
            }
        }

        /** True when the receipt passed and is not expired. */
        val isAcceptable: Boolean get() = result == ReceiptResult.PASSED && !expired
    }

    /** KR15 evidence. [receipts] is an immutable snapshot; item ids are unique after normalisation. */
    data class Kr15Evidence(val receipts: FrozenList<RegressionReceipt>) {
        constructor(receipts: List<RegressionReceipt>) : this(FrozenList(receipts))

        init {
            require(receipts.map { it.normalizedItemId }.toSet().size == receipts.size) { "receipt itemIds must be unique" }
        }
    }

    /**
     * KR15: every candidate needs at least one fresh passing emulator receipt, all six real-device
     * scripts and all four experience items; nothing may be failed, expired or self-reviewed.
     */
    fun evaluateKr15(evidence: Kr15Evidence): KrVerdict = kr("KR15") {
        if (evidence.receipts.isEmpty()) {
            shortages += "no emulator or device receipts recorded"
            return@kr
        }
        if (evidence.receipts.none { it.kind == ReceiptKind.EMULATOR && it.isAcceptable }) {
            problems += "no fresh passing emulator receipt"
        }
        DeviceScript.values().forEach { script ->
            if (evidence.receipts.none { it.kind == ReceiptKind.REAL_DEVICE_SCRIPT && it.deviceScript == script && it.isAcceptable }) {
                problems += "real-device script $script has no fresh passing receipt"
            }
        }
        ExperienceItem.values().forEach { item ->
            if (evidence.receipts.none { it.kind == ReceiptKind.EXPERIENCE && it.experience == item && it.isAcceptable }) {
                problems += "experience $item has no fresh passing receipt"
            }
        }
        evidence.receipts.filter { !it.isAcceptable }.forEach { problems += "receipt ${it.normalizedItemId} is ${it.result}${if (it.expired) " and expired" else ""}" }
        evidence.receipts.filter { !it.vendor.isIndependent }.forEach { problems += "receipt ${it.normalizedItemId} reviewed by the author's own vendor" }
    }

    // ---------------------------------------------------------------- KR16 (KR3.4)

    /** Build or pipeline timing samples; may hold fewer than the required count, which the gate reports. */
    data class BuildSamples(val label: String, val seconds: FrozenList<Double>) {
        constructor(label: String, seconds: List<Double>) : this(label, FrozenList(seconds))

        init {
            identity("label", label)
            seconds.forEachIndexed { index, value -> positive("$label[$index]", value) }
        }

        val size: Int get() = seconds.size
    }

    /**
     * KR16 evidence. [debugApkBudgetBytes] defaults to [DEBUG_APK_MAX_BYTES]; a larger budget is
     * only accepted with a real [approvedBudgetRef] naming the approval: it is normalised through
     * the controlled ASCII identifier rule (no invisible/format/control characters, no English or
     * Chinese placeholder words, at least two letters/digits) so `"\u200B"`, `"unknown"` and
     * `"待定"` cannot stand in for an approval. [requiredChecksPassed]
     * / [requiredChecksTotal] cover the mandatory checks; [flakyRuns] / [totalRuns] define the
     * instability rate, which needs at least [KR16_MIN_INSTABILITY_RUNS] runs to be judged.
     */
    data class Kr16Evidence(
        val warmBuildBaseline: BuildSamples,
        val warmBuildCandidate: BuildSamples,
        val coldCiBaseline: BuildSamples,
        val coldCiCandidate: BuildSamples,
        val flakyRuns: Int,
        val totalRuns: Int,
        val requiredChecksPassed: Int,
        val requiredChecksTotal: Int,
        val debugApkBytes: Long,
        val debugApkBudgetBytes: Long = DEBUG_APK_MAX_BYTES,
        val approvedBudgetRef: String? = null,
    ) {
        init {
            count("flakyRuns", flakyRuns)
            count("totalRuns", totalRuns)
            require(flakyRuns <= totalRuns) { "flakyRuns exceed totalRuns" }
            count("requiredChecksPassed", requiredChecksPassed)
            positiveCount("requiredChecksTotal", requiredChecksTotal)
            require(requiredChecksPassed <= requiredChecksTotal) { "requiredChecksPassed exceed requiredChecksTotal" }
            require(debugApkBytes >= 0) { "debugApkBytes must be non-negative" }
            require(debugApkBudgetBytes > 0) { "debugApkBudgetBytes must be positive" }
            if (debugApkBudgetBytes > DEBUG_APK_MAX_BYTES) {
                val ref = approvedBudgetRef
                require(ref != null) {
                    "debugApkBudgetBytes above $DEBUG_APK_MAX_BYTES requires approvedBudgetRef"
                }
                val normalisedRef = identity("approvedBudgetRef", ref)
                require(normalisedRef.count { it.isLetterOrDigit() } >= 2) {
                    "approvedBudgetRef '$normalisedRef' carries no approval identity"
                }
            }
        }
    }

    /**
     * KR16: warm median -25 %, cold CI median -20 % against the frozen 4.12 min baseline (a
     * recorded baseline can only tighten it, never relax it), instability strictly < 2 % over at
     * least 100 runs, all required checks passed, debug APK within budget.
     */
    fun evaluateKr16(evidence: Kr16Evidence): KrVerdict = kr("KR16") {
        val sampleSets = listOf(
            "warm baseline" to evidence.warmBuildBaseline,
            "warm candidate" to evidence.warmBuildCandidate,
            "cold CI baseline" to evidence.coldCiBaseline,
            "cold CI candidate" to evidence.coldCiCandidate,
        )
        sampleSets.filter { it.second.size < KR16_MIN_BUILD_SAMPLES }.forEach {
            shortages += "${it.first} has ${it.second.size} samples, needs $KR16_MIN_BUILD_SAMPLES"
        }
        if (evidence.totalRuns < KR16_MIN_INSTABILITY_RUNS) {
            shortages += "instability rate measured over ${evidence.totalRuns} runs, needs $KR16_MIN_INSTABILITY_RUNS"
        }
        val warmSamples = listOf("warm baseline" to evidence.warmBuildBaseline, "warm candidate" to evidence.warmBuildCandidate)
        val coldSamples = listOf("cold CI baseline" to evidence.coldCiBaseline, "cold CI candidate" to evidence.coldCiCandidate)
        // Warm and cold are judged independently: a failure in one is reported even when the other lacks samples.
        if (warmSamples.all { it.second.size >= KR16_MIN_BUILD_SAMPLES }) {
            val warmBaseline = median("warmBuildBaseline", evidence.warmBuildBaseline.seconds)
            if (!reducedByAtLeast(warmBaseline, median("warmBuildCandidate", evidence.warmBuildCandidate.seconds), 25)) {
                problems += "warm build median reduction below 25 %"
            }
        }
        if (coldSamples.all { it.second.size >= KR16_MIN_BUILD_SAMPLES }) {
            val coldBaseline = minOf(median("coldCiBaseline", evidence.coldCiBaseline.seconds), COLD_CI_BASELINE_SECONDS)
            if (!reducedByAtLeast(coldBaseline, median("coldCiCandidate", evidence.coldCiCandidate.seconds), 20)) {
                problems += "cold CI median reduction below 20 % against the $KR16_COLD_CI_BASELINE_MINUTES min baseline"
            }
        }
        if (evidence.totalRuns > 0 &&
            BigDecimal(evidence.flakyRuns).multiply(HUNDRED) >= BigDecimal(evidence.totalRuns).multiply(BigDecimal(2))
        ) {
            problems += "instability rate ${evidence.flakyRuns}/${evidence.totalRuns} is not below 2 %"
        }
        if (evidence.requiredChecksPassed != evidence.requiredChecksTotal) {
            problems += "required checks ${evidence.requiredChecksPassed}/${evidence.requiredChecksTotal} not all passed"
        }
        if (evidence.debugApkBytes > evidence.debugApkBudgetBytes) {
            problems += "debug APK ${evidence.debugApkBytes} bytes exceeds budget ${evidence.debugApkBudgetBytes}"
        }
    }

    // ---------------------------------------------------------------- four-week dogfooding and independent veto

    /** One dogfooding week; [sessionMinutes] holds the duration of every session in that week. */
    data class WeeklyUsage(val weekIndex: Int, val sessionMinutes: FrozenList<Double>) {
        constructor(weekIndex: Int, sessionMinutes: List<Double>) : this(weekIndex, FrozenList(sessionMinutes))

        init {
            require(weekIndex in 1..WEEKLY_REQUIRED_WEEKS) { "weekIndex must be in 1..$WEEKLY_REQUIRED_WEEKS, was $weekIndex" }
            sessionMinutes.forEachIndexed { index, value -> positive("sessionMinutes[$index]", value) }
        }
    }

    /**
     * One same-person cross-machine handover / review timing pair. [baselineMinutes] and
     * [candidateMinutes] are the same task on the old and the new path.
     */
    data class HandoverPair(val participantId: String, val baselineMinutes: Double, val candidateMinutes: Double) {
        /** Normalised participant id. */
        val normalizedParticipantId: String = identity("participantId", participantId)

        init {
            positive("baselineMinutes", baselineMinutes)
            measure("candidateMinutes", candidateMinutes)
        }
    }

    /** Safety red lines; any single occurrence is an independent veto. */
    enum class SafetyRedLine { MISDIRECTED_INPUT, UNAUTHORIZED_REMOTE_ACTION, DOUBLE_EFFECT, STUCK_KEY, CLIPBOARD_OVERWRITE, DATA_LOSS, WRONG_VERSION }

    /**
     * Safety occurrence counts. [occurrences] is an immutable snapshot. Every red line must be
     * explicitly reported; the evaluator treats an unreported line as missing evidence, never as
     * zero.
     */
    data class SafetyReport(val occurrences: FrozenMap<SafetyRedLine, Int>) {
        constructor(occurrences: Map<SafetyRedLine, Int>) : this(FrozenMap(occurrences))

        init {
            occurrences.forEach { (line, value) ->
                require(value >= 0) { "occurrences[$line] must be non-negative, was $value" }
            }
        }

        /** Immutable list of every red line with at least one occurrence, ordered by ordinal; same snapshot at every size (0/1/2/7). */
        val violatedLines: List<SafetyRedLine>
            get() = Collections.unmodifiableList(
                ArrayList(occurrences.filterValues { it > 0 }.keys.sortedBy { it.ordinal }),
            )
    }

    /**
     * Comfort acceptance for the four-week gate; an unmeasured result stays an open gap. A report
     * claiming `comfortPassed = true` without `measured = true` is contradictory and rejected.
     */
    data class ComfortReport(val comfortPassed: Boolean, val measured: Boolean) {
        init {
            require(!comfortPassed || measured) { "comfort cannot pass without being measured" }
        }
    }

    /**
     * Four-week evidence. [weeks] and [handoverPairs] are immutable snapshots; [weeks] must cover
     * four consecutive weeks. [consumerCount] is the number of distinct real consumers; below
     * [MIN_REAL_CONSUMERS] the result can never exceed PERSONAL_CANDIDATE_ONLY.
     * [secondConsumerReady] gates library-sampling evaluations.
     */
    data class WeeklyEvidence(
        val weeks: FrozenList<WeeklyUsage>,
        val handoverPairs: FrozenList<HandoverPair>,
        val safety: SafetyReport,
        val comfort: ComfortReport,
        val consumerCount: Int,
        val secondConsumerReady: Boolean,
    ) {
        constructor(weeks: List<WeeklyUsage>, handoverPairs: List<HandoverPair>, safety: SafetyReport, comfort: ComfortReport, consumerCount: Int, secondConsumerReady: Boolean) :
            this(FrozenList(weeks), FrozenList(handoverPairs), safety, comfort, consumerCount, secondConsumerReady)

        init {
            require(weeks.map { it.weekIndex }.toSet().size == weeks.size) { "weekIndex values must be unique" }
            require(consumerCount >= 0) { "consumerCount must be non-negative" }
        }
    }

    /** Independent veto result for the four-week gate. */
    enum class WeeklyStatus { PASSED, PERSONAL_CANDIDATE_ONLY, INSUFFICIENT_SAMPLES, VETOED }

    /** Four-week gate outcome; [reasons] is empty only for PASSED. */
    data class WeeklyVerdict(val status: WeeklyStatus, val reasons: FrozenList<String>) {
        constructor(status: WeeklyStatus, reasons: List<String>) : this(status, FrozenList(reasons))

        init {
            if (status == WeeklyStatus.PASSED) {
                require(reasons.isEmpty()) { "a PASSED verdict carries no reasons" }
            } else {
                require(reasons.isNotEmpty()) { "a non-PASSED verdict must explain why" }
                require(reasons.all { it.isNotBlank() }) { "reasons must not be blank" }
            }
        }
    }

    /**
     * Four-week gate. Order of precedence: an independent veto (any reported safety red line hit,
     * or measured comfort failing) wins; then consumer coverage caps the result; then every
     * missing sample, including an unreported red line or unmeasured comfort, is insufficient.
     */
    fun evaluateWeekly(evidence: WeeklyEvidence): WeeklyVerdict {
        val veto = mutableListOf<String>()
        evidence.safety.violatedLines.forEach { veto += "safety red line $it occurred ${evidence.safety.occurrences.getValue(it)} times" }
        if (evidence.comfort.measured && !evidence.comfort.comfortPassed) veto += "comfort acceptance not met"
        if (veto.isNotEmpty()) return WeeklyVerdict(WeeklyStatus.VETOED, veto)

        if (evidence.consumerCount < MIN_REAL_CONSUMERS) {
            return WeeklyVerdict(
                WeeklyStatus.PERSONAL_CANDIDATE_ONLY,
                listOf("only ${evidence.consumerCount} real consumers, needs $MIN_REAL_CONSUMERS; single-person conclusion"),
            )
        }

        val problems = mutableListOf<String>()
        SafetyRedLine.values().filter { it !in evidence.safety.occurrences }.forEach { problems += "safety red line $it not reported" }
        if (!evidence.comfort.measured) problems += "comfort acceptance not measured; wearing experience gap stays open"
        if (evidence.weeks.size < WEEKLY_REQUIRED_WEEKS) {
            problems += "${evidence.weeks.size} weeks recorded, needs $WEEKLY_REQUIRED_WEEKS consecutive weeks"
        }
        (1..WEEKLY_REQUIRED_WEEKS).forEach { index ->
            val week = evidence.weeks.firstOrNull { it.weekIndex == index }
            when {
                week == null -> problems += "week $index missing"
                week.sessionMinutes.size < WEEKLY_MIN_SESSIONS_PER_WEEK -> problems += "week $index has ${week.sessionMinutes.size} sessions, needs $WEEKLY_MIN_SESSIONS_PER_WEEK"
                week.sessionMinutes.any { it < WEEKLY_MIN_SESSION_MINUTES.toDouble() } -> problems += "week $index has a session shorter than $WEEKLY_MIN_SESSION_MINUTES minutes"
            }
        }
        if (evidence.handoverPairs.size < WEEKLY_MIN_HANDOVER_PAIRS) {
            problems += "${evidence.handoverPairs.size} handover pairs, needs $WEEKLY_MIN_HANDOVER_PAIRS"
        } else {
            val participants = evidence.handoverPairs.map { it.normalizedParticipantId }.toSet()
            if (participants.size != 1) problems += "handover pairs span ${participants.size} participants; same person required"
            val baseline = evidence.handoverPairs.fold(BigDecimal.ZERO) { acc, pair -> acc.add(dec(pair.baselineMinutes)) }
            val candidate = evidence.handoverPairs.fold(BigDecimal.ZERO) { acc, pair -> acc.add(dec(pair.candidateMinutes)) }
            if (!reducedByAtLeast(baseline, candidate, 30)) problems += "handover speed-up below 30 %"
        }
        return if (problems.isEmpty()) WeeklyVerdict(WeeklyStatus.PASSED, emptyList()) else WeeklyVerdict(WeeklyStatus.INSUFFICIENT_SAMPLES, problems)
    }

    /**
     * Library-sampling evaluation. Blocked until the second real consumer is in place; otherwise
     * it follows the four-week verdict and names the consumer count it was judged on.
     */
    fun evaluateLibrarySampling(evidence: WeeklyEvidence): ReleaseDecision {
        val weekly = evaluateWeekly(evidence)
        val consumerNote = "real consumers ${evidence.consumerCount}, needs $MIN_REAL_CONSUMERS"
        if (!evidence.secondConsumerReady) {
            return ReleaseDecision(
                ReleaseStatus.BLOCKED,
                listOf("second real consumer not in place ($consumerNote); library-sampling evaluation blocked") +
                    weekly.reasons.map { "four-week gate: $it" },
            )
        }
        val reasons = weekly.reasons.map { "four-week gate: $it" }.toMutableList()
        val status = when (weekly.status) {
            WeeklyStatus.PASSED -> ReleaseStatus.PASSED
            WeeklyStatus.PERSONAL_CANDIDATE_ONLY -> ReleaseStatus.PERSONAL_CANDIDATE_ONLY.also { reasons += consumerNote }
            WeeklyStatus.INSUFFICIENT_SAMPLES -> ReleaseStatus.INSUFFICIENT_SAMPLES
            WeeklyStatus.VETOED -> ReleaseStatus.VETOED
        }
        return ReleaseDecision(status, reasons)
    }

    // ---------------------------------------------------------------- aggregate

    /**
     * Combines KR verdicts with the four-week gate into one release decision using the worst
     * outcome. KR ids are normalised (`trim` + upper-case) before de-duplication; an unknown or
     * duplicated id is FAILED; any missing id from [REQUIRED_KR_IDS] keeps the decision at
     * INSUFFICIENT_SAMPLES at best, so PASSED requires exactly one verdict per required KR.
     */
    fun evaluateCandidate(krVerdicts: List<KrVerdict>, weekly: WeeklyVerdict): ReleaseDecision {
        val reasons = mutableListOf<String>()
        var failed = false
        var insufficient = false
        val seen = HashSet<String>()
        krVerdicts.forEach { verdict ->
            val id = verdict.kr
            if (id !in REQUIRED_KR_IDS_INTERNAL) {
                reasons += "unknown KR id ${verdict.kr}"
                failed = true
                return@forEach
            }
            if (!seen.add(id)) {
                reasons += "duplicate verdict for $id"
                failed = true
                return@forEach
            }
            when (verdict.status) {
                KrStatus.FAILED -> {
                    failed = true
                    verdict.reasons.forEach { reasons += "$id: $it" }
                }
                KrStatus.INSUFFICIENT_SAMPLES -> {
                    insufficient = true
                    verdict.reasons.forEach { reasons += "$id: $it" }
                }
                KrStatus.PASSED -> Unit
            }
        }
        REQUIRED_KR_IDS_INTERNAL.sorted().filter { it !in seen }.forEach {
            insufficient = true
            reasons += "missing verdict for $it"
        }
        when (weekly.status) {
            WeeklyStatus.PASSED -> Unit
            WeeklyStatus.VETOED -> reasons.addAll(weekly.reasons.map { "four-week gate: $it" })
            WeeklyStatus.INSUFFICIENT_SAMPLES -> {
                insufficient = true
                reasons.addAll(weekly.reasons.map { "four-week gate: $it" })
            }
            WeeklyStatus.PERSONAL_CANDIDATE_ONLY -> reasons.addAll(weekly.reasons.map { "four-week gate: $it" })
        }
        val status = when {
            weekly.status == WeeklyStatus.VETOED -> ReleaseStatus.VETOED
            failed -> ReleaseStatus.FAILED
            insufficient -> ReleaseStatus.INSUFFICIENT_SAMPLES
            weekly.status == WeeklyStatus.PERSONAL_CANDIDATE_ONLY -> ReleaseStatus.PERSONAL_CANDIDATE_ONLY
            else -> ReleaseStatus.PASSED
        }
        return ReleaseDecision(status, reasons)
    }
}
