package com.spatialworkbench.agentworkbench.hub

import java.security.MessageDigest
import java.util.Collections
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Frozen version facts for the offline consumer side of `decision-receipt/v1` over `correlation-v1`. */
const val DECISION_RECEIPT_V1_CONTRACT: String = "decision-receipt/v1"
const val CORRELATION_V1_SCHEMA_VERSION: String = "agentos.correlation/v1"
const val DECISION_RECEIPT_V1_MANIFEST_SHA256: String =
    "8072ed178afe822727dc8cb023e889f00a84228a5e5b44dd676bb3324f7fa80d"

/**
 * Mirrors the approval boundary of the Hub card contract (`HitlApprovalSpec.BACKEND_ENFORCED`),
 * which stays `false`: the gateway does not enforce approvals server-side yet. Until that
 * enforcement is delivered and proven, a consumer must never upgrade a read-only receipt into an
 * execution permit.
 */
object DecisionReceiptServerBoundary {
    const val BACKEND_ENFORCED: Boolean = false
}

/**
 * Offline rejection codes frozen by `decision-receipt/v1` / `correlation-v1`. Additional
 * consumer-side codes ([ACTION_MISMATCH], [TARGET_MISMATCH], [CROSS_DEVICE], [CROSS_SCOPE])
 * fail closed on the local execution boundary.
 */
enum class DecisionReceiptRejectionCode {
    UNKNOWN_VERSION,
    UNKNOWN_FIELD,
    PRIVACY_LEAK,
    SCHEMA,
    CROSS_TASK,
    OUT_OF_ORDER,
    REPLAY,
    EXPIRED,
    REVOKED,
    BROKEN_CHAIN,
    BROKER_SPOOF,
    EXECUTION_NOT_PERMITTED,
    DIGEST_MISMATCH,
    ACTION_MISMATCH,
    TARGET_MISMATCH,
    CROSS_DEVICE,
    CROSS_SCOPE,
}

enum class ReceiptRecommendationStatus(val wire: String) {
    RECOMMENDED("recommended"),
    CONDITIONAL("conditional"),
    ALTERNATIVE_ONLY("alternative_only"),
    INCOMPATIBLE("incompatible"),
    HOLD("hold"),
    ;

    companion object {
        fun fromWire(wire: String): ReceiptRecommendationStatus? = entries.firstOrNull { it.wire == wire }
    }
}

enum class ReceiptRecommendationBasis(val wire: String) {
    SCREENED("screened"),
    PACKET("packet"),
    CONDITIONAL("conditional"),
    ALTERNATIVE("alternative"),
    NONE("none"),
    ;

    companion object {
        fun fromWire(wire: String): ReceiptRecommendationBasis? = entries.firstOrNull { it.wire == wire }
    }
}

enum class ReceiptAdmissionStatus(val wire: String) {
    ADMITTED("admitted"),
    REJECTED("rejected"),
    WAIT("wait"),
    ;

    companion object {
        fun fromWire(wire: String): ReceiptAdmissionStatus? = entries.firstOrNull { it.wire == wire }
    }
}

enum class ReceiptProvenanceTier(val wire: String) {
    POLICY("policy"),
    BROKER("broker"),
    OBSERVED("observed"),
    REPORTED("reported"),
    ;

    companion object {
        fun fromWire(wire: String): ReceiptProvenanceTier? = entries.firstOrNull { it.wire == wire }
    }
}

enum class ReceiptStatus(val wire: String) {
    ACTIVE("active"),
    REVOKED("revoked"),
    ;

    companion object {
        fun fromWire(wire: String): ReceiptStatus? = entries.firstOrNull { it.wire == wire }
    }
}

enum class ReceiptClient(val wire: String, val model: String, val pool: String, val vendor: String) {
    CODEX("codex", "gpt-6.3-astra", "codex", "openai"),
    AGY("agy", "gemini-4-neon", "agy", "google"),
}

data class ReceiptCorrelation(
    val projectId: String,
    val runId: String,
    val taskId: String,
    val dispatchId: String,
    val sequence: Int,
    val parentReceiptId: String?,
    val parentDigest: String?,
) {
    init {
        require(ReceiptRules.isIdentifier(projectId)) { "projectId must be an identifier" }
        require(ReceiptRules.isIdentifier(runId)) { "runId must be an identifier" }
        require(ReceiptRules.isIdentifier(taskId)) { "taskId must be an identifier" }
        require(ReceiptRules.isIdentifier(dispatchId)) { "dispatchId must be an identifier" }
        require(sequence in 1..1_000_000) { "sequence out of range" }
        if (sequence == 1) {
            require(parentReceiptId == null && parentDigest == null) { "sequence 1 must have no parent" }
        } else {
            require(parentReceiptId != null && ReceiptRules.isIdentifier(parentReceiptId)) {
                "sequence >= 2 requires identifier parent"
            }
            require(parentDigest != null && ReceiptRules.isSha256(parentDigest)) {
                "sequence >= 2 requires sha256 parent digest"
            }
        }
        require(parentReceiptId != parentDigest || parentReceiptId == null) { "parent fields must match kinds" }
    }
}

data class ReceiptProvenance(
    val tier: ReceiptProvenanceTier,
    val issuer: String,
    val policyRef: String?,
    val brokerId: String?,
    val brokerDigest: String?,
) {
    init {
        require(ReceiptRules.isIdentifier(issuer)) { "issuer must be an identifier" }
        require(policyRef == null || ReceiptRules.isIdentifier(policyRef)) { "policyRef must be identifier or null" }
        require(brokerId == null || ReceiptRules.isIdentifier(brokerId)) { "brokerId must be identifier or null" }
        require(brokerDigest == null || ReceiptRules.isSha256(brokerDigest)) { "brokerDigest must be sha256 or null" }
        if (tier == ReceiptProvenanceTier.POLICY) {
            require(policyRef != null) { "policy tier requires policyRef" }
        }
    }
}

data class ReceiptRecommendation(val status: ReceiptRecommendationStatus, val basis: ReceiptRecommendationBasis)

data class ReceiptAdmission(val status: ReceiptAdmissionStatus, val shortfall: Int) {
    init {
        require(shortfall in 0..8) { "shortfall out of range" }
        if (status == ReceiptAdmissionStatus.ADMITTED && shortfall != 0) {
            require(false) { "admitted requires zero shortfall" }
        }
    }
}

data class ReceiptRefusal(val code: String, val detail: String?) {
    init {
        require(code in ReceiptRules.REFUSAL_CODES) { "refusal code not in frozen enum" }
        require(detail == null || ReceiptRules.isSafeText(detail)) { "refusal detail must be safe_text" }
    }
}

data class ReceiptBinding(
    val client: ReceiptClient,
    val model: String,
    val effort: String,
    val pool: String,
    val vendor: String,
    val noExtraCharge: Boolean,
    val wallet: Boolean,
) {
    init {
        require(model in ReceiptRules.MODELS) { "model not in frozen enum" }
        require(effort in ReceiptRules.EFFORTS) { "effort not in frozen enum" }
        require(pool in ReceiptRules.POOLS) { "pool not in frozen enum" }
        require(vendor in ReceiptRules.VENDORS) { "vendor not in frozen enum" }
        require(noExtraCharge) { "no_extra_charge must be true" }
        require(!wallet) { "wallet must be false" }
        val allowed = when (client) {
            ReceiptClient.CODEX ->
                model == "gpt-6.3-astra" && pool == "codex" && vendor == "openai"
            ReceiptClient.AGY ->
                (model == "gemini-4-neon" || model == "gemini-helium") &&
                    pool == "agy" && vendor == "google" && effort != "max"
        }
        require(allowed) { "binding pair not allowed for client" }
    }
}

/** Marker distinguishing frozen-copy primary constructors from public defensive-copy ones. */
private object FrozenCollections

class ReceiptDecision private constructor(
    frozen: FrozenCollections,
    val recommendation: ReceiptRecommendation,
    val admission: ReceiptAdmission,
    val executionAllowed: Boolean,
    private val executionBlockersValue: List<String>,
    val binding: ReceiptBinding?,
    private val refusalReasonsValue: List<ReceiptRefusal>,
) {
    val executionBlockers: List<String> get() = executionBlockersValue
    val refusalReasons: List<ReceiptRefusal> get() = refusalReasonsValue

    constructor(
        recommendation: ReceiptRecommendation,
        admission: ReceiptAdmission,
        executionAllowed: Boolean,
        executionBlockers: List<String>,
        binding: ReceiptBinding?,
        refusalReasons: List<ReceiptRefusal>,
    ) : this(
        FrozenCollections,
        recommendation,
        admission,
        executionAllowed,
        Collections.unmodifiableList(ArrayList(executionBlockers)),
        binding,
        Collections.unmodifiableList(ArrayList(refusalReasons)),
    )

    fun copy(
        recommendation: ReceiptRecommendation = this.recommendation,
        admission: ReceiptAdmission = this.admission,
        executionAllowed: Boolean = this.executionAllowed,
        executionBlockers: List<String> = this.executionBlockers,
        binding: ReceiptBinding? = this.binding,
        refusalReasons: List<ReceiptRefusal> = this.refusalReasons,
    ): ReceiptDecision = ReceiptDecision(
        recommendation = recommendation,
        admission = admission,
        executionAllowed = executionAllowed,
        executionBlockers = executionBlockers,
        binding = binding,
        refusalReasons = refusalReasons,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReceiptDecision) return false
        return recommendation == other.recommendation &&
            admission == other.admission &&
            executionAllowed == other.executionAllowed &&
            executionBlockersValue == other.executionBlockersValue &&
            binding == other.binding &&
            refusalReasonsValue == other.refusalReasonsValue
    }

    override fun hashCode(): Int {
        var result = recommendation.hashCode()
        result = 31 * result + admission.hashCode()
        result = 31 * result + executionAllowed.hashCode()
        result = 31 * result + executionBlockersValue.hashCode()
        result = 31 * result + (binding?.hashCode() ?: 0)
        result = 31 * result + refusalReasonsValue.hashCode()
        return result
    }

    override fun toString(): String =
        "ReceiptDecision(recommendation=$recommendation, admission=$admission, " +
            "executionAllowed=$executionAllowed, executionBlockers=$executionBlockersValue, " +
            "binding=$binding, refusalReasons=$refusalReasonsValue)"

    init {
        check(frozen === FrozenCollections) { "use the public constructor or copy()" }
        val executionBlockers = executionBlockersValue
        val refusalReasons = refusalReasonsValue
        require(executionBlockers.all { ReceiptRules.isSafeText(it) }) { "blockers must be safe_text" }
        require(executionBlockers.size == executionBlockers.toSet().size) { "blockers must be unique" }
        if (executionAllowed) {
            require(admission.status == ReceiptAdmissionStatus.ADMITTED && admission.shortfall == 0) {
                "execution requires admitted with zero shortfall"
            }
            require(executionBlockers.isEmpty() && binding != null && refusalReasons.isEmpty()) {
                "execution requires no blockers, a binding and no refusals"
            }
        }
        if (admission.status == ReceiptAdmissionStatus.REJECTED || admission.status == ReceiptAdmissionStatus.WAIT) {
            require(!executionAllowed && binding == null && refusalReasons.isNotEmpty()) {
                "rejected/wait requires no execution, no binding and refusal reasons"
            }
        }
        if (admission.status == ReceiptAdmissionStatus.ADMITTED && !executionAllowed) {
            require(admission.shortfall == 0 && refusalReasons.isNotEmpty()) {
                "admitted without execution must cite refusal reasons"
            }
        }
    }
}

