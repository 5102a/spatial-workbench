package com.spatialworkbench.agentworkbench.telemetry

import com.spatialworkbench.agentworkbench.telemetry.FrozenList
import com.spatialworkbench.agentworkbench.telemetry.FrozenMap
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.BuildSamples
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ComfortReport
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.DeviceScript
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.DispatchCycleSample
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ExperienceItem
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.HandoverPair
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.JitterSample
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr10Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr11Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr12Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr13Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr14Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr15Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr16Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.Kr9Evidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.KrStatus
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.KrVerdict
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.LatencyComparison
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ReceiptKind
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ReceiptResult
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ReconnectReport
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.RegressionReceipt
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ReleaseStatus
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.SafetyRedLine
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.SafetyReport
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.ScenarioSamples
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.SoakRuns
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.SoakSample
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.SoakScenario
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.StreamingScenario
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.VendorAvoidance
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.WeeklyEvidence
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.WeeklyStatus
import com.spatialworkbench.agentworkbench.telemetry.Okr6ReleaseGateContract.WeeklyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Red -> Green coverage for the OKR6 offline release gate: every boundary, every fail-closed path. */
class Okr6ReleaseGateContractTest {
    private val independent = VendorAvoidance(authorVendor = "acme", reviewerVendor = "globex")

    private fun jitter(
        p95Baseline: Double = 100.0,
        p95Candidate: Double = 80.0,
        p99Baseline: Double = 100.0,
        p99Candidate: Double = 105.0,
        droppedBaseline: Double = 0.10,
        droppedCandidate: Double = 0.05,
        durationSeconds: Int = 60,
        discardedSlowFrames: Int = 0,
    ) = JitterSample(50.0, 50.0, p95Baseline, p95Candidate, p99Baseline, p99Candidate, droppedBaseline, droppedCandidate, durationSeconds, discardedSlowFrames)

    private fun kr9(vararg overrides: Pair<StreamingScenario, List<JitterSample>>) = Kr9Evidence(
        StreamingScenario.values().map { scenario ->
            ScenarioSamples(scenario, overrides.firstOrNull { it.first == scenario }?.second ?: List(3) { jitter() })
        },
    )

    private fun latency(median: Double = 85.0, p95: Double = 85.0) = LatencyComparison(100.0, 100.0, median, p95)

    private fun kr10(
        internal: LatencyComparison = latency(),
        external: LatencyComparison = latency(),
        coverage: Double = 100.0,
        switches: Int = 1,
        fallbackMs: Long = 1_000,
    ) = Kr10Evidence(internal, external, coverage, switches, fallbackMs)

    private fun kr11(
        clipboardP95: Double = 300.0,
        releaseP95: Double = 100.0,
        directions: Int = 2,
        rounds: Int = 100,
        residual: Int = 0,
        stuck: Int = 0,
        roundTripCorrect: Double = 100.0,
        shortcutCorrect: Double = 100.0,
    ) = Kr11Evidence(clipboardP95, releaseP95, roundTripCorrect, shortcutCorrect, directions, rounds, residual, stuck)

    private fun soak(memory: Long = 1_100, watts: Double = 10.5, throttles: Int = 0) =
        SoakSample(1_000, memory, 10.0, watts, 30, throttles)

    private fun kr12(
        reconnect: ReconnectReport = ReconnectReport(100, 100, 0, 2_000.0, 5_000.0, 100.0),
        vararg overrides: Pair<SoakScenario, List<SoakSample>>,
    ) = Kr12Evidence(
        reconnect,
        SoakScenario.values().map { scenario -> SoakRuns(scenario, overrides.firstOrNull { it.first == scenario }?.second ?: List(3) { soak() }) },
    )

    private fun cycle(
        minutes: Double = 74.795,
        preRegistered: Boolean = true,
        requirement: String = "req-1",
        executor: String = "worker-a",
        reviewer: String = "reviewer-b",
    ) = DispatchCycleSample(requirement, executor, reviewer, preRegistered, minutes)

    private fun kr13(
        examples: Int = 5,
        receipts: Int = 5,
        found: Int = 20,
        escaped: Int = 1,
        vendor: VendorAvoidance = independent,
        cycles: List<DispatchCycleSample> = List(5) { cycle(requirement = "req-${it + 1}") },
    ) = Kr13Evidence(5, examples, receipts, found, escaped, vendor, cycles)

    private fun kr14(
        covered: Int = 31,
        breaking: Int = 2,
        intercepted: Int = 2,
        drifts: Int = 0,
        vendor: VendorAvoidance = independent,
    ) = Kr14Evidence(31, covered, breaking, intercepted, drifts, vendor)

    private fun scriptReceipt(script: DeviceScript, result: ReceiptResult = ReceiptResult.PASSED, expired: Boolean = false) =
        RegressionReceipt("script-${script.name}", ReceiptKind.REAL_DEVICE_SCRIPT, result, expired, independent, deviceScript = script)

    private fun experienceReceipt(item: ExperienceItem, result: ReceiptResult = ReceiptResult.PASSED, expired: Boolean = false) =
        RegressionReceipt("exp-${item.name}", ReceiptKind.EXPERIENCE, result, expired, independent, experience = item)

    private fun emulatorReceipt(result: ReceiptResult = ReceiptResult.PASSED) =
        RegressionReceipt("emu-1", ReceiptKind.EMULATOR, result, false, independent)

    private fun fullReceipts(): List<RegressionReceipt> =
        DeviceScript.values().map { scriptReceipt(it) } + ExperienceItem.values().map { experienceReceipt(it) } + emulatorReceipt()

    private fun samples(vararg seconds: Double) = BuildSamples("build", seconds.toList())

    private fun kr16(
        warmCandidate: Double = 75.0,
        coldCandidate: Double = 197.76,
        flaky: Int = 1,
        total: Int = 100,
        checksPassed: Int = 4,
        apkBytes: Long = Okr6ReleaseGateContract.DEBUG_APK_MAX_BYTES,
        apkBudget: Long = Okr6ReleaseGateContract.DEBUG_APK_MAX_BYTES,
        budgetRef: String? = null,
    ) = Kr16Evidence(
        samples(100.0, 100.0, 100.0, 100.0, 100.0),
        samples(warmCandidate, warmCandidate, warmCandidate, warmCandidate, warmCandidate),
        samples(247.2, 247.2, 247.2, 247.2, 247.2),
        samples(coldCandidate, coldCandidate, coldCandidate, coldCandidate, coldCandidate),
        flaky,
        total,
        checksPassed,
        4,
        apkBytes,
        apkBudget,
        budgetRef,
    )

    private fun week(index: Int, vararg minutes: Double) = WeeklyUsage(index, if (minutes.isEmpty()) listOf(30.0, 45.0, 30.0) else minutes.toList())

    private fun pairs(count: Int = 10, baseline: Double = 100.0, candidate: Double = 70.0, participant: String = "person-a") =
        List(count) { HandoverPair(participant, baseline, candidate) }

    private fun safeReport(violated: SafetyRedLine? = null) =
        SafetyReport(SafetyRedLine.values().associateWith { if (it == violated) 1 else 0 })