/** Parsed, schema-valid receipt still awaiting trusted-context checks. */
data class DecisionReceipt(
    val receiptId: String,
    val correlation: ReceiptCorrelation,
    val issuedAt: String,
    val expiresAt: String,
    val status: ReceiptStatus,
    val revokedAt: String?,
    val provenance: ReceiptProvenance,
    val digest: String,
    val decision: ReceiptDecision,
) {
    init {
        require(ReceiptRules.isIdentifier(receiptId)) { "receiptId must be an identifier" }
        require(ReceiptRules.isRfc3339Shape(issuedAt)) { "issuedAt must be RFC 3339" }
        require(ReceiptRules.isRfc3339Shape(expiresAt)) { "expiresAt must be RFC 3339" }
        val issued = ReceiptRules.parseInstantOrNull(issuedAt)
        val expires = ReceiptRules.parseInstantOrNull(expiresAt)
        require(issued != null && expires != null) { "timestamps must be legal calendar instants" }
        require(expires.isAfter(issued)) { "expiresAt must be after issuedAt" }
        if (status == ReceiptStatus.REVOKED) {
            require(revokedAt != null && ReceiptRules.parseInstantOrNull(revokedAt) != null) {
                "revoked receipt requires legal revokedAt"
            }
        } else {
            require(revokedAt == null) { "active receipt must have null revokedAt" }
        }
        require(ReceiptRules.isSha256(digest)) { "digest must be sha256:<64 hex>" }
    }
}

/**
 * Server-side enforcement proof hook. Only a verifier supplied by the trusted host may attest
 * that the gateway enforces decisions for this receipt; the default context carries none and
 * therefore can never produce [DecisionReceiptOutcome.ExecutionReleased].
 */
fun interface BackendEnforcementVerifier {
    fun isServerEnforced(receipt: DecisionReceipt): Boolean
}

/**
 * Caller-supplied reader context for one verification pass. `now` is an RFC 3339 timestamp with
 * offset; `lastSequence` must match the ledger's authoritative state (`0` only before any receipt).
 */
class ReceiptContext private constructor(
    frozen: FrozenCollections,
    val projectId: String,
    val runId: String,
    val taskId: String,
    val now: String,
    val lastSequence: Int,
    private val consumedValue: Map<String, String>,
    private val parentsValue: Map<String, String>,
    private val trustedBrokersValue: Map<String, String>,
    val lastReceiptId: String?,
    val deviceId: String,
    val hostId: String,
    val target: String,
    val actionScope: String,
    val impactLevel: String,
    val paramsSha256: String,
    val backendEnforced: Boolean,
    val backendVerifier: BackendEnforcementVerifier?,
) {
    /** Consumed receipt ids mapped to their consumption fingerprint; blank for externally pre-seen ids. */
    val consumed: Map<String, String> get() = consumedValue
    val parents: Map<String, String> get() = parentsValue
    val trustedBrokers: Map<String, String> get() = trustedBrokersValue

    constructor(
        projectId: String,
        runId: String,
        taskId: String,
        now: String,
        lastSequence: Int,
        consumed: Map<String, String>,
        parents: Map<String, String>,
        trustedBrokers: Map<String, String>,
        lastReceiptId: String?,
        deviceId: String,
        hostId: String,
        target: String,
        actionScope: String,
        impactLevel: String,
        paramsSha256: String,
        backendEnforced: Boolean = DecisionReceiptServerBoundary.BACKEND_ENFORCED,
        backendVerifier: BackendEnforcementVerifier? = null,
    ) : this(
        FrozenCollections,
        projectId,
        runId,
        taskId,
        now,
        lastSequence,
        Collections.unmodifiableMap(LinkedHashMap(consumed)),
        Collections.unmodifiableMap(LinkedHashMap(parents)),
        Collections.unmodifiableMap(LinkedHashMap(trustedBrokers)),
        lastReceiptId,
        deviceId,
        hostId,
        target,
        actionScope,
        impactLevel,
        paramsSha256,
        backendEnforced,
        backendVerifier,
    )

    fun copy(
        projectId: String = this.projectId,
        runId: String = this.runId,
        taskId: String = this.taskId,
        now: String = this.now,
        lastSequence: Int = this.lastSequence,
        consumed: Map<String, String> = this.consumed,
        parents: Map<String, String> = this.parents,
        trustedBrokers: Map<String, String> = this.trustedBrokers,
        lastReceiptId: String? = this.lastReceiptId,
        deviceId: String = this.deviceId,
        hostId: String = this.hostId,
        target: String = this.target,
        actionScope: String = this.actionScope,
        impactLevel: String = this.impactLevel,
        paramsSha256: String = this.paramsSha256,
        backendEnforced: Boolean = this.backendEnforced,
        backendVerifier: BackendEnforcementVerifier? = this.backendVerifier,
    ): ReceiptContext = ReceiptContext(
        projectId = projectId,
        runId = runId,
        taskId = taskId,
        now = now,
        lastSequence = lastSequence,
        consumed = consumed,
        parents = parents,
        trustedBrokers = trustedBrokers,
        lastReceiptId = lastReceiptId,
        deviceId = deviceId,
        hostId = hostId,
        target = target,
        actionScope = actionScope,
        impactLevel = impactLevel,
        paramsSha256 = paramsSha256,
        backendEnforced = backendEnforced,
        backendVerifier = backendVerifier,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReceiptContext) return false
        return projectId == other.projectId &&
            runId == other.runId &&
            taskId == other.taskId &&
            now == other.now &&
            lastSequence == other.lastSequence &&
            consumedValue == other.consumedValue &&
            parentsValue == other.parentsValue &&
            trustedBrokersValue == other.trustedBrokersValue &&
            lastReceiptId == other.lastReceiptId &&
            deviceId == other.deviceId &&
            hostId == other.hostId &&
            target == other.target &&
            actionScope == other.actionScope &&
            impactLevel == other.impactLevel &&
            paramsSha256 == other.paramsSha256 &&
            backendEnforced == other.backendEnforced &&
            backendVerifier == other.backendVerifier
    }

    override fun hashCode(): Int {
        var result = projectId.hashCode()
        result = 31 * result + runId.hashCode()
        result = 31 * result + taskId.hashCode()
        result = 31 * result + now.hashCode()
        result = 31 * result + lastSequence
        result = 31 * result + consumedValue.hashCode()
        result = 31 * result + parentsValue.hashCode()
        result = 31 * result + trustedBrokersValue.hashCode()
        result = 31 * result + (lastReceiptId?.hashCode() ?: 0)
        result = 31 * result + deviceId.hashCode()
        result = 31 * result + hostId.hashCode()
        result = 31 * result + target.hashCode()
        result = 31 * result + actionScope.hashCode()
        result = 31 * result + impactLevel.hashCode()
        result = 31 * result + paramsSha256.hashCode()
        result = 31 * result + backendEnforced.hashCode()
        result = 31 * result + (backendVerifier?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "ReceiptContext(projectId=$projectId, runId=$runId, taskId=$taskId, now=$now, " +
            "lastSequence=$lastSequence, consumed=$consumedValue, parents=$parentsValue, " +
            "trustedBrokers=$trustedBrokersValue, lastReceiptId=$lastReceiptId, deviceId=$deviceId, " +
            "hostId=$hostId, target=$target, actionScope=$actionScope, impactLevel=$impactLevel, " +
            "paramsSha256=$paramsSha256, backendEnforced=$backendEnforced, backendVerifier=$backendVerifier)"

    init {
        check(frozen === FrozenCollections) { "use the public constructor or copy()" }
        val consumed = consumedValue
        val parents = parentsValue
        val trustedBrokers = trustedBrokersValue
        require(ReceiptRules.isIdentifier(projectId)) { "projectId must be an identifier" }
        require(ReceiptRules.isIdentifier(runId)) { "runId must be an identifier" }
        require(ReceiptRules.isIdentifier(taskId)) { "taskId must be an identifier" }
        require(now.isNotBlank()) { "now must be non-blank" }
        require(lastSequence in 0..1_000_000) { "lastSequence out of range" }
        if (lastSequence == 0) {
            require(lastReceiptId == null) { "lastReceiptId requires lastSequence >= 1" }
        } else {
            require(lastReceiptId != null && ReceiptRules.isIdentifier(lastReceiptId)) {
                "lastReceiptId must be an identifier once sequence advanced"
            }
        }
        require(consumed.keys.all { ReceiptRules.isIdentifier(it) }) { "consumed ids must be identifiers" }
        require(consumed.values.all { it.isEmpty() || it.split("|").size == 6 }) {
            "consumed fingerprints must be blank or 6-part"
        }
        require(parents.all { ReceiptRules.isIdentifier(it.key) && ReceiptRules.isSha256(it.value) }) {
            "parents must map identifiers to sha256 digests"
        }
        require(trustedBrokers.all { ReceiptRules.isIdentifier(it.key) && ReceiptRules.isSha256(it.value) }) {
            "trustedBrokers must map identifiers to sha256 digests"
        }
        require(deviceId.isNotBlank() && '|' !in deviceId) { "deviceId must be non-blank without pipes" }
        require(hostId.isNotBlank() && '|' !in hostId) { "hostId must be non-blank without pipes" }
        require(target.isNotBlank() && '|' !in target) { "target must be non-blank without pipes" }
        require(actionScope.isNotBlank() && '|' !in actionScope) { "actionScope must be non-blank without pipes" }
        require(impactLevel in ReceiptRules.ALLOWED_IMPACT_LEVELS) { "impactLevel not allowed" }
        require(ReceiptRules.isSha256(paramsSha256)) { "paramsSha256 must be sha256" }
    }

    val seenReceiptIds: Set<String> get() = consumedValue.keys

    companion object {
        /** Builds a context from the ledger state for its locked task triple. */
        fun from(
            ledger: DecisionReceiptLedger,
            deviceId: String,
            hostId: String,
            target: String,
            actionScope: String,
            impactLevel: String,
            paramsSha256: String,
            now: String,
            backendVerifier: BackendEnforcementVerifier? = null,
        ): ReceiptContext = ledger.contextFor(
            deviceId = deviceId,
            hostId = hostId,
            target = target,
            actionScope = actionScope,
            impactLevel = impactLevel,
            paramsSha256 = paramsSha256,
            now = now,
            backendVerifier = backendVerifier,
        )
    }
}

/** Side effect of a verification pass. Never grants more than a read-only projection. */
enum class ReceiptDisposition {
    /** Accepted and may be projected read-only; execution release still held off. */
    READ_ONLY_PROJECTION,
    /** Accepted as an execution permit only when a server-side enforcement proof exists. */
    EXECUTION_RELEASED,
    /** Rejected; zero side effects. */
    REJECTED,
}

sealed interface DecisionReceiptOutcome {
    val disposition: ReceiptDisposition
    val receiptId: String?

    val isRejected: Boolean get() = this is Rejected
    val rejectionCode: DecisionReceiptRejectionCode? get() = (this as? Rejected)?.code

    data class ReadOnlyProjection(
        val receipt: DecisionReceipt,
        val backendEnforced: Boolean,
    ) : DecisionReceiptOutcome {
        override val disposition: ReceiptDisposition get() = ReceiptDisposition.READ_ONLY_PROJECTION
        override val receiptId: String get() = receipt.receiptId

        init {
            require(!(backendEnforced && receipt.decision.executionAllowed)) {
                "read-only projection must not hide an execution-permitting receipt under enforcement"
            }
        }
    }

    /**
     * Only emitted by [DecisionReceiptV1ConsumerContract.verify] after a trusted
     * [BackendEnforcementVerifier] attests server-side enforcement. A `final class` with a
     * `private` constructor: plain Java cannot `implements` or `extends` it, and Kotlin emits no
     * public constructor. Every construction path asserts
     * [DecisionReceiptServerBoundary.BACKEND_ENFORCED] at runtime and the internal factory is
     * `@JvmSynthetic`, so external Java cannot call it either. While the server boundary stays
     * unproven (`BACKEND_ENFORCED == false`) this type is unconstructible.
     */
    class ExecutionReleased private constructor(
        val receipt: DecisionReceipt,
        val proof: String,
    ) : DecisionReceiptOutcome {
        override val disposition: ReceiptDisposition get() = ReceiptDisposition.EXECUTION_RELEASED
        override val receiptId: String get() = receipt.receiptId

        init {
            check(DecisionReceiptServerBoundary.BACKEND_ENFORCED) {
                "ExecutionReleased is forbidden while BACKEND_ENFORCED is false"
            }
            require(receipt.decision.executionAllowed) { "released receipt must allow execution" }
            require(receipt.decision.recommendation.status == ReceiptRecommendationStatus.RECOMMENDED) {
                "released receipt must be recommended"
            }
            require(proof.isNotBlank()) { "release requires non-blank enforcement proof" }
        }

        override fun equals(other: Any?): Boolean =
            other is ExecutionReleased && receipt == other.receipt && proof == other.proof

        override fun hashCode(): Int = receipt.hashCode() * 31 + proof.hashCode()

        override fun toString(): String = "ExecutionReleased(receipt=$receipt, proof=$proof)"

        companion object {
            @JvmSynthetic
            internal fun release(receipt: DecisionReceipt, proof: String): ExecutionReleased {
                check(DecisionReceiptServerBoundary.BACKEND_ENFORCED) {
                    "ExecutionReleased is forbidden while BACKEND_ENFORCED is false"
                }
                return ExecutionReleased(receipt, proof)
            }
        }
    }

    data class Rejected(
        override val receiptId: String?,
        val code: DecisionReceiptRejectionCode,
        val detail: String,
    ) : DecisionReceiptOutcome {
        override val disposition: ReceiptDisposition get() = ReceiptDisposition.REJECTED

        init {
            require(receiptId == null || ReceiptRules.isIdentifier(receiptId)) {
                "rejected receiptId must be identifier or null"
            }
            require(detail.isNotBlank()) { "rejected detail must be non-blank" }
        }
    }
}

/** Canonical JSON object wrapper: insertion order is never trusted, keys are sorted on emit. */
internal sealed interface JsonValue {
    data class Obj(val entries: Map<String, JsonValue>) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class IntNum(val value: Long) : JsonValue
    data class DecNum(val raw: String) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data class Null(val dummy: Unit = Unit) : JsonValue
}

/** Minimal strict RFC 8259 parser; rejects duplicate keys, trailing data and deep nesting. */
internal class StrictJsonParser private constructor(private val text: String) {
    private var pos = 0
    private var depth = 0

    fun parse(): JsonValue {
        skipWs()
        val value = parseValue()
        skipWs()
        if (pos != text.length) fail("trailing content")
        return value
    }

    private fun parseValue(): JsonValue {
        if (pos >= text.length) fail("unexpected end")
        return when (val c = text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> JsonValue.Str(parseString())
            't' -> literal("true", JsonValue.Bool(true))
            'f' -> literal("false", JsonValue.Bool(false))
            'n' -> literal("null", JsonValue.Null())
            else -> if (c == '-' || c in '0'..'9') parseNumber() else fail("unexpected char")
        }
    }

    private fun parseObject(): JsonValue {
        enter()
        pos++
        skipWs()
        val entries = LinkedHashMap<String, JsonValue>()
        if (peek() == '}') {
            pos++
            depth--
            return JsonValue.Obj(entries)
        }
        while (true) {
            skipWs()
            if (peek() != '"') fail("expected key")
            val key = parseString()
            if (entries.containsKey(key)) fail("duplicate key")
            skipWs()
            if (peek() != ':') fail("expected colon")
            pos++
            skipWs()
            entries[key] = parseValue()
            skipWs()
            when (peek()) {
                ',' -> { pos++; continue }
                '}' -> { pos++; depth--; return JsonValue.Obj(entries) }
                else -> fail("expected , or }")
            }
        }
    }

    private fun parseArray(): JsonValue {
        enter()
        pos++
        skipWs()
        val items = ArrayList<JsonValue>()
        if (peek() == ']') {
            pos++
            depth--
            return JsonValue.Arr(items)
        }
        while (true) {
            skipWs()
            items.add(parseValue())
            skipWs()
            when (peek()) {
                ',' -> { pos++; continue }
                ']' -> { pos++; depth--; return JsonValue.Arr(items) }
                else -> fail("expected , or ]")
            }
        }
    }

    private fun parseString(): String {
        pos++
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) fail("unterminated string")
            val c = text[pos++]
            when {
                c == '"' -> return sb.toString()
                c == '\\' -> {
                    if (pos >= text.length) fail("unterminated escape")
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val unit = readUnicodeEscape()
                            pos += 4
                            appendCodePoint(sb, unit)
                        }
                        else -> fail("bad escape")
                    }
                }
                c.code < 0x20 -> fail("control char in string")
                else -> appendCodePoint(sb, c.code)
            }
        }
    }

    /** Reads `\\uXXXX`; returns the code unit, validating the escape shape. */
    private fun readUnicodeEscape(): Int {
        if (pos + 4 > text.length) fail("short unicode escape")
        val hex = text.substring(pos, pos + 4)
        if (!hex.matches(Regex("[0-9a-fA-F]{4}"))) fail("bad unicode escape")
        return hex.toInt(16)
    }

    /**
     * Appends one code unit, pairing UTF-16 surrogates strictly: a high surrogate must be
     * immediately followed by a low surrogate (raw or `\\u` escaped) and a lone low surrogate is
     * rejected. This stops `\\uD800` / `\\uD801` from collapsing to U+FFFD during UTF-8 encoding
     * and colliding in the digest.
     */
    private fun appendCodePoint(sb: StringBuilder, unit: Int) {
        if (unit in 0xDC00..0xDFFF) fail("lone low surrogate")
        if (unit !in 0xD800..0xDBFF) {
            sb.append(unit.toChar())
            return
        }
        // High surrogate: inspect the next raw or escaped code unit without consuming on failure.
        val save = pos
        if (pos >= text.length) fail("lone high surrogate")
        val next: Int
        if (text[pos] == '\\') {
            if (pos + 2 > text.length || text[pos + 1] != 'u') fail("lone high surrogate")
            pos += 2
            next = readUnicodeEscape()
            pos += 4
        } else {
            next = text[pos].code
            pos++
        }
        if (next !in 0xDC00..0xDFFF) {
            pos = save
            fail("lone high surrogate")
        }
        val combined = 0x10000 + ((unit - 0xD800) shl 10) + (next - 0xDC00)
        sb.appendCodePoint(combined)
    }

    private fun parseNumber(): JsonValue {
        val start = pos
        if (peek() == '-') pos++
        if (pos >= text.length) fail("bad number")
        if (text[pos] == '0') {
            pos++
        } else if (text[pos] in '1'..'9') {
            while (pos < text.length && text[pos] in '0'..'9') pos++
        } else fail("bad number")
        var decimal = false
        if (pos < text.length && text[pos] == '.') {
            decimal = true
            pos++
            if (pos >= text.length || text[pos] !in '0'..'9') fail("bad fraction")
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            decimal = true
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            if (pos >= text.length || text[pos] !in '0'..'9') fail("bad exponent")
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        val raw = text.substring(start, pos)
        if (decimal) return JsonValue.DecNum(raw)
        val value = raw.toLongOrNull() ?: fail("integer overflow")
        return JsonValue.IntNum(value)
    }

    private fun literal(word: String, value: JsonValue): JsonValue {
        if (!text.startsWith(word, pos)) fail("bad literal")
        pos += word.length
        return value
    }

    private fun enter() {
        depth++
        if (depth > MAX_DEPTH) fail("nesting too deep")
    }

    private fun peek(): Char = if (pos < text.length) text[pos] else fail("unexpected end")

    private fun skipWs() {
        while (pos < text.length && text[pos] in " \t\n\r") pos++
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException("json $message at $pos")

    companion object {
        private const val MAX_DEPTH = 32

        fun parse(text: String): JsonValue = try {
            StrictJsonParser(text).parse()
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("malformed json")
        }
    }
}

/** Canonical JSON encoder matching `json.dumps(sort_keys=True, separators=(",", ":"), ensure_ascii=False)`. */
internal object CanonicalJson {
    fun encode(value: JsonValue): String = StringBuilder().also { append(it, value) }.toString()

    private fun append(out: StringBuilder, value: JsonValue) {
        when (value) {
            is JsonValue.Obj -> {
                out.append('{')
                value.entries.keys.sorted().forEachIndexed { index, key ->
                    if (index > 0) out.append(',')
                    appendString(out, key)
                    out.append(':')
                    append(out, value.entries.getValue(key))
                }
                out.append('}')
            }
            is JsonValue.Arr -> {
                out.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    append(out, item)
                }
                out.append(']')
            }
            is JsonValue.Str -> appendString(out, value.value)
            is JsonValue.IntNum -> out.append(value.value)
            is JsonValue.DecNum -> out.append(normalizeDecimal(value.raw))
            is JsonValue.Bool -> out.append(if (value.value) "true" else "false")
            is JsonValue.Null -> out.append("null")
        }
    }

    /** Rejects overflow (`1e309`) and non-canonical numeric forms before emitting. */
    private fun normalizeDecimal(raw: String): String {
        require(raw.isNotEmpty()) { "empty number" }
        val parsed = raw.toDoubleOrNull()
        require(parsed != null && parsed.isFinite()) { "number out of range: $raw" }
        val mantissa = raw.substringBefore('e').substringBefore('E')
        require(!(parsed == 0.0 && mantissa.any { it in '1'..'9' })) { "number underflow: $raw" }
        require(raw.first() == '-' || raw.first() in '0'..'9') { "bad leading char: $raw" }
        require(!raw.startsWith("+")) { "leading plus: $raw" }
        if (raw.first() == '0' && raw.length > 1 && raw[1] in '0'..'9') {
            require(false) { "leading zero: $raw" }
        }
        return raw
    }

    private fun appendString(out: StringBuilder, text: String) {
        require(ReceiptRules.isWellFormedUtf16(text)) { "lone utf16 surrogate in string" }
        out.append('"')
        for (c in text) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c.code < 0x20) {
                    out.append("\\u").append(String.format("%04x", c.code))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }
}