    private fun weekly(
        weeks: List<WeeklyUsage> = (1..4).map { week(it) },
        handover: List<HandoverPair> = pairs(),
        safety: SafetyReport = safeReport(),
        comfort: ComfortReport = ComfortReport(comfortPassed = true, measured = true),
        consumers: Int = 2,
        secondReady: Boolean = true,
    ) = WeeklyEvidence(weeks, handover, safety, comfort, consumers, secondReady)

    private fun expectReject(block: () -> Any?) {
        try {
            block()
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // Green: the init invariant refused the illegal value.
        }
    }

    private fun expectUnsupported(block: () -> Unit) {
        try {
            block()
            fail("expected UnsupportedOperationException")
        } catch (expected: UnsupportedOperationException) {
            // Green: the exposed collection is read-only.
        }
    }

    private fun assertStatus(verdict: KrVerdict, status: KrStatus) {
        assertEquals("reasons=${verdict.reasons}", status, verdict.status)
    }

    // ---------------------------------------------------------------- KR9

    @Test
    fun kr9PassesExactlyOnEveryBoundary() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9()), KrStatus.PASSED)
    }

    @Test
    fun kr9RejectsReductionOneHairBelowTwentyPercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9(StreamingScenario.FAST_VIDEO to List(3) { jitter(p95Candidate = 80.0000001) })), KrStatus.FAILED)
    }

    @Test
    fun kr9RejectsDroppedFrameReductionBelowFiftyPercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9(StreamingScenario.STATIC_MULTI_WINDOW to List(3) { jitter(droppedCandidate = 0.0500000001) })), KrStatus.FAILED)
    }

    @Test
    fun kr9RejectsP99RegressionAboveFivePercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9(StreamingScenario.CONTINUOUS_INTERACTION to List(3) { jitter(p99Candidate = 105.0000001) })), KrStatus.FAILED)
    }

    @Test
    fun kr9RejectsDiscardedSlowFrames() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9(StreamingScenario.FAST_VIDEO to List(3) { jitter(discardedSlowFrames = 1) })), KrStatus.FAILED)
    }

    @Test
    fun kr9MarksTwoRoundsPerScenarioInsufficientNotPassed() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr9(kr9(StreamingScenario.FAST_VIDEO to List(2) { jitter() })), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr9FailsClosedOnZeroBaselineInsteadOfDividingByZero() {
        expectReject { jitter(p95Baseline = 0.0, p95Candidate = 0.0) }
    }

    @Test
    fun kr9ReportsADetectedFailureEvenWhenAnotherScenarioIsShort() {
        val verdict = Okr6ReleaseGateContract.evaluateKr9(
            Kr9Evidence(
                listOf(
                    ScenarioSamples(StreamingScenario.STATIC_MULTI_WINDOW, List(2) { jitter() }),
                    ScenarioSamples(StreamingScenario.FAST_VIDEO, List(3) { jitter(discardedSlowFrames = 1) }),
                    ScenarioSamples(StreamingScenario.CONTINUOUS_INTERACTION, List(3) { jitter() }),
                ),
            ),
        )
        assertEquals(KrStatus.FAILED, verdict.status)
        assertTrue(verdict.reasons.any { it.contains("discarded 1 slow frames") })
        assertTrue(verdict.reasons.any { it.contains("has 2 samples") })
    }

    @Test
    fun kr9RejectsShortRoundsNaNPercentileOrderAndCopyBypass() {
        expectReject { jitter(durationSeconds = 59) }
        expectReject { jitter(p95Candidate = Double.NaN) }
        expectReject { jitter(p95Candidate = Double.POSITIVE_INFINITY) }
        expectReject { jitter(p99Candidate = -1.0) }
        expectReject { jitter(p99Baseline = 99.0) }
        expectReject { jitter(p95Candidate = 40.0) }
        expectReject { jitter(droppedCandidate = 1.2) }
        expectReject { jitter(droppedBaseline = 0.0) }
        expectReject { jitter().copy(discardedSlowFrames = -1) }
        expectReject { jitter().copy(p95JitterCandidateMs = Double.NaN) }
        expectReject { Kr9Evidence(emptyList()) }
        expectReject { Kr9Evidence(listOf(ScenarioSamples(StreamingScenario.FAST_VIDEO, emptyList()))) }
    }

    // ---------------------------------------------------------------- KR10

    @Test
    fun kr10PassesExactlyOnBoundaryAndFallbackLimit() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10()), KrStatus.PASSED)
    }

    @Test
    fun kr10RejectsMedianOrP95BelowFifteenPercentOnEitherCamera() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(internal = latency(median = 85.0000001, p95 = 85.0000001))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(external = latency(p95 = 85.0000001))), KrStatus.FAILED)
    }

    @Test
    fun kr10RequiresFullHardwareDecodeCoverage() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(coverage = 99.9999)), KrStatus.FAILED)
    }

    @Test
    fun kr10RequiresSingleHevcFallbackWithinOneSecond() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(fallbackMs = 1_001)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(switches = 0)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr10(kr10(switches = 2)), KrStatus.FAILED)
    }

    @Test
    fun kr10RejectsNaNOverCoverageAndCopyBypass() {
        expectReject { latency(median = Double.NaN) }
        expectReject { latency(p95 = Double.NEGATIVE_INFINITY) }
        expectReject { latency(median = 101.0) }
        expectReject { kr10(coverage = 100.0001) }
        expectReject { kr10(coverage = -0.1) }
        expectReject { kr10().copy(hevcFallbackSwitches = -1) }
        expectReject { kr10().copy(internalLatency = latency(median = -85.0)) }
    }

    // ---------------------------------------------------------------- KR11

    @Test
    fun kr11PassesExactlyOnEveryBoundary() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11()), KrStatus.PASSED)
    }

    @Test
    fun kr11RejectsClipboardAndReleaseOneHairOverLimit() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(clipboardP95 = 300.0000001)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(releaseP95 = 100.0000001)), KrStatus.FAILED)
    }

    @Test
    fun kr11RequiresFullCorrectnessZeroResidueAndZeroStuckKeys() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(roundTripCorrect = 99.9999)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(shortcutCorrect = 99.9999)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(residual = 1)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(stuck = 1)), KrStatus.FAILED)
    }

    @Test
    fun kr11MarksShortFaultRoundsOrMissingDirectionInsufficient() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(rounds = 99)), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11(directions = 1)), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr11RejectsNaNOverRateAndCopyBypass() {
        expectReject { kr11(clipboardP95 = Double.NaN) }
        expectReject { kr11(releaseP95 = -1.0) }
        expectReject { kr11(roundTripCorrect = 100.1) }
        expectReject { kr11(directions = 3) }
        expectReject { kr11().copy(stuckKeys = -1) }
        expectReject { kr11().copy(residualClipboardSessions = -1) }
    }

    @Test
    fun kr11ValidatesRawPercentBeforeDivisionSoMinValueCannotUnderflowToNegativeZero() {
        expectReject { kr11(roundTripCorrect = -Double.MIN_VALUE) }
        expectReject { kr11(shortcutCorrect = -Double.MIN_VALUE) }
        expectReject { kr11().copy(clipboardRoundTripCorrectPercent = -Double.MIN_VALUE) }
        expectReject { kr11().copy(shortcutCorrectPercent = -Double.MIN_VALUE) }
        expectReject { kr11(roundTripCorrect = Double.POSITIVE_INFINITY) }
        expectReject { kr11(shortcutCorrect = Double.NaN) }
        val positiveZero = Kr11Evidence(300.0, 100.0, 0.0, 0.0, 2, 100, 0, 0)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(positiveZero), KrStatus.FAILED)
        val negativeZero = Kr11Evidence(300.0, 100.0, -0.0, -0.0, 2, 100, 0, 0)
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(negativeZero), KrStatus.FAILED)
        assertEquals(Okr6ReleaseGateContract.evaluateKr11(positiveZero), Okr6ReleaseGateContract.evaluateKr11(negativeZero))
        assertTrue(Okr6ReleaseGateContract.evaluateKr11(negativeZero).reasons.none { it.contains("-0.0") })
        assertStatus(Okr6ReleaseGateContract.evaluateKr11(kr11()), KrStatus.PASSED)
    }

    @Test
    fun kr11StoresZeroRatesAsPositiveZeroBitsEvenAfterNormalisationAndCopy() {
        val fromNegativeZero = Kr11Evidence(-0.0, -0.0, -0.0, -0.0, 2, 100, 0, 0)
        assertEquals(0L, fromNegativeZero.clipboardRoundTripCorrectPercent.toRawBits())
        assertEquals(0L, fromNegativeZero.shortcutCorrectPercent.toRawBits())
        assertEquals(0L, fromNegativeZero.clipboardP95Ms.toRawBits())
        assertEquals(0L, fromNegativeZero.focusLossReleaseP95Ms.toRawBits())

        val copied = kr11().copy(
            clipboardRoundTripCorrectPercent = -0.0,
            shortcutCorrectPercent = -0.0,
        )
        assertEquals(0L, copied.clipboardRoundTripCorrectPercent.toRawBits())
        assertEquals(0L, copied.shortcutCorrectPercent.toRawBits())

        val positive = Kr11Evidence(0.0, 0.0, 0.0, 0.0, 2, 100, 0, 0)
        assertEquals(positive, fromNegativeZero.copy(clipboardP95Ms = 0.0, focusLossReleaseP95Ms = 0.0, clipboardDirectionsCovered = 2, faultRounds = 100, residualClipboardSessions = 0, stuckKeys = 0))
        assertEquals(positive.hashCode(), fromNegativeZero.hashCode())
        assertEquals(Kr11Evidence(300.0, 100.0, 0.0, 0.0, 2, 100, 0, 0), Kr11Evidence(300.0, 100.0, -0.0, -0.0, 2, 100, 0, 0))
    }

    // ---------------------------------------------------------------- KR12

    @Test
    fun kr12PassesExactlyOnEveryBoundary() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12()), KrStatus.PASSED)
    }

    @Test
    fun kr12RequiresFullBackoffComplianceAndZeroResidualSessions() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(100, 99, 0, 2_000.0, 5_000.0, 100.0))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(100, 100, 1, 2_000.0, 5_000.0, 100.0))), KrStatus.FAILED)
    }

    @Test
    fun kr12RejectsRecoveryAndCancelOneHairOverLimit() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(100, 100, 0, 2_000.0000001, 5_000.0, 100.0))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(100, 100, 0, 2_000.0, 5_000.0000001, 100.0))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(100, 100, 0, 2_000.0, 5_000.0, 100.0000001))), KrStatus.FAILED)
    }

    @Test
    fun kr12RejectsSoakGrowthOverCapsAndUnexplainedThrottle() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.AGENT to List(3) { soak(memory = 1_101) }))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.VOICE to List(3) { soak(watts = 10.5000001) }))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.IDLE to List(3) { soak(throttles = 1) }))), KrStatus.FAILED)
    }

    @Test
    fun kr12ComparesMemoryExactlyAboveTwoToTheFiftyThree() {
        val baseline = 10_000_000_000_000_000L
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.IDLE to List(3) { SoakSample(baseline, 11_000_000_000_000_000L, 10.0, 10.5, 30, 0) }))), KrStatus.PASSED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.IDLE to List(3) { SoakSample(baseline, 11_000_000_000_000_001L, 10.0, 10.5, 30, 0) }))), KrStatus.FAILED)
    }

    @Test
    fun kr12MarksShortFaultRoundsOrSoakRunsInsufficient() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(reconnect = ReconnectReport(99, 99, 0, 2_000.0, 5_000.0, 100.0))), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(kr12(overrides = arrayOf(SoakScenario.STREAMING to List(2) { soak() }))), KrStatus.INSUFFICIENT_SAMPLES)
        val missing = Kr12Evidence(ReconnectReport(100, 100, 0, 2_000.0, 5_000.0, 100.0), listOf(SoakRuns(SoakScenario.IDLE, List(3) { soak() })))
        assertStatus(Okr6ReleaseGateContract.evaluateKr12(missing), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr12ReportsADetectedFailureEvenWhenSamplesAreShort() {
        val verdict = Okr6ReleaseGateContract.evaluateKr12(
            kr12(reconnect = ReconnectReport(99, 99, 0, 2_000.0, 5_000.0, 100.0), SoakScenario.STREAMING to List(3) { soak(throttles = 2) }),
        )
        assertEquals(KrStatus.FAILED, verdict.status)
        assertTrue(verdict.reasons.any { it.contains("unexplained thermal throttles") })
        assertTrue(verdict.reasons.any { it.contains("fault rounds 99") })
    }

    @Test
    fun kr12RejectsShortenedSoakNaNAndCopyBypass() {
        expectReject { soak().copy(durationMinutes = 29) }
        expectReject { soak(watts = Double.NaN) }
        expectReject { soak(memory = -1) }
        expectReject { SoakSample(0, 0, 10.0, 10.0, 30, 0) }
        expectReject { ReconnectReport(100, 101, 0, 2_000.0, 5_000.0, 100.0) }
        expectReject { ReconnectReport(100, 100, 0, Double.NEGATIVE_INFINITY, 5_000.0, 100.0) }
        expectReject { ReconnectReport(100, 100, 0, 3_000.0, 2_000.0, 100.0) }
        expectReject { kr12().copy(soakScenarios = FrozenList(emptyList())) }
    }

    // ---------------------------------------------------------------- KR13-KR15

    @Test
    fun kr13PassesExactlyOnEscapeAndDispatchBoundaries() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13()), KrStatus.PASSED)
    }

    @Test
    fun kr13RejectsAuthorVendorReviewingItself() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(vendor = VendorAvoidance("acme", "ACME "))), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(vendor = VendorAvoidance("acme", "acme"))), KrStatus.FAILED)
    }

    @Test
    fun identityFieldsRejectControlAndInvisibleCharactersBeforeTrim() {
        val forbidden = listOf("\t", "\n", "\r", "\u001F", "\u0000", "\u200B", "\u0301", "\u2800", "\u3164", "\u115F", "\u1160", "\uFFA0", "\u3000")
        forbidden.forEach { bad ->
            listOf("acme$bad", "a${bad}cme", "${bad}acme").forEach { variant ->
                expectReject { VendorAvoidance(variant, "globex") }
                expectReject { VendorAvoidance("acme", variant) }
                expectReject { cycle(requirement = variant) }
                expectReject { cycle(executor = variant) }
                expectReject { cycle(reviewer = variant) }
                expectReject { emulatorReceipt().copy(itemId = variant) }
                expectReject { BuildSamples(variant, listOf(1.0)) }
                expectReject { HandoverPair(variant, 100.0, 70.0) }
                expectReject { kr16(apkBudget = 62_000_000L, budgetRef = variant) }
            }
        }
        listOf(
            "\t", "\n", "\r", "\u001F", "\u0000",
            "\u3164", "\u2800", "\u115F", "\u1160", "\uFFA0",
        ).forEach { bad ->
            listOf(bad, "kr9$bad", "k${bad}r9", "${bad}kr9").forEach { variant ->
                expectReject { KrVerdict(variant, KrStatus.PASSED, emptyList()) }
                expectReject { KrVerdict("kr9", KrStatus.PASSED, emptyList()).copy(rawKr = variant) }
                expectReject { KrVerdict("kr9", KrStatus.FAILED, listOf("reason")).copy(rawKr = variant) }
            }
        }
        assertTrue(VendorAvoidance("  acme  ", "globex").normalizedAuthor == "acme")
    }

    @Test
    fun krVerdictRejectsEveryU2060ToU206FAndUnassignedCodePoint() {
        val forbidden = (0x2060..0x206F).map { it.toChar() } +
            listOf('\u0378', '\u0379', '\uFDD0', '\uFFFE', '\uFFFF')
        forbidden.forEach { bad ->
            listOf("kr9$bad", "k${bad}r9", "${bad}kr9").forEach { variant ->
                expectReject { KrVerdict(variant, KrStatus.PASSED, emptyList()) }
                expectReject { KrVerdict("kr9", KrStatus.PASSED, emptyList()).copy(rawKr = variant) }
                expectReject { KrVerdict("kr9", KrStatus.FAILED, listOf("reason")).copy(rawKr = variant) }
            }
        }
        // Legal ASCII and ordinary CJK prose still pass the character screen: CJK is refused only
        // by the ASCII identifier / placeholder rules, never as a forbidden invisible character.
        val legal = KrVerdict(" KR9 ", KrStatus.FAILED, listOf("原因是 抖动 超标"))
        assertEquals("KR9", legal.kr)
        expectReject { VendorAvoidance("acme", "未知") }
        assertEquals("acme", VendorAvoidance(" acme ", "globex").normalizedAuthor)
    }

    @Test
    fun vendorAvoidanceNormalisesUnicodeAndRejectsPlaceholders() {
        expectReject { VendorAvoidance("zhipu\u200B", "zhipu") }
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(vendor = VendorAvoidance("ｚｈｉｐｕ", "zhipu"))), KrStatus.FAILED)
        val placeholders = listOf(
            "unknown", "n/a", "na", "none", "null", "nil", "undefined", "tbd", "todo",
            "anonymous", "placeholder", "-", "--", "?", "??", "...", "n / a", "n.a.",
            "未知", "暂无", "无", "待定", "未填写", " Unknown ", "\u200Btbd",
        )
        placeholders.forEach { placeholder ->
            expectReject { VendorAvoidance("acme", placeholder) }
            expectReject { VendorAvoidance(placeholder, "globex") }
        }
        listOf("\u2800", "\u3164", "acme\u034F", "acme\u3164", "acme\u0000", "acme\u0301", "\u0430cme").forEach { homoglyph ->
            expectReject { VendorAvoidance("acme", homoglyph) }
            expectReject { VendorAvoidance(homoglyph, "globex") }
        }
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(vendor = VendorAvoidance("ｚｈｉｐｕ", "globex"))), KrStatus.PASSED)
    }

    @Test
    fun kr13RequiresDistinctRequirementIdsAndStrictExecutorReviewerIdentities() {
        expectReject { kr13(cycles = List(5) { cycle(requirement = "req-dup") }) }
        expectReject { kr13(cycles = listOf(cycle(requirement = "req-1"), cycle(requirement = " REQ-1 "))) }
        expectReject { cycle(requirement = "unknown") }
        expectReject { cycle(requirement = "n/a") }
        expectReject { cycle(executor = "worker-a", reviewer = "worker-a\u034F") }
        expectReject { cycle(executor = "worker-a\u034F") }
        expectReject { cycle(reviewer = "n/a") }
        expectReject { cycle(requirement = "\u2800") }
    }

    @Test
    fun kr13RejectsMissingExamplesReceiptsAndEscapeRateOverFivePercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(examples = 4)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(receipts = 4)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(found = 19, escaped = 1)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(found = 20, escaped = 0)), KrStatus.PASSED)
    }

    @Test
    fun kr13MarksNoRequirementsOrZeroDefectDenominatorInsufficient() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13().copy(p0Requirements = 0, withExecutablePositiveAndNegativeCases = 0, withReverificationReceipts = 0)), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(found = 0, escaped = 0)), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr13RequiresDispatchCycleReductionBelowFrozenBaseline() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(cycles = List(5) { cycle(74.795, requirement = "req-${it + 1}") })), KrStatus.PASSED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(cycles = List(5) { cycle(74.7951, requirement = "req-${it + 1}") })), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(cycles = List(5) { cycle(106.85, requirement = "req-${it + 1}") })), KrStatus.FAILED)
    }

    @Test
    fun kr13MarksShortOrUnregisteredDispatchSamplesInsufficientAndRejectsSelfAcceptance() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(cycles = List(4) { cycle(requirement = "req-${it + 1}") })), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13(cycles = emptyList())), KrStatus.INSUFFICIENT_SAMPLES)
        expectReject { cycle(preRegistered = false) }
        expectReject { cycle(reviewer = "worker-a") }
        expectReject { cycle(minutes = 0.0) }
        expectReject { cycle(minutes = Double.NaN) }
    }

    @Test
    fun kr13RejectsBlankVendorsAndCopyBypass() {
        expectReject { VendorAvoidance("acme", "  ") }
        expectReject { VendorAvoidance("", "globex") }
        expectReject { VendorAvoidance("acme", "\u200B") }
        expectReject { kr13().copy(escapedP0Defects = 21) }
        expectReject { kr13(found = 0, escaped = 0).copy(escapedP0Defects = 1) }
        expectReject { kr13().copy(withReverificationReceipts = 6) }
    }

    @Test
    fun kr14RequiresFullCoverageInterceptionAndZeroDrift() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14()), KrStatus.PASSED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14(covered = 30)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14(intercepted = 1)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14(drifts = 1)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14(vendor = VendorAvoidance("acme", "acme"))), KrStatus.FAILED)
    }

    @Test
    fun kr14MarksZeroBreakingChangesInsufficientNotPassed() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr14(kr14(breaking = 0, intercepted = 0)), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr14RejectsBelowThirtyOneCapabilitiesAndCopyBypass() {
        expectReject { Kr14Evidence(30, 30, 0, 0, 0, independent) }
        expectReject { kr14().copy(coveredCapabilities = 32) }
        expectReject { kr14().copy(unexplainedVersionDrifts = -1) }
    }

    @Test
    fun kr15PassesOnlyWithAllSixScriptsFourExperiencesAndAnEmulatorReceipt() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts())), KrStatus.PASSED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().dropLast(1))), KrStatus.FAILED)
        assertStatus(
            Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().map { if (it.kind == ReceiptKind.EMULATOR) emulatorReceipt(ReceiptResult.FAILED) else it })),
            KrStatus.FAILED,
        )
    }

    @Test
    fun kr15RejectsASingleEmulatorReceiptOrAnyMissingScript() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(listOf(emulatorReceipt()))), KrStatus.FAILED)
        assertStatus(
            Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().filterNot { it.deviceScript == DeviceScript.SCRIPT_04 })),
            KrStatus.FAILED,
        )
        assertStatus(
            Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().filterNot { it.experience == ExperienceItem.BINOCULAR_COMFORT })),
            KrStatus.FAILED,
        )
    }

    @Test
    fun kr15RejectsExpiredFailedOrSelfReviewedReceipts() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().map { if (it.deviceScript == DeviceScript.SCRIPT_01) scriptReceipt(DeviceScript.SCRIPT_01, expired = true) else it })), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().map { if (it.experience == ExperienceItem.THERMAL) experienceReceipt(ExperienceItem.THERMAL, ReceiptResult.NOT_RUN) else it })), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().map { if (it.kind == ReceiptKind.EMULATOR) it.copy(result = ReceiptResult.FAILED) else it })), KrStatus.FAILED)
        assertStatus(
            Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts().map { if (it.deviceScript == DeviceScript.SCRIPT_02) it.copy(vendor = VendorAvoidance("acme", "acme")) else it })),
            KrStatus.FAILED,
        )
    }

    @Test
    fun kr15MarksNoReceiptsInsufficientAndRejectsDuplicatesAfterTrim() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(emptyList())), KrStatus.INSUFFICIENT_SAMPLES)
        expectReject { Kr15Evidence(listOf(emulatorReceipt(), emulatorReceipt().copy(itemId = " emu-1 "))) }
        expectReject { Kr15Evidence(listOf(emulatorReceipt(), emulatorReceipt().copy(itemId = "emu-1\u200B"))) }
        expectReject { emulatorReceipt().copy(itemId = "emu\u034F-1") }
        expectReject { emulatorReceipt().copy(itemId = "\u0435mu-1") }
        expectReject { emulatorReceipt().copy(itemId = "unknown") }
        expectReject { emulatorReceipt().copy(itemId = "待定") }
        expectReject { RegressionReceipt(" ", ReceiptKind.EMULATOR, ReceiptResult.PASSED, false, independent) }
        expectReject { RegressionReceipt("x", ReceiptKind.REAL_DEVICE_SCRIPT, ReceiptResult.PASSED, false, independent) }
        expectReject { RegressionReceipt("x", ReceiptKind.EXPERIENCE, ReceiptResult.PASSED, false, independent) }
        expectReject { RegressionReceipt("x", ReceiptKind.EMULATOR, ReceiptResult.PASSED, false, independent, deviceScript = DeviceScript.SCRIPT_01) }
    }

    // ---------------------------------------------------------------- KR16

    @Test
    fun kr16PassesExactlyOnEveryBoundary() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16()), KrStatus.PASSED)
    }

    @Test
    fun kr16RejectsWarmReductionBelowTwentyFivePercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(warmCandidate = 75.0000001)), KrStatus.FAILED)
    }

    @Test
    fun kr16RejectsColdReductionBelowTwentyPercentAgainstFrozenBaseline() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(coldCandidate = 197.7600001)), KrStatus.FAILED)
    }

    @Test
    fun kr16NeverRelaxesTheFrozenColdBaseline() {
        val relaxed = kr16().copy(coldCiBaseline = samples(1000.0, 1000.0, 1000.0, 1000.0, 1000.0), coldCiCandidate = samples(700.0, 700.0, 700.0, 700.0, 700.0))
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(relaxed), KrStatus.FAILED)
        val tightened = kr16().copy(coldCiBaseline = samples(200.0, 200.0, 200.0, 200.0, 200.0))
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(tightened), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(tightened.copy(coldCiCandidate = samples(160.0, 160.0, 160.0, 160.0, 160.0))), KrStatus.PASSED)
    }

    @Test
    fun kr16RejectsInstabilityAtTwoPercent() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(flaky = 2)), KrStatus.FAILED)
    }

    @Test
    fun kr16RejectsApkOneByteOverBudgetAndHonoursOnlyApprovedBudgets() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(apkBytes = 61_645_138L)), KrStatus.FAILED)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(apkBytes = 62_000_000L, apkBudget = 62_000_000L, budgetRef = "budget-approval-7")), KrStatus.PASSED)
        expectReject { kr16(apkBudget = 62_000_000L) }
        expectReject { kr16(apkBudget = 62_000_000L, budgetRef = "  ") }
        listOf("\u200B", "unknown", "n/a", "待定", "todo", "placeholder", "a", "-").forEach { forged ->
            expectReject { kr16(apkBudget = 62_000_000L, budgetRef = forged) }
        }
        expectReject { kr16().copy(debugApkBudgetBytes = 61_645_138L) }
    }

    @Test
    fun kr16RejectsMissingRequiredChecks() {
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(checksPassed = 3)), KrStatus.FAILED)
    }

    @Test
    fun kr16ReportsColdOrWarmFailureEvenWhenTheOtherSideIsShort() {
        val coldFailedWarmShort = kr16(coldCandidate = 197.7600001).copy(warmBuildCandidate = samples(75.0, 75.0))
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(coldFailedWarmShort), KrStatus.FAILED)
        val warmFailedColdShort = kr16(warmCandidate = 75.0000001).copy(coldCiCandidate = samples(197.76, 197.76))
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(warmFailedColdShort), KrStatus.FAILED)
    }

    @Test
    fun kr16MarksShortSampleSetsAndSmallInstabilityDenominatorsInsufficient() {
        val evidence = kr16().copy(warmBuildCandidate = samples(75.0, 75.0, 75.0, 75.0))
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(evidence), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16().copy(coldCiCandidate = BuildSamples("cold", emptyList()))), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(total = 99, flaky = 0)), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(total = 1, flaky = 0)), KrStatus.INSUFFICIENT_SAMPLES)
        assertStatus(Okr6ReleaseGateContract.evaluateKr16(kr16(total = 0, flaky = 0)), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun kr16RejectsNaNNegativeAndCopyBypass() {
        expectReject { samples(100.0, Double.NaN) }
        expectReject { samples(-1.0) }
        expectReject { samples(0.0) }
        expectReject { samples(100.0, Double.POSITIVE_INFINITY) }
        expectReject { kr16().copy(debugApkBytes = -1) }
        expectReject { kr16().copy(debugApkBudgetBytes = 0) }
        expectReject { kr16().copy(flakyRuns = 101) }
        expectReject { kr16().copy(requiredChecksTotal = 0, requiredChecksPassed = 0) }
        expectReject { BuildSamples(" ", listOf(1.0)) }
    }

    // ---------------------------------------------------------------- four-week gate and veto

    @Test
    fun weeklyPassesWithFourWeeksThreeSessionsAndThirtyPercentSpeedUp() {
        assertEquals(WeeklyStatus.PASSED, Okr6ReleaseGateContract.evaluateWeekly(weekly()).status)
    }

    @Test
    fun weeklyMarksThreeWeeksShortSessionsOrNinePairsInsufficient() {
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(weeks = (1..3).map { week(it) })).status)
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(weeks = (1..4).map { week(it, 30.0, 29.9999, 30.0) })).status)
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(weeks = (1..4).map { week(it, 30.0, 30.0) })).status)
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(weeks = emptyList())).status)
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(handover = emptyList())).status)
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(handover = pairs(count = 9))).status)
    }

    @Test
    fun weeklyRejectsSpeedUpBelowThirtyPercentOrMixedParticipants() {
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(handover = pairs(candidate = 70.0000001))).status)
        assertEquals(
            WeeklyStatus.INSUFFICIENT_SAMPLES,
            Okr6ReleaseGateContract.evaluateWeekly(weekly(handover = pairs(participant = "person-b").take(5) + pairs(participant = "person-c").take(5))).status,
        )
        val samePersonSpelledDifferently = pairs(participant = "person-b").take(5) + pairs(participant = " person-b ").take(5)
        assertEquals(WeeklyStatus.PASSED, Okr6ReleaseGateContract.evaluateWeekly(weekly(handover = samePersonSpelledDifferently)).status)
    }

    @Test
    fun weeklyVetoesEachSafetyRedLineWithOneVote() {
        SafetyRedLine.values().forEach { line ->
            val verdict = Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = safeReport(line)))
            assertEquals("$line", WeeklyStatus.VETOED, verdict.status)
            assertTrue(verdict.reasons.single().contains(line.name))
        }
    }

    @Test
    fun weeklyVetoesEvenWhenOtherRedLinesAreUnreported() {
        val partial = SafetyReport(mapOf(SafetyRedLine.CLIPBOARD_OVERWRITE to 1))
        assertEquals(WeeklyStatus.VETOED, Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = partial)).status)
        assertEquals(WeeklyStatus.VETOED, Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = partial, comfort = ComfortReport(false, false))).status)
    }

    @Test
    fun weeklyTreatsUnreportedRedLinesAsMissingNotZero() {
        val empty = Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = SafetyReport(emptyMap())))
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, empty.status)
        assertEquals(SafetyRedLine.values().size, empty.reasons.count { it.contains("not reported") })
        val oneMissing = safeReport().let { SafetyReport(it.occurrences.filterKeys { key -> key != SafetyRedLine.WRONG_VERSION }) }
        val verdict = Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = oneMissing))
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, verdict.status)
        assertTrue(verdict.reasons.single().contains("WRONG_VERSION"))
    }

    @Test
    fun weeklyKeepsUnmeasuredComfortAsAnOpenGap() {
        assertEquals(WeeklyStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateWeekly(weekly(comfort = ComfortReport(false, false))).status)
        assertEquals(WeeklyStatus.VETOED, Okr6ReleaseGateContract.evaluateWeekly(weekly(comfort = ComfortReport(false, true))).status)
        expectReject { ComfortReport(comfortPassed = true, measured = false) }
    }

    @Test
    fun weeklyCapsSingleConsumerAtPersonalCandidateOnlyEvenWithFullUsage() {
        assertEquals(WeeklyStatus.PERSONAL_CANDIDATE_ONLY, Okr6ReleaseGateContract.evaluateWeekly(weekly(consumers = 1)).status)
        assertEquals(WeeklyStatus.PERSONAL_CANDIDATE_ONLY, Okr6ReleaseGateContract.evaluateWeekly(weekly(consumers = 0)).status)
    }

    @Test
    fun librarySamplingIsBlockedWithConsumerCountUntilSecondConsumerReady() {
        val blocked = Okr6ReleaseGateContract.evaluateLibrarySampling(weekly(secondReady = false))
        assertEquals(ReleaseStatus.BLOCKED, blocked.status)
        assertTrue(blocked.reasons.first().contains("real consumers 2, needs 2"))
        assertEquals(ReleaseStatus.PASSED, Okr6ReleaseGateContract.evaluateLibrarySampling(weekly()).status)
        val short = Okr6ReleaseGateContract.evaluateLibrarySampling(weekly(weeks = (1..2).map { week(it) }))
        assertEquals(ReleaseStatus.INSUFFICIENT_SAMPLES, short.status)
        assertTrue(short.reasons.any { it.contains("2 weeks recorded") })
        val single = Okr6ReleaseGateContract.evaluateLibrarySampling(weekly(consumers = 1))
        assertEquals(ReleaseStatus.PERSONAL_CANDIDATE_ONLY, single.status)
        assertTrue(single.reasons.any { it.contains("real consumers 1") })
    }

    @Test
    fun weeklyRejectsNaNWeeksAndCopyBypass() {
        expectReject { week(1, Double.NaN) }
        expectReject { week(5) }
        expectReject { week(0) }
        expectReject { HandoverPair("person-a", -1.0, 1.0) }
        expectReject { HandoverPair("person-a", 0.0, 1.0) }
        expectReject { HandoverPair(" ", 1.0, 1.0) }
        expectReject { HandoverPair("\u200B", 1.0, 1.0) }
        expectReject { SafetyReport(mapOf(SafetyRedLine.STUCK_KEY to -1)) }
        expectReject { weekly().copy(consumerCount = -1) }
        expectReject { weekly().copy(weeks = FrozenList(listOf(week(1), week(1)))) }
        expectReject { Okr6ReleaseGateContract.WeeklyVerdict(WeeklyStatus.PASSED, listOf("stray")) }
    }

    // ---------------------------------------------------------------- defensive collection copies

    @Test
    fun collectionFieldsAreSnapshotsThatExternalMutationCannotPierce() {
        val mutableSamples = mutableListOf(jitter(), jitter(), jitter())
        val group = ScenarioSamples(StreamingScenario.FAST_VIDEO, mutableSamples)
        mutableSamples.clear()
        mutableSamples.add(jitter(discardedSlowFrames = 9))
        assertEquals(3, group.samples.size)
        assertTrue(group.samples.none { it.discardedSlowFrames != 0 })
        assertEquals(3, group.copy(scenario = StreamingScenario.CONTINUOUS_INTERACTION).samples.size)

        val mutableOccurrences = mutableMapOf<SafetyRedLine, Int>()
        SafetyRedLine.values().forEach { mutableOccurrences[it] = 0 }
        val report = SafetyReport(mutableOccurrences)
        mutableOccurrences[SafetyRedLine.DATA_LOSS] = 5
        mutableOccurrences.clear()
        assertTrue(report.occurrences.values.all { it == 0 })
        assertEquals(SafetyRedLine.values().size, report.occurrences.size)
        assertTrue(report.copy().violatedLines.isEmpty())

        val mutableWeeks = mutableListOf(week(1), week(2), week(3), week(4))
        val evidence = weekly(weeks = mutableWeeks)
        mutableWeeks.clear()
        assertEquals(4, evidence.weeks.size)
        assertEquals(WeeklyStatus.PASSED, Okr6ReleaseGateContract.evaluateWeekly(evidence).status)

        val mutableSeconds = mutableListOf(75.0, 75.0, 75.0, 75.0, 75.0)
        val build = kr16().copy(warmBuildCandidate = BuildSamples("warm", mutableSeconds))
        mutableSeconds[0] = 1.0
        mutableSeconds.clear()
        assertEquals(5, build.warmBuildCandidate.seconds.size)
        assertTrue(build.warmBuildCandidate.seconds.all { it == 75.0 })

        val mutableCycles = mutableListOf(cycle(requirement = "req-1"), cycle(requirement = "req-2"))
        val kr13 = Kr13Evidence(5, 5, 5, 20, 1, independent, mutableCycles)
        mutableCycles.clear()
        assertEquals(2, kr13.dispatchCycles.size)
        assertStatus(Okr6ReleaseGateContract.evaluateKr13(kr13), KrStatus.INSUFFICIENT_SAMPLES)
    }

    @Test
    fun safetyViolatedLinesAreUnmodifiableAtEverySize() {
        fun reportWithSignedViolations(count: Int): SafetyReport {
            val violated = SafetyRedLine.values().take(count).toSet()
            return SafetyReport(SafetyRedLine.values().associateWith { if (it in violated) 1 else 0 })
        }
        listOf(0, 1, 2, 7).forEach { count ->
            val lines = reportWithSignedViolations(count).violatedLines
            assertEquals(count, lines.size)
            val javaList: java.util.List<SafetyRedLine> = javaListOf(lines)
            expectUnsupported { javaList.set(0, SafetyRedLine.DATA_LOSS) }
            expectUnsupported { javaList.add(SafetyRedLine.DATA_LOSS) }
            expectUnsupported { removeAtViaJavaList(javaList, 0) }
            expectUnsupported { javaList.clear() }
            expectUnsupported { javaList.replaceAll { it } }
            expectUnsupported { removeIfViaJavaList(javaList, matches = true) }
            expectUnsupported { removeIfViaJavaList(javaList, matches = false) }
            expectUnsupported { javaList.sort(java.util.Comparator.naturalOrder<SafetyRedLine>()) }
            if (count > 0) {
                expectUnsupported { javaList.listIterator().let { it.next(); it.set(SafetyRedLine.DATA_LOSS) } }
                expectUnsupported { javaList.iterator().let { it.next(); it.remove() } }
            }
        }
        assertEquals(listOf(SafetyRedLine.values()[0], SafetyRedLine.values()[1]), reportWithSignedViolations(2).violatedLines)
        assertEquals(SafetyRedLine.values().toList(), reportWithSignedViolations(7).violatedLines)
    }

    @Test
    fun frozenListAndMapRejectEveryDefaultMutationMethod() {
        listOf(0, 1, 2, 7).forEach { count ->
            val list = FrozenList((0 until count).map { "item-$it" })
            val javaList: java.util.List<String> = javaListOf(list)
            expectUnsupported { javaList.add("z") }
            expectUnsupported { javaList.remove("z") }
            expectUnsupported { javaList.clear() }
            expectUnsupported { javaList.set(0, "z") }
            expectUnsupported { removeAtViaJavaList(javaList, 0) }
            expectUnsupported { javaList.listIterator().set("z") }
            expectUnsupported { javaList.replaceAll { it } }
            expectUnsupported { removeIfViaJavaList(javaList, matches = true) }
            expectUnsupported { removeIfViaJavaList(javaList, matches = false) }
            expectUnsupported { javaList.sort(java.util.Comparator.naturalOrder<String>()) }
            if (count > 0) {
                expectUnsupported { javaList.listIterator().let { it.next(); it.set("z") } }
                expectUnsupported { javaList.listIterator().let { it.next(); it.remove() } }
                expectUnsupported { javaList.iterator().let { it.next(); it.remove() } }
            }
        }

        val map = FrozenMap(mapOf("a" to 1, "b" to 2))
        val javaMap: java.util.Map<String, Int> = javaMapOf(map)
        expectUnsupported { javaMap.put("c", 3) }
        expectUnsupported { javaMap.remove("a") }
        expectUnsupported { javaMap.clear() }
        expectUnsupported { javaMap.putAll(mapOf("c" to 3)) }
        expectUnsupported { javaMap.putIfAbsent("c", 3) }
        expectUnsupported { javaMap.computeIfAbsent("c") { 3 } }
        expectUnsupported { javaMap.computeIfPresent("a") { _, _ -> 9 } }
        expectUnsupported { javaMap.compute("a") { _, _ -> 9 } }
        expectUnsupported { javaMap.merge("a", 9, Int::plus) }
        expectUnsupported { javaMap.replaceAll { _, _ -> 9 } }
        expectUnsupported { setFirstEntryValueViaJavaMap(javaMap, 9) }
        val empty: java.util.Map<String, Int> = javaMapOf(FrozenMap(emptyMap<String, Int>()))
        expectUnsupported { empty.put("a", 1) }
        expectUnsupported { empty.putIfAbsent("a", 1) }
        expectUnsupported { empty.computeIfAbsent("a") { 1 } }
        expectUnsupported { empty.compute("a") { _, _ -> 1 } }
        expectUnsupported { empty.merge("a", 1, Int::plus) }
        expectUnsupported { empty.clear() }
        expectUnsupported { empty.replaceAll { _, _ -> 9 } }
        expectUnsupported { empty.putAll(mapOf("a" to 1)) }
    }

    private fun <T> javaListOf(list: List<T>): java.util.List<T> = list as java.util.List<T>

    private fun <K, V> javaMapOf(map: Map<K, V>): java.util.Map<K, V> = map as java.util.Map<K, V>

    private fun setFirstEntryValueViaJavaMap(map: java.util.Map<String, Int>, value: Int) {
        try {
            val entrySet = java.util.Map::class.java.getMethod("entrySet").invoke(map) as java.util.Set<*>
            val entry = entrySet.iterator().next()
            java.util.Map.Entry::class.java.getMethod("setValue", Any::class.java).invoke(entry, value)
            fail("expected UnsupportedOperationException")
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    private fun removeAtViaJavaList(list: java.util.List<*>, index: Int) {
        try {
            java.util.List::class.java.getMethod("remove", Int::class.java).invoke(list, index)
            fail("expected UnsupportedOperationException")
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    private fun removeIfViaJavaList(list: java.util.List<*>, matches: Boolean) {
        try {
            java.util.List::class.java.getMethod("removeIf", java.util.function.Predicate::class.java)
                .invoke(list, java.util.function.Predicate<Any?> { matches })
            fail("expected UnsupportedOperationException")
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    @Test
    fun copyRevalidatesEveryInvariant() {
        expectReject { jitter().copy(durationSeconds = 30) }
        expectReject { scriptReceipt(DeviceScript.SCRIPT_01).copy(deviceScript = null) }
        expectReject { VendorAvoidance("acme", "globex").copy(reviewerVendor = "unknown") }
        expectReject { week(1).copy(weekIndex = 9) }
        expectReject { cycle().copy(preRegistered = false) }
        expectReject { emulatorReceipt().copy(itemId = " \u200B ") }
        expectReject { Okr6ReleaseGateContract.ReleaseDecision(ReleaseStatus.PASSED, listOf("stray")) }
        expectReject { Okr6ReleaseGateContract.ReleaseDecision(ReleaseStatus.FAILED, emptyList()) }
    }

    // ---------------------------------------------------------------- aggregate

    private fun allKrsPassing(): List<KrVerdict> = listOf(
        Okr6ReleaseGateContract.evaluateKr9(kr9()),
        Okr6ReleaseGateContract.evaluateKr10(kr10()),
        Okr6ReleaseGateContract.evaluateKr11(kr11()),
        Okr6ReleaseGateContract.evaluateKr12(kr12()),
        Okr6ReleaseGateContract.evaluateKr13(kr13()),
        Okr6ReleaseGateContract.evaluateKr14(kr14()),
        Okr6ReleaseGateContract.evaluateKr15(Kr15Evidence(fullReceipts())),
        Okr6ReleaseGateContract.evaluateKr16(kr16()),
    )

    private val weeklyPassed = Okr6ReleaseGateContract.evaluateWeekly(weekly())

    @Test
    fun requiredKrSetCoversKr9ThroughKr16() {
        assertEquals((9..16).map { "KR$it" }.toSet(), Okr6ReleaseGateContract.REQUIRED_KR_IDS)
        assertEquals(8, allKrsPassing().size)
    }

    @Test
    fun candidatePassesOnlyWhenEveryKrAndTheWeeklyGatePass() {
        val decision = Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing(), weeklyPassed)
        assertEquals(ReleaseStatus.PASSED, decision.status)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun candidateIsDeterministicForIdenticalInput() {
        val first = Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing(), weeklyPassed)
        val second = Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing(), weeklyPassed)
        assertEquals(first, second)
    }

    @Test
    fun candidateNeverPassesWithAMissingRequiredKr() {
        val missing = allKrsPassing().filterIndexed { index, _ -> index != 2 }
        val decision = Okr6ReleaseGateContract.evaluateCandidate(missing, weeklyPassed)
        assertEquals(ReleaseStatus.INSUFFICIENT_SAMPLES, decision.status)
        assertTrue(decision.reasons.single().contains("missing verdict for KR11"))
        val none = Okr6ReleaseGateContract.evaluateCandidate(emptyList(), weeklyPassed)
        assertEquals(ReleaseStatus.INSUFFICIENT_SAMPLES, none.status)
        assertEquals(8, none.reasons.size)
    }

    @Test
    fun candidateRejectsUnknownAndNormalisedDuplicateKrIds() {
        val fake = Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing() + KrVerdict("FAKE", KrStatus.PASSED, emptyList()), weeklyPassed)
        assertEquals(ReleaseStatus.FAILED, fake.status)
        assertTrue(fake.reasons.any { it.contains("unknown KR id FAKE") })

        val duplicate = Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing() + KrVerdict(" kr9 ", KrStatus.PASSED, emptyList()), weeklyPassed)
        assertEquals(ReleaseStatus.FAILED, duplicate.status)
        assertTrue(duplicate.reasons.any { it.contains("duplicate verdict for KR9") })

        val padded = allKrsPassing().mapIndexed { index, verdict -> if (index == 0) KrVerdict("  kr9  ", verdict.status, emptyList()) else verdict }
        assertEquals(ReleaseStatus.PASSED, Okr6ReleaseGateContract.evaluateCandidate(padded, weeklyPassed).status)
        listOf("kr9\t", "KR9\u001F", "kr9\n", "kr9\r", "\tkr9").forEach { forged ->
            expectReject { KrVerdict(forged, KrStatus.PASSED, emptyList()) }
        }
    }

    @Test
    fun requiredKrSetIsUnmodifiableAndCannotShrinkTheGate() {
        val mutable = Okr6ReleaseGateContract.REQUIRED_KR_IDS as MutableSet<String>
        expectUnsupported { mutable.remove("KR9") }
        expectUnsupported { mutable.clear() }
        expectUnsupported { mutable.add("FAKE") }
        assertEquals((9..16).map { "KR$it" }.toSet(), Okr6ReleaseGateContract.REQUIRED_KR_IDS)
        assertEquals(ReleaseStatus.INSUFFICIENT_SAMPLES, Okr6ReleaseGateContract.evaluateCandidate(emptyList(), weeklyPassed).status)
        assertEquals(ReleaseStatus.FAILED, Okr6ReleaseGateContract.evaluateCandidate(listOf(KrVerdict("FAKE", KrStatus.PASSED, emptyList())), weeklyPassed).status)
    }

    @Test
    fun candidateReportsWorstOutcomeAndVetoOutranksKrFailure() {
        val failedKrs = allKrsPassing().toMutableList().apply { this[4] = Okr6ReleaseGateContract.evaluateKr14(kr14(drifts = 1)) }
        assertEquals(ReleaseStatus.FAILED, Okr6ReleaseGateContract.evaluateCandidate(failedKrs, weeklyPassed).status)
        val vetoed = Okr6ReleaseGateContract.evaluateWeekly(weekly(safety = safeReport(SafetyRedLine.DATA_LOSS)))
        val decision = Okr6ReleaseGateContract.evaluateCandidate(failedKrs, vetoed)
        assertEquals(ReleaseStatus.VETOED, decision.status)
        assertTrue(decision.reasons.any { it.contains("DATA_LOSS") })
        assertTrue(decision.reasons.any { it.startsWith("KR14:") })
    }

    @Test
    fun candidateReportsInsufficientSamplesWhenOneKrLacksSamples() {
        val insufficient = allKrsPassing().toMutableList().apply { this[7] = Okr6ReleaseGateContract.evaluateKr16(kr16().copy(coldCiCandidate = BuildSamples("cold", emptyList()))) }
        val decision = Okr6ReleaseGateContract.evaluateCandidate(insufficient, weeklyPassed)
        assertEquals(ReleaseStatus.INSUFFICIENT_SAMPLES, decision.status)
        assertTrue(decision.reasons.any { it.startsWith("KR16:") })
    }

    @Test
    fun candidateCapsAtPersonalCandidateOnlyWithASingleConsumer() {
        val single = Okr6ReleaseGateContract.evaluateWeekly(weekly(consumers = 1))
        assertEquals(ReleaseStatus.PERSONAL_CANDIDATE_ONLY, Okr6ReleaseGateContract.evaluateCandidate(allKrsPassing(), single).status)
    }

    @Test
    fun candidateRejectsInconsistentVerdictObjects() {
        expectReject { KrVerdict("KR9", KrStatus.PASSED, listOf("stray")) }
        expectReject { KrVerdict("KR9", KrStatus.FAILED, emptyList()) }
        expectReject { KrVerdict("  ", KrStatus.PASSED, emptyList()) }
        assertEquals("KR9", KrVerdict(" kr9 ", KrStatus.PASSED, emptyList()).kr)
    }
}