internal object ReceiptRules {
    val ALLOWED_IMPACT_LEVELS: Set<String> = setOf("read_only", "low", "medium", "high")
    val MODELS: Set<String> = setOf("gpt-6.3-astra", "gemini-4-neon", "gemini-helium")
    val EFFORTS: Set<String> = setOf("medium", "high", "xhigh", "max")
    val POOLS: Set<String> = setOf("codex", "agy")
    val VENDORS: Set<String> = setOf("openai", "google")
    val REFUSAL_CODES: Set<String> = setOf(
        "hold", "wait", "partial", "policy", "quota_or_policy", "unsupported_kind",
        "unverified_pair", "author_or_vendor", "external_checks", "worktree_unauthorized",
        "admission_shortfall", "not_single", "seat_mismatch", "invalid_window",
        "broker_unverified", "revoked", "expired", "unknown_version", "privacy_leak",
    )
    private val IDENTIFIER = Regex("^[a-z][a-z0-9._-]{1,63}$")
    private val SHA256 = Regex("^sha256:[0-9a-f]{64}$")
    private val RFC3339 = Regex(
        "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})$",
    )
    private val PATH = Regex(
        "(?:^|[^A-Za-z0-9._~-])/(?:Users|users|home|private|var|tmp|opt|etc|Volumes|volumes|root|Root|proc)/",
    )
    private val WINDOWS_DRIVE = Regex("(?<![A-Za-z0-9])[A-Za-z]:[\\\\/]")
    private val HOME = Regex("~/")
    private val SECRET_WORDS = Regex(
        "(?i)api[_-]?key|token|secret|password|credential|bearer|authorization",
    )
    private val SECRET_PATTERNS = Regex(
        "BEGIN [A-Z ]*PRIVATE KEY" +
            "|(?<![A-Za-z0-9_-])sk-(?:proj-|ant-api[0-9]*-)?[A-Za-z0-9_-]{8,}" +
            "|(?<![A-Za-z0-9_-])sk_live_[A-Za-z0-9_-]{8,}" +
            "|(?<![A-Za-z0-9_-])gh[pousr]_[A-Za-z0-9]{8,}" +
            "|(?<![A-Za-z0-9_-])github_pat_[A-Za-z0-9_]{8,}" +
            "|(?<![A-Za-z0-9_-])xox[abprs]-[A-Za-z0-9-]{8,}" +
            "|(?<![A-Za-z0-9_-])xoxe-[A-Za-z0-9-]{8,}" +
            "|(?<![A-Za-z0-9_-])AIzaSy[A-Za-z0-9_-]{8,}" +
            "|(?<![A-Za-z0-9_-])glpat-[A-Za-z0-9_-]{8,}" +
            "|(?<![A-Za-z0-9_-])AKIA[0-9A-Z]{16}" +
            "|(?<![A-Za-z0-9_-])passwd=",
    )

    /** True only when every UTF-16 code unit is either a scalar or part of a valid surrogate pair. */
    fun isWellFormedUtf16(value: String): Boolean {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= value.length || !value[i + 1].isLowSurrogate()) return false
                i += 2
            } else if (c.isLowSurrogate()) {
                return false
            } else {
                i++
            }
        }
        return true
    }

    fun isIdentifier(value: String): Boolean = IDENTIFIER.matches(value)
    fun isSha256(value: String): Boolean = SHA256.matches(value)

    fun isRfc3339Shape(value: String): Boolean = RFC3339.matches(value)

    /** Parses a legal calendar RFC 3339 instant with a mandatory offset; null on any illegality. */
    fun parseInstantOrNull(value: String): OffsetDateTime? {
        if (!RFC3339.matches(value)) return null
        return try {
            OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        } catch (_: Exception) {
            null
        }
    }

    fun isSafeText(value: String): Boolean {
        if (value.isEmpty() || value.length > 200) return false
        return isSafeTextLenient(value)
    }

    /** Privacy patterns without the safe_text length bounds; used for the whole-receipt leak scan. */
    fun isSafeTextLenient(value: String): Boolean {
        if (!isWellFormedUtf16(value)) return false
        if (PATH.containsMatchIn(value)) return false
        if (WINDOWS_DRIVE.containsMatchIn(value)) return false
        if (HOME.containsMatchIn(value)) return false
        if (SECRET_WORDS.containsMatchIn(value)) return false
        if (SECRET_PATTERNS.containsMatchIn(value)) return false
        return true
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}



/**
 * Schema-level (steps 1-2) decoder/validator. Returns a [Reject] instead of throwing so the
 * caller can fail closed with a structured code. Order matches `correlation-v1` and
 * `decision-receipt/v1`: unknown_version -> unknown_field -> privacy_leak -> schema.
 */
internal object DecisionReceiptDecoder {
    sealed interface Result {
        data class Ok(val receipt: DecisionReceipt, val raw: JsonValue.Obj, val digestMatches: Boolean) : Result
        data class Reject(
            val code: DecisionReceiptRejectionCode,
            val detail: String,
            val receiptId: String?,
        ) : Result
        /** Structurally valid receipt whose `expires_at <= issued_at`; checked after cross_task. */
        data class WindowInverted(
            val receiptId: String,
            val projectId: String,
            val runId: String,
            val taskId: String,
            val detail: String,
        ) : Result
    }

    private val TOP_FIELDS = setOf(
        "schema_version", "contract", "receipt_id", "correlation", "issued_at", "expires_at",
        "status", "revoked_at", "provenance", "digest", "decision",
    )
    private val CORRELATION_FIELDS = setOf(
        "project_id", "run_id", "task_id", "dispatch_id", "sequence",
        "parent_receipt_id", "parent_digest",
    )
    private val PROVENANCE_FIELDS = setOf("tier", "issuer", "policy_ref", "broker_id", "broker_digest")
    private val DECISION_FIELDS = setOf(
        "recommendation", "admission", "execution_allowed", "execution_blockers", "binding", "refusal_reasons",
    )
    private val RECOMMENDATION_FIELDS = setOf("status", "basis")
    private val ADMISSION_FIELDS = setOf("status", "shortfall")
    private val REFUSAL_FIELDS = setOf("code", "detail")
    private val BINDING_FIELDS = setOf(
        "client", "model", "effort", "pool", "vendor", "no_extra_charge", "wallet",
    )
    private val REFUSAL_CODES: Set<String> = ReceiptRules.REFUSAL_CODES

    fun decode(text: String): Result {
        val root = try {
            StrictJsonParser.parse(text)
        } catch (_: IllegalArgumentException) {
            return Result.Reject(DecisionReceiptRejectionCode.SCHEMA, "malformed_json", null)
        }
        if (root !is JsonValue.Obj) {
            return Result.Reject(DecisionReceiptRejectionCode.SCHEMA, "root_not_object", null)
        }
        val receiptId = (root.entries["receipt_id"] as? JsonValue.Str)?.value
            ?.takeIf { ReceiptRules.isIdentifier(it) }

        // 1. Unknown version: inspect before any structural rejection.
        val schemaVersion = root.entries["schema_version"]
        val contract = root.entries["contract"]
        if (schemaVersion != null || contract != null) {
            val versionOk = schemaVersion is JsonValue.Str && schemaVersion.value == CORRELATION_V1_SCHEMA_VERSION &&
                contract is JsonValue.Str && contract.value == DECISION_RECEIPT_V1_CONTRACT
            if (!versionOk) {
                return Result.Reject(DecisionReceiptRejectionCode.UNKNOWN_VERSION, "unsupported_version", receiptId)
            }
        }

        // 2. Closed objects: unknown_field before schema.
        if (containsUnknownField(root)) {
            return Result.Reject(DecisionReceiptRejectionCode.UNKNOWN_FIELD, "unknown_field", receiptId)
        }

        // 3. Privacy scan over schema-declared safe_text slots.
        if (containsPrivacyLeak(root)) {
            return Result.Reject(DecisionReceiptRejectionCode.PRIVACY_LEAK, "privacy_leak", receiptId)
        }

        return validateStructure(root, receiptId)
    }

    private fun containsUnknownField(node: JsonValue.Obj): Boolean {
        if (node.entries.keys.any { it !in TOP_FIELDS }) return true
        val correlation = node.entries["correlation"]
        if (correlation is JsonValue.Obj && correlation.entries.keys.any { it !in CORRELATION_FIELDS }) return true
        val provenance = node.entries["provenance"]
        if (provenance is JsonValue.Obj && provenance.entries.keys.any { it !in PROVENANCE_FIELDS }) return true
        val decision = node.entries["decision"] as? JsonValue.Obj
        if (decision != null) {
            if (decision.entries.keys.any { it !in DECISION_FIELDS }) return true
            val rec = decision.entries["recommendation"]
            if (rec is JsonValue.Obj && rec.entries.keys.any { it !in RECOMMENDATION_FIELDS }) return true
            val adm = decision.entries["admission"]
            if (adm is JsonValue.Obj && adm.entries.keys.any { it !in ADMISSION_FIELDS }) return true
            val binding = decision.entries["binding"]
            if (binding is JsonValue.Obj && binding.entries.keys.any { it !in BINDING_FIELDS }) return true
            val refusals = decision.entries["refusal_reasons"]
            if (refusals is JsonValue.Arr &&
                refusals.items.any { it is JsonValue.Obj && it.entries.keys.any { k -> k !in REFUSAL_FIELDS } }
            ) {
                return true
            }
        }
        return false
    }

    /** Scans the schema-declared `safe_text` slots: `decision.execution_blockers[]` and refusal `detail`. */
    private fun containsPrivacyLeak(node: JsonValue.Obj): Boolean {
        val decision = node.entries["decision"] as? JsonValue.Obj ?: return false
        val blockers = decision.entries["execution_blockers"] as? JsonValue.Arr
        if (blockers != null) {
            for (item in blockers.items) {
                if (item is JsonValue.Str && !ReceiptRules.isSafeTextLenient(item.value)) return true
            }
        }
        val refusals = decision.entries["refusal_reasons"] as? JsonValue.Arr ?: return false
        for (item in refusals.items) {
            val detail = (item as? JsonValue.Obj)?.entries?.get("detail")
            if (detail is JsonValue.Str && !ReceiptRules.isSafeTextLenient(detail.value)) return true
        }
        return false
    }

    private fun validateStructure(root: JsonValue.Obj, receiptId: String?): Result {
        fun reject(detail: String) = Result.Reject(DecisionReceiptRejectionCode.SCHEMA, detail, receiptId)
        if (!root.entries.keys.containsAll(TOP_FIELDS)) return reject("missing_top_field")
        val receiptIdValue = (root.entries["receipt_id"] as? JsonValue.Str)?.value
            ?: return reject("receipt_id")
        if (!ReceiptRules.isIdentifier(receiptIdValue)) return reject("receipt_id")

        val corr = root.entries["correlation"] as? JsonValue.Obj ?: return reject("correlation")
        if (!corr.entries.keys.containsAll(CORRELATION_FIELDS)) return reject("correlation_missing")
        val projectId = (corr.entries["project_id"] as? JsonValue.Str)?.value ?: return reject("project_id")
        val runId = (corr.entries["run_id"] as? JsonValue.Str)?.value ?: return reject("run_id")
        val taskId = (corr.entries["task_id"] as? JsonValue.Str)?.value ?: return reject("task_id")
        val dispatchId = (corr.entries["dispatch_id"] as? JsonValue.Str)?.value ?: return reject("dispatch_id")
        if (listOf(projectId, runId, taskId, dispatchId).any { !ReceiptRules.isIdentifier(it) }) {
            return reject("correlation_identifier")
        }
        val sequence = (corr.entries["sequence"] as? JsonValue.IntNum)?.value ?: return reject("sequence")
        if (sequence < 1 || sequence > 1_000_000) return reject("sequence_range")
        val parentReceiptId = when (val raw = corr.entries["parent_receipt_id"]) {
            is JsonValue.Null -> null
            is JsonValue.Str -> raw.value
            else -> return reject("parent_receipt_id")
        }
        val parentDigest = when (val raw = corr.entries["parent_digest"]) {
            is JsonValue.Null -> null
            is JsonValue.Str -> raw.value
            else -> return reject("parent_digest")
        }
        if (parentReceiptId != null && !ReceiptRules.isIdentifier(parentReceiptId)) return reject("parent_receipt_id")
        if (parentDigest != null && !ReceiptRules.isSha256(parentDigest)) return reject("parent_digest")
        if (sequence == 1L && (parentReceiptId != null || parentDigest != null)) return reject("sequence1_parent")
        if (sequence >= 2L && (parentReceiptId == null || parentDigest == null)) return reject("sequence2_parent")

        val issuedAt = (root.entries["issued_at"] as? JsonValue.Str)?.value ?: return reject("issued_at")
        val expiresAt = (root.entries["expires_at"] as? JsonValue.Str)?.value ?: return reject("expires_at")
        if (!ReceiptRules.isRfc3339Shape(issuedAt) || !ReceiptRules.isRfc3339Shape(expiresAt)) return reject("timestamp_shape")

        val status = (root.entries["status"] as? JsonValue.Str)?.value
            ?.let { ReceiptStatus.fromWire(it) } ?: return reject("status")
        val revokedRaw = root.entries["revoked_at"]
        val revokedAt = when (revokedRaw) {
            is JsonValue.Null -> null
            is JsonValue.Str -> revokedRaw.value.also { if (!ReceiptRules.isRfc3339Shape(it)) return reject("revoked_at") }
            else -> return reject("revoked_at")
        }
        if (status == ReceiptStatus.REVOKED && revokedAt == null) return reject("revoked_requires_time")
        if (status == ReceiptStatus.ACTIVE && revokedAt != null) return reject("active_forbids_revoked_at")

        val prov = root.entries["provenance"] as? JsonValue.Obj ?: return reject("provenance")
        if (!prov.entries.keys.containsAll(PROVENANCE_FIELDS)) return reject("provenance_missing")
        val tier = (prov.entries["tier"] as? JsonValue.Str)?.value
            ?.let { ReceiptProvenanceTier.fromWire(it) } ?: return reject("tier")
        val issuer = (prov.entries["issuer"] as? JsonValue.Str)?.value ?: return reject("issuer")
        if (!ReceiptRules.isIdentifier(issuer)) return reject("issuer")
        val policyRef = when (val raw = prov.entries["policy_ref"]) {
            is JsonValue.Null -> null
            is JsonValue.Str -> raw.value
            else -> return reject("policy_ref")
        }
        val brokerId = when (val raw = prov.entries["broker_id"]) {
            is JsonValue.Null -> null
            is JsonValue.Str -> raw.value
            else -> return reject("broker_id")
        }
        val brokerDigest = when (val raw = prov.entries["broker_digest"]) {
            is JsonValue.Null -> null
            is JsonValue.Str -> raw.value
            else -> return reject("broker_digest")
        }
        if (policyRef != null && !ReceiptRules.isIdentifier(policyRef)) return reject("policy_ref")
        if (brokerId != null && !ReceiptRules.isIdentifier(brokerId)) return reject("broker_id")
        if (brokerDigest != null && !ReceiptRules.isSha256(brokerDigest)) return reject("broker_digest")
        if (tier == ReceiptProvenanceTier.POLICY && policyRef == null) return reject("policy_requires_ref")

        val digest = (root.entries["digest"] as? JsonValue.Str)?.value ?: return reject("digest")
        if (!ReceiptRules.isSha256(digest)) return reject("digest_shape")

        val decision = root.entries["decision"] as? JsonValue.Obj ?: return reject("decision")
        val decisionParsed = try {
            parseDecision(decision)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return reject("decision_shape")
        if (decisionParsed.binding != null && !isAllowedBinding(decisionParsed.binding)) return reject("binding_pair")
        if (decisionParsed.binding == null && decisionParsed.executionAllowed) {
            return reject("binding_missing_for_allowed")
        }

        val issuedInstant = ReceiptRules.parseInstantOrNull(issuedAt)
        val expiresInstant = ReceiptRules.parseInstantOrNull(expiresAt)
        if (issuedInstant != null && expiresInstant != null && !expiresInstant.isAfter(issuedInstant)) {
            return Result.WindowInverted(
                receiptId = receiptIdValue,
                projectId = projectId,
                runId = runId,
                taskId = taskId,
                detail = "window_inverted",
            )
        }
        val receipt = try {
            DecisionReceipt(
                receiptId = receiptIdValue,
                correlation = ReceiptCorrelation(
                    projectId, runId, taskId, dispatchId, sequence.toInt(), parentReceiptId, parentDigest,
                ),
                issuedAt = issuedAt,
                expiresAt = expiresAt,
                status = status,
                revokedAt = revokedAt,
                provenance = ReceiptProvenance(tier, issuer, policyRef, brokerId, brokerDigest),
                digest = digest,
                decision = decisionParsed,
            )
        } catch (_: IllegalArgumentException) {
            return reject("invariant_violation")
        }
        val recomputed = computeDigest(root)
        val matches = recomputed == digest
        return Result.Ok(receipt, root, matches)
    }

    /**
     * Parses `decision` including nested objects. Unknown/extra keys, wrong types, bad enums and
     * structural gate failures all return null so the caller maps them to `schema`.
     */
    private fun parseDecision(decision: JsonValue.Obj): ReceiptDecision? {
        if (!decision.entries.keys.containsAll(DECISION_FIELDS)) return null
        if (decision.entries.keys.any { it !in DECISION_FIELDS }) return null
        val rec = decision.entries["recommendation"] as? JsonValue.Obj ?: return null
        if (rec.entries.keys.any { it !in RECOMMENDATION_FIELDS }) return null
        val recStatus = (rec.entries["status"] as? JsonValue.Str)?.value
            ?.let { ReceiptRecommendationStatus.fromWire(it) } ?: return null
        val recBasis = (rec.entries["basis"] as? JsonValue.Str)?.value
            ?.let { ReceiptRecommendationBasis.fromWire(it) } ?: return null
        val adm = decision.entries["admission"] as? JsonValue.Obj ?: return null
        if (adm.entries.keys.any { it !in ADMISSION_FIELDS }) return null
        val admStatus = (adm.entries["status"] as? JsonValue.Str)?.value
            ?.let { ReceiptAdmissionStatus.fromWire(it) } ?: return null
        val shortfall = (adm.entries["shortfall"] as? JsonValue.IntNum)?.value ?: return null
        if (shortfall < 0 || shortfall > 8) return null
        val executionAllowed = (decision.entries["execution_allowed"] as? JsonValue.Bool)?.value ?: return null
        val blockersRaw = decision.entries["execution_blockers"] as? JsonValue.Arr ?: return null
        val blockers = blockersRaw.items.map { item ->
            val text = (item as? JsonValue.Str)?.value ?: return null
            if (!ReceiptRules.isSafeText(text)) return null
            text
        }
        if (blockers.size != blockers.toSet().size) return null
        val refusalRaw = decision.entries["refusal_reasons"] as? JsonValue.Arr ?: return null
        val refusals = refusalRaw.items.map { item ->
            val obj = item as? JsonValue.Obj ?: return null
            if (!obj.entries.keys.containsAll(REFUSAL_FIELDS)) return null
            if (obj.entries.keys.any { it !in REFUSAL_FIELDS }) return null
            val code = (obj.entries["code"] as? JsonValue.Str)?.value ?: return null
            if (code !in REFUSAL_CODES) return null
            val detailValue = obj.entries["detail"]
            val detail = when (detailValue) {
                is JsonValue.Null -> null
                is JsonValue.Str -> detailValue.value.also { if (!ReceiptRules.isSafeText(it)) return null }
                else -> return null
            }
            ReceiptRefusal(code, detail)
        }
        val bindingRaw = decision.entries["binding"]
        val binding = when (bindingRaw) {
            is JsonValue.Null -> null
            is JsonValue.Obj -> parseBinding(bindingRaw)
            else -> return null
        }
        // Structural gates from schema if/then.
        if (executionAllowed) {
            if (admStatus != ReceiptAdmissionStatus.ADMITTED || shortfall != 0L) return null
            if (blockers.isNotEmpty() || binding == null || refusals.isNotEmpty()) return null
        }
        if (admStatus == ReceiptAdmissionStatus.REJECTED || admStatus == ReceiptAdmissionStatus.WAIT) {
            if (executionAllowed || binding != null || refusals.isEmpty()) return null
        }
        // Contradictory admission combinations are schema failures, even if the if/then allows them.
        if (admStatus == ReceiptAdmissionStatus.ADMITTED) {
            if (shortfall != 0L) return null
            if (!executionAllowed && blockers.isEmpty() && refusals.isEmpty()) return null
        }
        return ReceiptDecision(
            recommendation = ReceiptRecommendation(recStatus, recBasis),
            admission = ReceiptAdmission(admStatus, shortfall.toInt()),
            executionAllowed = executionAllowed,
            executionBlockers = blockers,
            binding = binding,
            refusalReasons = refusals,
        )
    }

    private fun parseBinding(obj: JsonValue.Obj): ReceiptBinding? {
        if (!obj.entries.keys.containsAll(BINDING_FIELDS)) return null
        if (obj.entries.keys.any { it !in BINDING_FIELDS }) return null
        val clientWire = (obj.entries["client"] as? JsonValue.Str)?.value ?: return null
        val client = ReceiptClient.entries.firstOrNull { it.wire == clientWire } ?: return null
        val model = (obj.entries["model"] as? JsonValue.Str)?.value ?: return null
        if (model != "gpt-6.3-astra" && model != "gemini-4-neon" && model != "gemini-helium") return null
        val effort = (obj.entries["effort"] as? JsonValue.Str)?.value ?: return null
        if (effort != "medium" && effort != "high" && effort != "xhigh" && effort != "max") return null
        val pool = (obj.entries["pool"] as? JsonValue.Str)?.value ?: return null
        if (pool != "codex" && pool != "agy") return null
        val vendor = (obj.entries["vendor"] as? JsonValue.Str)?.value ?: return null
        if (vendor != "openai" && vendor != "google") return null
        val noExtra = (obj.entries["no_extra_charge"] as? JsonValue.Bool)?.value ?: return null
        val wallet = (obj.entries["wallet"] as? JsonValue.Bool)?.value ?: return null
        if (!noExtra || wallet) return null
        return ReceiptBinding(client, model, effort, pool, vendor, noExtra, wallet)
    }

    private fun isAllowedBinding(binding: ReceiptBinding): Boolean = when (binding.client) {
        ReceiptClient.CODEX -> binding.model == "gpt-6.3-astra" && binding.pool == "codex" && binding.vendor == "openai"
        ReceiptClient.AGY -> (binding.model == "gemini-4-neon" || binding.model == "gemini-helium") &&
            binding.pool == "agy" && binding.vendor == "google" && binding.effort != "max"
    }

    /** Recomputes `digest` over the object with the `digest` key removed using canonical JSON. */
    fun computeDigest(root: JsonValue.Obj): String {
        val withoutDigest = LinkedHashMap<String, JsonValue>()
        for ((key, value) in root.entries) {
            if (key != "digest") withoutDigest[key] = value
        }
        val canonical = CanonicalJson.encode(JsonValue.Obj(withoutDigest))
        val hex = ReceiptRules.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
        return "sha256:$hex"
    }
}

/**
 * Pure offline verifier. Decodes the receipt, runs the `correlation-v1` ordered semantic gates
 * (steps 3-11), then the `decision-receipt/v1` recommendation gate and local action binding.
 * Fail-closed: every failure maps to a [DecisionReceiptRejectionCode], never throws.
 */
object DecisionReceiptV1ConsumerContract {
    /** Digest of the locked `manifest.json`; consumers compare this against their recorded anchor. */
    fun manifestSha256(): String = DECISION_RECEIPT_V1_MANIFEST_SHA256

    /**
     * Canonical JSON encoding used for digest recomputation. Rejects non-finite numbers such as
     * `1e309` and any numeric form that cannot be emitted losslessly.
     */
    fun canonicalJson(receiptJson: String): String {
        val parsed = try {
            StrictJsonParser.parse(receiptJson)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("malformed_json")
        }
        return CanonicalJson.encode(parsed)
    }

    /**
     * Canonical parameter digest for the local action request. Parameters are encoded as a
     * canonical JSON object, so no delimiter collision is possible between key/value bytes.
     */
    fun canonicalParamsSha256(parameters: Map<String, String>): String {
        require(parameters.keys.all { ReceiptRules.isSafeTextLenient(it) }) { "parameter key not safe" }
        require(parameters.values.all { ReceiptRules.isSafeTextLenient(it) }) { "parameter value not safe" }
        val json = JsonValue.Obj(parameters.mapValuesTo(LinkedHashMap()) { JsonValue.Str(it.value) })
        val canonical = CanonicalJson.encode(json)
        return "sha256:" + ReceiptRules.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
    }

    /**
     * Verifies one receipt against the trusted reader context. On acceptance the outcome is at
     * most [ReceiptDisposition.READ_ONLY_PROJECTION] unless [ReceiptContext.backendEnforced] is
     * true and the receipt grants `execution_allowed`. Does not mutate any ledger.
     */
    fun verify(receiptJson: String, context: ReceiptContext): DecisionReceiptOutcome =
        verifyDecoded(DecisionReceiptDecoder.decode(receiptJson), context)

    @JvmSynthetic
    internal fun verifyDecoded(
        decoded: DecisionReceiptDecoder.Result,
        context: ReceiptContext,
    ): DecisionReceiptOutcome {
        when (decoded) {
            is DecisionReceiptDecoder.Result.Reject ->
                return DecisionReceiptOutcome.Rejected(decoded.receiptId, decoded.code, decoded.detail)
            is DecisionReceiptDecoder.Result.WindowInverted -> {
                if (decoded.projectId != context.projectId ||
                    decoded.runId != context.runId ||
                    decoded.taskId != context.taskId
                ) {
                    return DecisionReceiptOutcome.Rejected(
                        decoded.receiptId,
                        DecisionReceiptRejectionCode.CROSS_TASK,
                        "correlation_mismatch",
                    )
                }
                return DecisionReceiptOutcome.Rejected(
                    decoded.receiptId,
                    DecisionReceiptRejectionCode.OUT_OF_ORDER,
                    decoded.detail,
                )
            }
            is DecisionReceiptDecoder.Result.Ok -> Unit
        }
        val ok = decoded as DecisionReceiptDecoder.Result.Ok
        val receipt = ok.receipt
        val receiptId = receipt.receiptId
        fun reject(code: DecisionReceiptRejectionCode, detail: String) =
            DecisionReceiptOutcome.Rejected(receiptId, code, detail)

        // Step 3: cross_task.
        if (receipt.correlation.projectId != context.projectId ||
            receipt.correlation.runId != context.runId ||
            receipt.correlation.taskId != context.taskId
        ) {
            return reject(DecisionReceiptRejectionCode.CROSS_TASK, "correlation_mismatch")
        }

        // Step 4: legal calendar timestamps for receipt + trusted now (fail-closed, no crash).
        val issued = ReceiptRules.parseInstantOrNull(receipt.issuedAt)
            ?: return reject(DecisionReceiptRejectionCode.SCHEMA, "issued_at_invalid")
        val expires = ReceiptRules.parseInstantOrNull(receipt.expiresAt)
            ?: return reject(DecisionReceiptRejectionCode.SCHEMA, "expires_at_invalid")
        val revoked = receipt.revokedAt?.let { ReceiptRules.parseInstantOrNull(it) }
        if (receipt.revokedAt != null && revoked == null) {
            return reject(DecisionReceiptRejectionCode.SCHEMA, "revoked_at_invalid")
        }
        val now = ReceiptRules.parseInstantOrNull(context.now)
            ?: return reject(DecisionReceiptRejectionCode.SCHEMA, "now_invalid")

        // Step 5: out_of_order.
        if (!expires.isAfter(issued)) return reject(DecisionReceiptRejectionCode.OUT_OF_ORDER, "window_inverted")
        if (issued.isAfter(now)) return reject(DecisionReceiptRejectionCode.OUT_OF_ORDER, "issued_in_future")
        if (receipt.correlation.sequence != context.lastSequence + 1) {
            return reject(DecisionReceiptRejectionCode.OUT_OF_ORDER, "sequence_mismatch")
        }

        // Step 6: replay (also distinguish cross-device / cross-target / cross-scope / param reuse).
        val priorFingerprint = context.consumed[receiptId]
        if (priorFingerprint != null) {
            val code = classifyReuse(priorFingerprint, context)
            return reject(code, "receipt_already_consumed")
        }

        // Step 7: expired.
        if (!now.isBefore(expires)) return reject(DecisionReceiptRejectionCode.EXPIRED, "now_at_or_after_expiry")

        // Step 8: revoked.
        if (receipt.status == ReceiptStatus.REVOKED || receipt.revokedAt != null) {
            return reject(DecisionReceiptRejectionCode.REVOKED, "receipt_revoked")
        }

        // Step 9: broken_chain.
        val parentId = receipt.correlation.parentReceiptId
        if (receipt.correlation.sequence == 1) {
            if (parentId != null || receipt.correlation.parentDigest != null) {
                return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "sequence1_has_parent")
            }
        } else {
            if (parentId == null || receipt.correlation.parentDigest == null) {
                return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "missing_parent")
            }
            if (parentId == receiptId) return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "self_loop")
            val knownDigest = context.parents[parentId]
                ?: return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "unknown_parent")
            if (knownDigest != receipt.correlation.parentDigest) {
                return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "parent_digest_mismatch")
            }
            if (context.lastReceiptId != null && context.lastReceiptId != parentId) {
                return reject(DecisionReceiptRejectionCode.BROKEN_CHAIN, "chain_fork")
            }
        }

        // Step 10: broker_spoof.
        val provenance = receipt.provenance
        if (provenance.tier != ReceiptProvenanceTier.BROKER &&
            (provenance.brokerId != null || provenance.brokerDigest != null)
        ) {
            return reject(DecisionReceiptRejectionCode.BROKER_SPOOF, "non_broker_carries_broker_identity")
        }
        if (provenance.tier == ReceiptProvenanceTier.BROKER) {
            val brokerId = provenance.brokerId
                ?: return reject(DecisionReceiptRejectionCode.BROKER_SPOOF, "broker_identity_missing")
            val trustedDigest = context.trustedBrokers[brokerId]
                ?: return reject(DecisionReceiptRejectionCode.BROKER_SPOOF, "untrusted_broker")
            if (provenance.brokerDigest != trustedDigest) {
                return reject(DecisionReceiptRejectionCode.BROKER_SPOOF, "broker_digest_mismatch")
            }
        }

        // Step 11: digest_mismatch (never trust self-reported digest).
        if (!decoded.digestMatches) {
            return reject(DecisionReceiptRejectionCode.DIGEST_MISMATCH, "digest_recompute_failed")
        }

        // decision-receipt/v1: execution_allowed requires recommendation recommended.
        val decision = receipt.decision
        if (decision.executionAllowed && decision.recommendation.status != ReceiptRecommendationStatus.RECOMMENDED) {
            return reject(DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED, "not_recommended")
        }

        // Local action-binding guard: effect must stay within the pinned scope.
        val bindingCheck = validateActionBinding(receipt, context)
        if (bindingCheck != null) return bindingCheck

        // Read-only boundary: hard-capped by DecisionReceiptServerBoundary.BACKEND_ENFORCED, which
        // stays false. Even a caller passing backendEnforced=true with a permissive verifier can
        // never obtain EXECUTION_RELEASED while the server boundary is unproven.
        val attested = backendAttested(receipt, context, DecisionReceiptServerBoundary.BACKEND_ENFORCED)
        return if (decision.executionAllowed && attested) {
            DecisionReceiptOutcome.ExecutionReleased.release(receipt, "server-enforced:${receipt.digest}")
        } else {
            DecisionReceiptOutcome.ReadOnlyProjection(receipt, backendEnforced = attested)
        }
    }

    /**
     * Single gate for execution release. [boundaryEnforced] is hard-wired to
     * [DecisionReceiptServerBoundary.BACKEND_ENFORCED] in production; the parameter exists only
     * so internal tests can exercise the verifier path for a future server-enforced boundary.
     */
    @JvmSynthetic
    internal fun backendAttested(
        receipt: DecisionReceipt,
        context: ReceiptContext,
        boundaryEnforced: Boolean,
    ): Boolean = boundaryEnforced &&
        context.backendEnforced &&
        context.backendVerifier?.isServerEnforced(receipt) == true

    private fun validateActionBinding(
        receipt: DecisionReceipt,
        context: ReceiptContext,
    ): DecisionReceiptOutcome.Rejected? {
        fun reject(code: DecisionReceiptRejectionCode, detail: String) =
            DecisionReceiptOutcome.Rejected(receipt.receiptId, code, detail)
        if (context.deviceId.isBlank() || context.hostId.isBlank()) {
            return reject(DecisionReceiptRejectionCode.TARGET_MISMATCH, "missing_device_or_host")
        }
        if (context.target.isBlank()) return reject(DecisionReceiptRejectionCode.TARGET_MISMATCH, "missing_target")
        if (context.actionScope.isBlank()) return reject(DecisionReceiptRejectionCode.CROSS_SCOPE, "missing_scope")
        if (!ReceiptRules.isSha256(context.paramsSha256)) {
            return reject(DecisionReceiptRejectionCode.ACTION_MISMATCH, "params_digest_malformed")
        }
        if (receipt.decision.executionAllowed && receipt.decision.binding == null) {
            return reject(DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED, "binding_missing")
        }
        return null
    }

    private fun classifyReuse(prior: String, context: ReceiptContext): DecisionReceiptRejectionCode {
        // Format: device|host|target|scope|impactLevel|paramsSha256
        val parts = prior.split("|")
        if (parts.size != 6) return DecisionReceiptRejectionCode.REPLAY
        return when {
            parts[0] != context.deviceId -> DecisionReceiptRejectionCode.CROSS_DEVICE
            parts[1] != context.hostId || parts[2] != context.target ->
                DecisionReceiptRejectionCode.TARGET_MISMATCH
            parts[3] != context.actionScope -> DecisionReceiptRejectionCode.CROSS_SCOPE
            parts[4] != context.impactLevel -> DecisionReceiptRejectionCode.CROSS_SCOPE
            parts[5] != context.paramsSha256 -> DecisionReceiptRejectionCode.ACTION_MISMATCH
            else -> DecisionReceiptRejectionCode.REPLAY
        }
    }

    @JvmSynthetic
    internal fun classifyReuseForLedger(prior: String, context: ReceiptContext): DecisionReceiptRejectionCode =
        classifyReuse(prior, context)

    @JvmSynthetic
    internal fun consumptionFingerprint(
        deviceId: String,
        hostId: String,
        target: String,
        actionScope: String,
        impactLevel: String,
        paramsSha256: String,
    ): String = "$deviceId|$hostId|$target|$actionScope|$impactLevel|$paramsSha256"
}

/**
 * Pure JVM single-use ledger for one task context. Each accepted receipt id is recorded at most
 * once with the device/host/target/scope/params fingerprint it was consumed under, so a second
 * submission of the same approval can never effect the original action twice. Rejected receipts
 * leave the ledger untouched; duplicate or replayed submissions return the same rejection and
 * cause zero side effects.
 */
class DecisionReceiptLedger private constructor(
    val projectId: String,
    val runId: String,
    val taskId: String,
) {
    init {
        require(ReceiptRules.isIdentifier(projectId)) { "projectId must be an identifier" }
        require(ReceiptRules.isIdentifier(runId)) { "runId must be an identifier" }
        require(ReceiptRules.isIdentifier(taskId)) { "taskId must be an identifier" }
    }

    private val lock = Any()
    private val consumedEntries = LinkedHashMap<String, String>()
    private val parentEntries = LinkedHashMap<String, String>()
    private val brokerEntries = LinkedHashMap<String, String>()
    private var lastSequenceValue: Int = 0
    private var lastReceiptIdValue: String? = null

    val consumed: Map<String, String> get() =
        synchronized(lock) { Collections.unmodifiableMap(LinkedHashMap(consumedEntries)) }
    val parents: Map<String, String> get() =
        synchronized(lock) { Collections.unmodifiableMap(LinkedHashMap(parentEntries)) }
    val trustedBrokers: Map<String, String> get() =
        synchronized(lock) { Collections.unmodifiableMap(LinkedHashMap(brokerEntries)) }
    val lastSequence: Int get() = synchronized(lock) { lastSequenceValue }
    val lastReceiptId: String? get() = synchronized(lock) { lastReceiptIdValue }

    /** Records a trusted broker anchor before verification of a broker-tier receipt. */
    fun trustBroker(brokerId: String, brokerDigest: String) {
        require(ReceiptRules.isIdentifier(brokerId)) { "brokerId must be an identifier" }
        require(ReceiptRules.isSha256(brokerDigest)) { "brokerDigest must be sha256" }
        synchronized(lock) {
            val existing = brokerEntries[brokerId]
            require(existing == null || existing == brokerDigest) { "broker anchor conflict for $brokerId" }
            brokerEntries[brokerId] = brokerDigest
        }
    }

    /** Records a consumed parent digest; a conflicting digest for the same id is rejected. */
    fun recordParent(parentReceiptId: String, parentDigest: String) {
        require(ReceiptRules.isIdentifier(parentReceiptId)) { "parentReceiptId must be an identifier" }
        require(ReceiptRules.isSha256(parentDigest)) { "parentDigest must be sha256" }
        synchronized(lock) {
            val existing = parentEntries[parentReceiptId]
            require(existing == null || existing == parentDigest) {
                "parent digest conflict for $parentReceiptId"
            }
            parentEntries[parentReceiptId] = parentDigest
        }
    }

    /** Marks a receipt id as externally consumed by another participant in this task. */
    fun markSeenExternally(receiptId: String) {
        require(ReceiptRules.isIdentifier(receiptId)) { "receiptId must be an identifier" }
        synchronized(lock) { consumedEntries.putIfAbsent(receiptId, "") }
    }

    fun contextFor(
        deviceId: String,
        hostId: String,
        target: String,
        actionScope: String,
        impactLevel: String,
        paramsSha256: String,
        now: String,
        backendEnforced: Boolean = DecisionReceiptServerBoundary.BACKEND_ENFORCED,
        backendVerifier: BackendEnforcementVerifier? = null,
    ): ReceiptContext = synchronized(lock) {
        ReceiptContext(
            projectId = projectId,
            runId = runId,
            taskId = taskId,
            now = now,
            lastSequence = lastSequenceValue,
            consumed = consumedEntries.toMap(),
            parents = parentEntries.toMap(),
            trustedBrokers = brokerEntries.toMap(),
            lastReceiptId = lastReceiptIdValue,
            deviceId = deviceId,
            hostId = hostId,
            target = target,
            actionScope = actionScope,
            impactLevel = impactLevel,
            paramsSha256 = paramsSha256,
            backendEnforced = backendEnforced,
            backendVerifier = backendVerifier,
        )
    }

    /**
     * Verifies and, on acceptance, atomically records consumption under one lock. The ledger's own
     * `lastSequence`/`lastReceiptId` are the sole authority: a caller context that disagrees with
     * them (stale sequence, foreign task, rewound id) is rejected before any verification can
     * consume or roll state back. Rejections mutate nothing.
     */
    fun submit(receiptJson: String, context: ReceiptContext): DecisionReceiptOutcome = synchronized(lock) {
        // Decode + structural checks first so schema failures are never masked by replay.
        val decoded = DecisionReceiptDecoder.decode(receiptJson)
        when (decoded) {
            is DecisionReceiptDecoder.Result.Reject ->
                return DecisionReceiptOutcome.Rejected(decoded.receiptId, decoded.code, decoded.detail)
            is DecisionReceiptDecoder.Result.WindowInverted -> {
                if (decoded.projectId != projectId || decoded.runId != runId || decoded.taskId != taskId) {
                    return DecisionReceiptOutcome.Rejected(
                        decoded.receiptId,
                        DecisionReceiptRejectionCode.CROSS_TASK,
                        "ledger_task_mismatch",
                    )
                }
                return DecisionReceiptOutcome.Rejected(
                    decoded.receiptId,
                    DecisionReceiptRejectionCode.OUT_OF_ORDER,
                    decoded.detail,
                )
            }
            is DecisionReceiptDecoder.Result.Ok -> Unit
        }
        val ok2 = decoded
        val receipt = ok2.receipt
        if (receipt.correlation.projectId != projectId ||
            receipt.correlation.runId != runId ||
            receipt.correlation.taskId != taskId
        ) {
            return DecisionReceiptOutcome.Rejected(
                receipt.receiptId,
                DecisionReceiptRejectionCode.CROSS_TASK,
                "ledger_task_mismatch",
            )
        }
        // Caller context must agree with the ledger's locked task and authoritative chain state.
        if (context.projectId != projectId || context.runId != runId || context.taskId != taskId) {
            return DecisionReceiptOutcome.Rejected(
                receipt.receiptId,
                DecisionReceiptRejectionCode.CROSS_TASK,
                "context_task_mismatch",
            )
        }
        // Digest must be recomputed before replay lookup so tampering is never masked as replay.
        if (!ok2.digestMatches) {
            return DecisionReceiptOutcome.Rejected(
                receipt.receiptId,
                DecisionReceiptRejectionCode.DIGEST_MISMATCH,
                "digest_recompute_failed",
            )
        }
        val prior = consumedEntries[receipt.receiptId]
        if (prior != null) {
            return DecisionReceiptOutcome.Rejected(
                receipt.receiptId,
                DecisionReceiptV1ConsumerContract.classifyReuseForLedger(prior, context),
                "receipt_already_consumed",
            )
        }
        if (context.lastSequence != lastSequenceValue || context.lastReceiptId != lastReceiptIdValue) {
            return DecisionReceiptOutcome.Rejected(
                receipt.receiptId,
                DecisionReceiptRejectionCode.OUT_OF_ORDER,
                "context_chain_state_mismatch",
            )
        }
        // Never trust caller-supplied trustedBrokers/parents/consumed: verification runs against
        // the ledger's own authoritative snapshot taken under this lock.
        val authoritative = context.copy(
            lastSequence = lastSequenceValue,
            lastReceiptId = lastReceiptIdValue,
            consumed = consumedEntries.toMap(),
            parents = parentEntries.toMap(),
            trustedBrokers = brokerEntries.toMap(),
        )
        val outcome = DecisionReceiptV1ConsumerContract.verifyDecoded(decoded, authoritative)
        if (outcome is DecisionReceiptOutcome.Rejected) return outcome
        val accepted = when (outcome) {
            is DecisionReceiptOutcome.ReadOnlyProjection -> outcome.receipt
            is DecisionReceiptOutcome.ExecutionReleased -> outcome.receipt
            is DecisionReceiptOutcome.Rejected -> error("unreachable")
        }
        val fingerprint = DecisionReceiptV1ConsumerContract.consumptionFingerprint(
            context.deviceId,
            context.hostId,
            context.target,
            context.actionScope,
            context.impactLevel,
            context.paramsSha256,
        )
        consumedEntries[accepted.receiptId] = fingerprint
        parentEntries[accepted.receiptId] = accepted.digest
        lastSequenceValue = accepted.correlation.sequence
        lastReceiptIdValue = accepted.receiptId
        outcome
    }

    companion object {
        fun create(projectId: String, runId: String, taskId: String): DecisionReceiptLedger =
            DecisionReceiptLedger(projectId, runId, taskId)
    }
}
