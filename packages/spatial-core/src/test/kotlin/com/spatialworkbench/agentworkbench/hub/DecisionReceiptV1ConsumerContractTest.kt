package com.spatialworkbench.agentworkbench.hub

import java.lang.reflect.Modifier
import java.util.Random
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionReceiptV1ConsumerContractTest {
    private val admittedTemplate = """
        {
          "schema_version": "agentos.correlation/v1",
          "contract": "decision-receipt/v1",
          "receipt_id": "rcpt-positive-admitted",
          "correlation": {
            "project_id": "proj-synthetic-alpha",
            "run_id": "run-synthetic-0001",
            "task_id": "task-synthetic-0001",
            "dispatch_id": "dispatch-synthetic-0001",
            "sequence": 1,
            "parent_receipt_id": null,
            "parent_digest": null
          },
          "issued_at": "2027-01-15T11:00:00Z",
          "expires_at": "2027-01-15T13:00:00Z",
          "status": "active",
          "revoked_at": null,
          "provenance": {
            "tier": "broker",
            "issuer": "issuer-synthetic-0001",
            "policy_ref": null,
            "broker_id": "broker-synthetic-0001",
            "broker_digest": "sha256:1111111111111111111111111111111111111111111111111111111111111111"
          },
          "decision": {
            "recommendation": {"status": "recommended", "basis": "screened"},
            "admission": {"status": "admitted", "shortfall": 0},
            "execution_allowed": true,
            "execution_blockers": [],
            "binding": {
              "client": "codex",
              "model": "gpt-6.3-astra",
              "effort": "xhigh",
              "pool": "codex",
              "vendor": "openai",
              "no_extra_charge": true,
              "wallet": false
            },
            "refusal_reasons": []
          }
        }
    """.trimIndent()

    private val rejectedTemplate = """
        {
          "schema_version": "agentos.correlation/v1",
          "contract": "decision-receipt/v1",
          "receipt_id": "rcpt-positive-rejected",
          "correlation": {
            "project_id": "proj-synthetic-alpha",
            "run_id": "run-synthetic-0001",
            "task_id": "task-synthetic-0001",
            "dispatch_id": "dispatch-synthetic-0001",
            "sequence": 1,
            "parent_receipt_id": null,
            "parent_digest": null
          },
          "issued_at": "2027-01-15T11:00:00Z",
          "expires_at": "2027-01-15T13:00:00Z",
          "status": "active",
          "revoked_at": null,
          "provenance": {
            "tier": "policy",
            "issuer": "issuer-synthetic-0002",
            "policy_ref": "policy-synthetic-0001",
            "broker_id": null,
            "broker_digest": null
          },
          "decision": {
            "recommendation": {"status": "recommended", "basis": "screened"},
            "admission": {"status": "rejected", "shortfall": 2},
            "execution_allowed": false,
            "execution_blockers": [],
            "binding": null,
            "refusal_reasons": [
              {"code": "admission_shortfall", "detail": "缺口 2 席，未获准入"}
            ]
          }
        }
    """.trimIndent()

    private val marketParams = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(
        mapOf("target" to "workspace/window/close", "title" to "Notes"),
    )

    // ---- canonical JSON test helpers ----

    private class TestObj : LinkedHashMap<String, Any?>()

    private fun toPlain(value: JsonValue): Any? = when (value) {
        is JsonValue.Obj -> TestObj().apply { for ((k, item) in value.entries) put(k, toPlain(item)) }
        is JsonValue.Arr -> value.items.map { toPlain(it) }
        is JsonValue.Str -> value.value
        is JsonValue.IntNum -> value.value
        is JsonValue.DecNum -> value.raw
        is JsonValue.Bool -> value.value
        is JsonValue.Null -> null
    }

    private fun toJson(value: Any?): JsonValue = when (value) {
        is Map<*, *> -> JsonValue.Obj(
            LinkedHashMap<String, JsonValue>().apply {
                for ((key, item) in value) put(key.toString(), toJson(item))
            },
        )
        is List<*> -> JsonValue.Arr(value.map { toJson(it) })
        is String -> JsonValue.Str(value)
        is Long -> JsonValue.IntNum(value)
        is Int -> JsonValue.IntNum(value.toLong())
        is Boolean -> JsonValue.Bool(value)
        null -> JsonValue.Null()
        else -> throw IllegalArgumentException("unsupported type ${value::class}")
    }

    private fun parsePlain(json: String): TestObj {
        val value = toPlain(StrictJsonParser.parse(json))
        if (value is TestObj) return value
        throw IllegalStateException("root is not an object")
    }

    private fun plainList(value: Any?): MutableList<Any?> {
        if (value !is List<*>) throw IllegalStateException("not an array")
        return MutableList(value.size) { index -> value[index] }
    }

    private fun encodePlain(root: Map<String, Any?>): String = CanonicalJson.encode(toJson(root))

    /** Adds a matching `digest` computed with the contract canonical JSON. */
    private fun seal(bodyWithoutDigest: Map<String, Any?>): String {
        val unsigned = LinkedHashMap(bodyWithoutDigest).apply { remove("digest") }
        val canonical = encodePlain(unsigned)
        val digest = "sha256:" + ReceiptRules.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
        return encodePlain(LinkedHashMap(unsigned).apply { put("digest", digest) })
    }

    private fun sealTemplate(template: String): String = seal(parsePlain(template))

    /** Flips the first hex digit of a sealed digest so shape stays valid but recompute differs. */
    private fun corruptDigest(sealed: String, flipUp: Boolean): String {
        val root = parsePlain(sealed)
        val digest = root["digest"] as String
        val hex = digest.removePrefix("sha256:")
        val first = hex.first()
        val replacement = if (flipUp) {
            if (first == '0') '1' else '0'
        } else {
            if (first == 'f') 'e' else 'f'
        }
        root["digest"] = "sha256:$replacement${hex.drop(1)}"
        return encodePlain(root)
    }

    private fun sealEdited(template: String, block: (MutableMap<String, Any?>) -> Unit): String {
        val root = parsePlain(template)
        block(root)
        return seal(root)
    }

    private fun MutableMap<String, Any?>.obj(key: String): MutableMap<String, Any?> {
        val value = get(key)
        if (value is TestObj) return value
        throw IllegalStateException("missing object $key")
    }

    private fun baseContext(
        now: String = "2027-01-15T12:00:00Z",
        lastSequence: Int = 0,
        consumed: Map<String, String> = emptyMap(),
        lastReceiptId: String? = null,
        deviceId: String = "pico-space-pro-01",
        hostId: String = "host-synthetic-01",
        target: String = "workspace/window/close",
        actionScope: String = "workspace.window.close",
        impactLevel: String = "low",
        paramsSha256: String = marketParams,
        backendEnforced: Boolean = DecisionReceiptServerBoundary.BACKEND_ENFORCED,
        backendVerifier: BackendEnforcementVerifier? = verifierScopedTo("rcpt-positive-admitted"),
        projectId: String = "proj-synthetic-alpha",
        runId: String = "run-synthetic-0001",
        taskId: String = "task-synthetic-0001",
    ): ReceiptContext = ReceiptContext(
        projectId = projectId,
        runId = runId,
        taskId = taskId,
        now = now,
        lastSequence = lastSequence,
        consumed = consumed,
        parents = mapOf(
            "rcpt-parent-00000001" to "sha256:2222222222222222222222222222222222222222222222222222222222222222",
            "rcpt-parent-00000002" to "sha256:4444444444444444444444444444444444444444444444444444444444444444",
        ),
        trustedBrokers = mapOf(
            "broker-synthetic-0001" to "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        ),
        lastReceiptId = lastReceiptId ?: if (lastSequence > 0) "rcpt-prior-00000001" else null,
        deviceId = deviceId,
        hostId = hostId,
        target = target,
        actionScope = actionScope,
        impactLevel = impactLevel,
        paramsSha256 = paramsSha256,
        backendEnforced = backendEnforced,
        backendVerifier = backendVerifier,
    )

    private fun verifierScopedTo(receiptId: String): BackendEnforcementVerifier =
        BackendEnforcementVerifier { receipt -> receipt.receiptId == receiptId }

    private fun assertRejected(outcome: DecisionReceiptOutcome, code: DecisionReceiptRejectionCode) {
        assertTrue("expected rejected but was $outcome", outcome is DecisionReceiptOutcome.Rejected)
        val rejected = outcome as DecisionReceiptOutcome.Rejected
        assertEquals(code, rejected.code)
        assertEquals(ReceiptDisposition.REJECTED, rejected.disposition)
        assertTrue(rejected.detail.isNotBlank())
    }

    private fun assertReadOnly(outcome: DecisionReceiptOutcome): DecisionReceiptOutcome.ReadOnlyProjection {
        assertTrue(
            "expected read-only projection but was $outcome",
            outcome is DecisionReceiptOutcome.ReadOnlyProjection,
        )
        val projection = outcome as DecisionReceiptOutcome.ReadOnlyProjection
        assertEquals(ReceiptDisposition.READ_ONLY_PROJECTION, projection.disposition)
        return projection
    }

    @Test
    fun manifestAnchorAndBackendGateAreFrozen() {
        assertEquals(
            "8072ed178afe822727dc8cb023e889f00a84228a5e5b44dd676bb3324f7fa80d",
            DecisionReceiptV1ConsumerContract.manifestSha256(),
        )
        assertFalse(
            "spatial-workbench keeps BACKEND_ENFORCED=false",
            DecisionReceiptServerBoundary.BACKEND_ENFORCED,
        )
        assertEquals("agentos.correlation/v1", CORRELATION_V1_SCHEMA_VERSION)
        assertEquals("decision-receipt/v1", DECISION_RECEIPT_V1_CONTRACT)
    }

    @Test
    fun positiveAdmittedIsReadOnlyProjectionUntilBackendProofExists() {
        val sealed = sealTemplate(admittedTemplate)
        val projection = assertReadOnly(DecisionReceiptV1ConsumerContract.verify(sealed, baseContext()))
        val receipt = projection.receipt
        assertEquals("rcpt-positive-admitted", receipt.receiptId)
        assertEquals(ReceiptProvenanceTier.BROKER, receipt.provenance.tier)
        assertTrue(receipt.decision.executionAllowed)
        assertFalse(projection.backendEnforced)
        assertEquals(ReceiptClient.CODEX, receipt.decision.binding?.client)
        assertEquals("gpt-6.3-astra", receipt.decision.binding?.model)
        assertEquals("xhigh", receipt.decision.binding?.effort)
        assertTrue(receipt.decision.binding!!.noExtraCharge)
        assertFalse(receipt.decision.binding!!.wallet)

        val withoutVerifier = DecisionReceiptV1ConsumerContract.verify(
            sealed,
            baseContext(backendEnforced = true, backendVerifier = null),
        )
        assertReadOnly(withoutVerifier)

        // BACKEND_ENFORCED is false: even backendEnforced=true plus a permissive verifier stays read-only.
        val capped = DecisionReceiptV1ConsumerContract.verify(
            sealed,
            baseContext(backendEnforced = true, backendVerifier = { true }),
        )
        val cappedProjection = assertReadOnly(capped)
        assertFalse(cappedProjection.backendEnforced)
    }

    @Test
    fun positiveRejectedNeverReleasesEvenWithBackendProof() {
        val sealed = sealTemplate(rejectedTemplate)
        val projection = assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(backendEnforced = true)),
        )
        val receipt = projection.receipt
        assertEquals(ReceiptAdmissionStatus.REJECTED, receipt.decision.admission.status)
        assertEquals(2, receipt.decision.admission.shortfall)
        assertFalse(receipt.decision.executionAllowed)
        assertNull(receipt.decision.binding)
        assertEquals("admission_shortfall", receipt.decision.refusalReasons.single().code)
        assertEquals("缺口 2 席，未获准入", receipt.decision.refusalReasons.single().detail)
        assertEquals(ReceiptProvenanceTier.POLICY, receipt.provenance.tier)
        assertEquals("policy-synthetic-0001", receipt.provenance.policyRef)
    }

    @Test
    fun positiveChainedLinksParentDigestAndAdvancesSequence() {
        val firstSealed = sealTemplate(admittedTemplate)
        val firstDigest = parsePlain(firstSealed)["digest"] as String
        val chained = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-positive-chained"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-positive-admitted"
            corr["parent_digest"] = firstDigest
        }
        val ledger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
        ledger.trustBroker(
            "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
        val first = ledger.submit(
            firstSealed,
            ledger.contextFor(
                "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
            ),
        )
        assertReadOnly(first)
        assertEquals(1, ledger.lastSequence)
        assertEquals("rcpt-positive-admitted", ledger.lastReceiptId)

        val second = ledger.submit(
            chained,
            ledger.contextFor(
                "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                "workspace.window.close", "low", marketParams, "2027-01-15T12:00:05Z",
            ),
        )
        val projection = assertReadOnly(second)
        assertEquals(2, projection.receipt.correlation.sequence)
        assertEquals("rcpt-positive-admitted", projection.receipt.correlation.parentReceiptId)
        assertEquals(firstDigest, projection.receipt.correlation.parentDigest)
        assertEquals(2, ledger.lastSequence)
        assertEquals("rcpt-positive-chained", ledger.lastReceiptId)
        assertEquals(setOf("rcpt-positive-admitted", "rcpt-positive-chained"), ledger.consumed.keys)
    }

    @Test
    fun crossProjectRunTaskAreRejected() {
        val sealed = sealTemplate(admittedTemplate)
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(taskId = "task-synthetic-0002")),
            DecisionReceiptRejectionCode.CROSS_TASK,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(runId = "run-synthetic-0002")),
            DecisionReceiptRejectionCode.CROSS_TASK,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(projectId = "proj-synthetic-beta")),
            DecisionReceiptRejectionCode.CROSS_TASK,
        )
    }

    @Test
    fun unknownVersionAndUnknownFieldAndPrivacyAreRejectedInOrder() {
        val sealed = sealTemplate(admittedTemplate)
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { it["contract"] = "decision-receipt/v2" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_VERSION,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { it["schema_version"] = "agentos.correlation/1.0" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_VERSION,
        )
        // Unknown top-level field, unknown nested field.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { it["extra_note"] = "未声明字段" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_FIELD,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { root -> root.obj("correlation")["extra"] = "x" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_FIELD,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { root -> root.obj("decision").obj("binding")["extra"] = "x" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_FIELD,
        )
        // Version gate precedes unknown field: both present -> unknown_version.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealEdited(admittedTemplate) { it["contract"] = "decision-receipt/v2"; it["extra_note"] = "x" },
                baseContext(),
            ),
            DecisionReceiptRejectionCode.UNKNOWN_VERSION,
        )
        // Privacy patterns in safe_text slots.
        val leaks = listOf(
            "读取 /Users/synthetic-operator/notes.md 失败",
            "file:///Users/synthetic-operator/notes.md",
            "path:/Users/synthetic-operator/notes.md",
            "(/Users/synthetic-operator/notes.md)",
            "[/Users/synthetic-operator/notes.md]",
            "C:\\Users\\synthetic-operator\\notes.md",
            "D:/Users/synthetic/notes.md",
            "~/notes.md",
            "Authorization: Bearer abc123",
            "token=hunter2",
            "xoxb-1234567890-abcdefghij",
            listOf("AKIA", "1234567890ABCDEF").joinToString(""),
            "passwd=hunter2",
            "sk-abcdefgh12345678",
            "ghp_abcdefgh12345678",
            listOf("-----BEGIN ", "RSA PRIVATE KEY-----").joinToString(""),
        )
        for (leak in leaks) {
            val leaked = sealEdited(admittedTemplate) { root ->
                val decision = root.obj("decision")
                decision["execution_blockers"] = listOf(leak)
            }
            // execution_allowed=true with blockers also violates schema; privacy gate must win.
            assertRejected(
                DecisionReceiptV1ConsumerContract.verify(leaked, baseContext()),
                DecisionReceiptRejectionCode.PRIVACY_LEAK,
            )
        }
        val refusalLeak = sealEdited(rejectedTemplate) { root ->
            val refusals = plainList(root.obj("decision")["refusal_reasons"])
            val entry = refusals[0] as TestObj
            entry["detail"] = "读取 /Users/synthetic-operator/notes.md 失败"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(refusalLeak, baseContext()),
            DecisionReceiptRejectionCode.PRIVACY_LEAK,
        )
    }

    @Test
    fun schemaGatesAndIllegalTimestampsFailClosed() {
        val sealed = sealTemplate(admittedTemplate)
        // >200 char blocker: safe_text maxLength.
        val longBlocker = sealEdited(admittedTemplate) { root ->
            root.obj("decision")["execution_blockers"] = listOf("a".repeat(201))
            root.obj("decision")["execution_allowed"] = false
            root.obj("decision")["binding"] = null
            root.obj("decision")["admission"] = mapOf("status" to "rejected", "shortfall" to 1L)
            root.obj("decision")["refusal_reasons"] = listOf(mapOf("code" to "hold", "detail" to null))
        }
        assertRejected(DecisionReceiptV1ConsumerContract.verify(longBlocker, baseContext()), DecisionReceiptRejectionCode.SCHEMA)
        // Duplicate blocker violates uniqueItems.
        val duplicateBlockers = sealEdited(admittedTemplate) { root ->
            val decision = root.obj("decision")
            decision["execution_allowed"] = false
            decision["binding"] = null
            decision["admission"] = mapOf("status" to "rejected", "shortfall" to 1L)
            decision["refusal_reasons"] = listOf(mapOf("code" to "hold", "detail" to null))
            decision["execution_blockers"] = listOf("same", "same")
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(duplicateBlockers, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // execution_allowed=true with non-empty blockers -> schema.
        val blockedButAllowed = sealEdited(admittedTemplate) { root ->
            root.obj("decision")["execution_blockers"] = listOf("工作树未获得角色授权")
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(blockedButAllowed, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // execution_allowed=true with binding=null.
        val allowedWithoutBinding = sealEdited(admittedTemplate) { root ->
            root.obj("decision")["binding"] = null
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(allowedWithoutBinding, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // rejected/wait requires execution_allowed=false, binding=null, refusal>=1.
        val rejectedButAllowed = sealEdited(rejectedTemplate) { root ->
            val decision = root.obj("decision")
            decision["admission"] = mapOf("status" to "wait", "shortfall" to 1L)
            decision["execution_allowed"] = true
            decision["binding"] = mapOf(
                "client" to "codex", "model" to "gpt-6.3-astra", "effort" to "xhigh",
                "pool" to "codex", "vendor" to "openai", "no_extra_charge" to true, "wallet" to false,
            )
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(rejectedButAllowed, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // wait without refusal reasons.
        val waitWithoutReason = sealEdited(admittedTemplate) { root ->
            val decision = root.obj("decision")
            decision["admission"] = mapOf("status" to "wait", "shortfall" to 1L)
            decision["execution_allowed"] = false
            decision["binding"] = null
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(waitWithoutReason, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // binding pair violations: codex with agy model, codex pool mismatch, agy max effort.
        val pairViolations = listOf<MutableMap<String, Any?>.() -> Unit>(
            { this["model"] = "gemini-4-neon" },
            { this["model"] = "gemini-helium" },
            { this["pool"] = "agy" },
            { this["vendor"] = "google" },
        )
        for (mutateBinding in pairViolations) {
            val bad = sealEdited(admittedTemplate) { root -> root.obj("decision").obj("binding").mutateBinding() }
            assertRejected(DecisionReceiptV1ConsumerContract.verify(bad, baseContext()), DecisionReceiptRejectionCode.SCHEMA)
        }
        val agyMax = sealEdited(admittedTemplate) { root ->
            root.obj("decision")["binding"] = mapOf(
                "client" to "agy", "model" to "gemini-helium", "effort" to "max",
                "pool" to "agy", "vendor" to "google", "no_extra_charge" to true, "wallet" to false,
            )
        }
        assertRejected(DecisionReceiptV1ConsumerContract.verify(agyMax, baseContext()), DecisionReceiptRejectionCode.SCHEMA)
        val agyValid = sealEdited(admittedTemplate) { root ->
            root.obj("decision")["binding"] = mapOf(
                "client" to "agy", "model" to "gemini-helium", "effort" to "high",
                "pool" to "agy", "vendor" to "google", "no_extra_charge" to true, "wallet" to false,
            )
        }
        assertReadOnly(DecisionReceiptV1ConsumerContract.verify(agyValid, baseContext()))
        // wallet=true / no_extra_charge=false rejected.
        val wallet = sealEdited(admittedTemplate) { root ->
            root.obj("decision").obj("binding")["wallet"] = true
        }
        assertRejected(DecisionReceiptV1ConsumerContract.verify(wallet, baseContext()), DecisionReceiptRejectionCode.SCHEMA)
        val extraCharge = sealEdited(admittedTemplate) { root ->
            root.obj("decision").obj("binding")["no_extra_charge"] = false
        }
        assertRejected(DecisionReceiptV1ConsumerContract.verify(extraCharge, baseContext()), DecisionReceiptRejectionCode.SCHEMA)
        // sequence=2 with null parent -> schema.
        val missingParent = sealEdited(admittedTemplate) { root ->
            root.obj("correlation")["sequence"] = 2L
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(missingParent, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // policy tier missing policy_ref -> schema.
        val policyNoRef = sealEdited(rejectedTemplate) { root ->
            root.obj("provenance")["policy_ref"] = null
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(policyNoRef, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // Illegal calendar timestamps.
        val illegalIssued = sealEdited(admittedTemplate) { root ->
            root["issued_at"] = "2027-13-45T99:99:99Z"
            root["expires_at"] = "2027-13-46T99:99:99Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(illegalIssued, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        val illegalRevoked = sealEdited(admittedTemplate) { root ->
            root["status"] = "revoked"
            root["revoked_at"] = "2027-02-30T12:00:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(illegalRevoked, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // Naive now (no timezone), naive issued_at.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(now = "2027-01-15T12:00:00")),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        val naiveIssued = sealEdited(admittedTemplate) { it["issued_at"] = "2027-01-15T11:00:00" }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(naiveIssued, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // Malformed JSON never throws.
        for (bad in listOf("", "{", "[]", "null", "{\"a\":1,}", "{\"a\":1} trailing", "{\"a\":\"\\u12\"}")) {
            assertRejected(
                DecisionReceiptV1ConsumerContract.verify(bad, baseContext()),
                DecisionReceiptRejectionCode.SCHEMA,
            )
        }
        // Duplicate JSON keys are rejected at parse time.
        val dup = sealed.removeSuffix("}") + ",\"contract\":\"decision-receipt/v1\"}"
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(dup, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
    }

    @Test
    fun outOfOrderSequenceGapWindowAndFutureIssuedAreRejected() {
        val sealed = sealTemplate(admittedTemplate)
        // sequence=1 when context expects last_sequence=1 -> must be 2.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.OUT_OF_ORDER,
        )
        // Window inverted: expires_at <= issued_at.
        val inverted = sealEdited(admittedTemplate) { root ->
            root["issued_at"] = "2027-01-15T11:30:00Z"
            root["expires_at"] = "2027-01-15T11:00:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(inverted, baseContext()),
            DecisionReceiptRejectionCode.OUT_OF_ORDER,
        )
        val equalWindow = sealEdited(admittedTemplate) { root ->
            root["expires_at"] = "2027-01-15T11:00:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(equalWindow, baseContext()),
            DecisionReceiptRejectionCode.OUT_OF_ORDER,
        )
        // issued_at in the future relative to now.
        val future = sealEdited(admittedTemplate) { root ->
            root["issued_at"] = "2027-01-15T12:00:01Z"
            root["expires_at"] = "2027-01-15T13:00:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(future, baseContext()),
            DecisionReceiptRejectionCode.OUT_OF_ORDER,
        )
        // Sequence gap: sequence=3 while last_sequence=1.
        val gap = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-negative-sequence-gap"
            val corr = root.obj("correlation")
            corr["sequence"] = 3L
            corr["parent_receipt_id"] = "rcpt-parent-00000001"
            corr["parent_digest"] = "sha256:2222222222222222222222222222222222222222222222222222222222222222"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(gap, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.OUT_OF_ORDER,
        )
    }

    @Test
    fun replayExpiredRevokedAreRejected() {
        val sealed = sealTemplate(admittedTemplate)
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = mapOf("rcpt-positive-admitted" to "")),
            ),
            DecisionReceiptRejectionCode.REPLAY,
        )
        // Expired: now == expires_at or after.
        val expired = sealEdited(admittedTemplate) { root ->
            root["expires_at"] = "2027-01-15T11:30:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(expired, baseContext()),
            DecisionReceiptRejectionCode.EXPIRED,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(now = "2027-01-15T13:00:00Z")),
            DecisionReceiptRejectionCode.EXPIRED,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(now = "2027-01-15T13:00:00.000000001Z"),
            ),
            DecisionReceiptRejectionCode.EXPIRED,
        )
        // Revoked status with revoked_at.
        val revoked = sealEdited(admittedTemplate) { root ->
            root["status"] = "revoked"
            root["revoked_at"] = "2027-01-15T11:30:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(revoked, baseContext()),
            DecisionReceiptRejectionCode.REVOKED,
        )
        // active with non-null revoked_at -> schema.
        val activeWithRevokedAt = sealEdited(admittedTemplate) { root ->
            root["revoked_at"] = "2027-01-15T11:30:00Z"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(activeWithRevokedAt, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
        // revoked without revoked_at -> schema.
        val revokedNoTime = sealEdited(admittedTemplate) { root ->
            root["status"] = "revoked"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(revokedNoTime, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
    }

    @Test
    fun brokenChainSelfLoopForkDigestUnknownParentAllRejected() {
        val parentDigest = "sha256:2222222222222222222222222222222222222222222222222222222222222222"
        val badDigest = "sha256:3333333333333333333333333333333333333333333333333333333333333333"

        val wrongDigest = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-broken-digest"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-parent-00000001"
            corr["parent_digest"] = badDigest
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(wrongDigest, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.BROKEN_CHAIN,
        )

        val unknownParent = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-broken-unknown-parent"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-parent-unknown"
            corr["parent_digest"] = parentDigest
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(unknownParent, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.BROKEN_CHAIN,
        )

        val selfLoop = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-negative-chain-self-loop"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-negative-chain-self-loop"
            corr["parent_digest"] = "sha256:5555555555555555555555555555555555555555555555555555555555555555"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(selfLoop, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.BROKEN_CHAIN,
        )

        val fork = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-negative-chain-fork"
            val corr = root.obj("correlation")
            corr["sequence"] = 3L
            corr["parent_receipt_id"] = "rcpt-parent-00000001"
            corr["parent_digest"] = parentDigest
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                fork,
                baseContext(lastSequence = 2, lastReceiptId = "rcpt-parent-00000002"),
            ),
            DecisionReceiptRejectionCode.BROKEN_CHAIN,
        )

        // Sequence 2 with parent present but parent_digest null -> schema (missing parent ref).
        val missingDigest = sealEdited(admittedTemplate) { root ->
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-parent-00000001"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(missingDigest, baseContext(lastSequence = 1)),
            DecisionReceiptRejectionCode.SCHEMA,
        )
    }

    @Test
    fun brokerSpoofUntrustedAndDigestMismatchRejected() {
        val reportedWithBroker = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["tier"] = "reported"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(reportedWithBroker, baseContext()),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )
        val observedWithBroker = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["tier"] = "observed"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(observedWithBroker, baseContext()),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )
        val untrustedBroker = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["broker_id"] = "broker-synthetic-0002"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(untrustedBroker, baseContext()),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )
        val wrongBrokerDigest = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["broker_digest"] =
                "sha256:9999999999999999999999999999999999999999999999999999999999999999"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(wrongBrokerDigest, baseContext()),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )
        val brokerNoId = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["broker_id"] = null
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(brokerNoId, baseContext()),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )

        // Digest mismatch: self-reported digest must never be trusted.
        val sealedAdmitted = sealTemplate(admittedTemplate)
        val genuineDigest = parsePlain(sealedAdmitted)["digest"] as String
        val forged = sealedAdmitted.replaceFirst(
            genuineDigest,
            "sha256:0000000000000000000000000000000000000000000000000000000000000000",
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(forged, baseContext()),
            DecisionReceiptRejectionCode.DIGEST_MISMATCH,
        )
        // Payload tampering after sealing (execution scope changed) breaks the digest.
        val sealed = sealTemplate(admittedTemplate)
        val tampered = sealed.replaceFirst("rcpt-positive-admitted", "rcpt-tampered-id")
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(tampered, baseContext()),
            DecisionReceiptRejectionCode.DIGEST_MISMATCH,
        )
    }

    @Test
    fun executionWithoutRecommendationIsNotPermitted() {
        val conditional = sealEdited(admittedTemplate) { root ->
            root.obj("decision").obj("recommendation")["status"] = "conditional"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(conditional, baseContext()),
            DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED,
        )
        val alternativeOnly = sealEdited(admittedTemplate) { root ->
            root.obj("decision").obj("recommendation")["status"] = "alternative_only"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(alternativeOnly, baseContext()),
            DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED,
        )
        val hold = sealEdited(admittedTemplate) { root ->
            root.obj("decision").obj("recommendation")["status"] = "hold"
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(hold, baseContext()),
            DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED,
        )
        // No recommendation at all => schema missing field (fail closed).
        val missing = sealEdited(admittedTemplate) { root ->
            root.obj("decision").remove("recommendation")
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(missing, baseContext()),
            DecisionReceiptRejectionCode.SCHEMA,
        )
    }

    @Test
    fun actionBindingGuardsRejectCrossTargetCrossScopeParamsAndCrossDevice() {
        val sealed = sealTemplate(admittedTemplate)
        // Blank or malformed context binding fields are rejected at construction time.
        val badContexts = listOf<() -> ReceiptContext>(
            { baseContext(deviceId = "") },
            { baseContext(hostId = "") },
            { baseContext(target = "") },
            { baseContext(actionScope = "") },
            { baseContext(impactLevel = "critical") },
            { baseContext(paramsSha256 = "not-a-digest") },
            { baseContext(deviceId = "dev|ice") },
        )
        for (build in badContexts) {
            assertThrows(IllegalArgumentException::class.java) { build() }
        }

        // Reuse after consumption: same device/target/params -> replay; changed binding -> specific code.
        val sealedDigest = parsePlain(sealed)["digest"] as String
        val consumedFingerprint =
            "pico-space-pro-01|host-synthetic-01|workspace/window/close|workspace.window.close|low|$marketParams"
        val consumed = mapOf("rcpt-positive-admitted" to consumedFingerprint)

        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext(consumed = consumed)),
            DecisionReceiptRejectionCode.REPLAY,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = consumed, deviceId = "pico-space-pro-02"),
            ),
            DecisionReceiptRejectionCode.CROSS_DEVICE,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = consumed, target = "workspace/window/delete"),
            ),
            DecisionReceiptRejectionCode.TARGET_MISMATCH,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = consumed, actionScope = "workspace.window.delete"),
            ),
            DecisionReceiptRejectionCode.CROSS_SCOPE,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = consumed, impactLevel = "high"),
            ),
            DecisionReceiptRejectionCode.CROSS_SCOPE,
        )
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(
                    consumed = consumed,
                    paramsSha256 = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("changed" to "1")),
                ),
            ),
            DecisionReceiptRejectionCode.ACTION_MISMATCH,
        )
        // Previously consumed externally (no fingerprint) -> replay.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = mapOf("rcpt-positive-admitted" to "")),
            ),
            DecisionReceiptRejectionCode.REPLAY,
        )
        // Leaving authorized target unchanged but changing host -> target mismatch.
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(
                sealed,
                baseContext(consumed = consumed, hostId = "host-other"),
            ),
            DecisionReceiptRejectionCode.TARGET_MISMATCH,
        )
        assertTrue(sealedDigest.startsWith("sha256:"))
        assertNotEquals("sha256:0000000000000000000000000000000000000000000000000000000000000000", sealedDigest)
    }

    @Test
    fun sealedDigestMatchesContractCanonicalAlgorithmSample() {
        val sealed = sealTemplate(admittedTemplate)
        val root = parsePlain(sealed)
        val unsigned = LinkedHashMap(root).apply { remove("digest") }
        val canonical = encodePlain(unsigned)
        assertTrue(canonical.startsWith("{\"contract\":\"decision-receipt/v1\","))
        assertNotEquals(-1, canonical.indexOf("\"decision\":{"))
        val expected = "sha256:" + ReceiptRules.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
        assertEquals(expected, root["digest"])
        // Cross-verified against the published `decision-receipt/v1` fixture digest for this sample.
        assertEquals(
            "sha256:8ff1f2509a17694f337be9d91eaa85cc91dfeca6c7c2943b172a1b4f5c0b38a0",
            root["digest"],
        )
        assertEquals(encodePlain(root), DecisionReceiptV1ConsumerContract.canonicalJson(sealed))
        assertEquals(64 + "sha256:".length, (root["digest"] as String).length)
        assertEquals(
            DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("b" to "2", "a" to "1")),
            DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "1", "b" to "2")),
        )
    }

    @Test
    fun randomizedAdversarialInputsNeverReleaseExecution() {
        val rng = Random(20270115L)
        val hazards = listOf(
            "out_of_order", "replay", "expired", "revoked", "cross_task", "broken_chain",
            "broker_spoof", "execution_not_permitted", "digest_mismatch", "privacy_leak",
            "unknown_version", "unknown_field", "schema",
        )
        var rejected = 0
        repeat(100) { round ->
            val hazard = hazards[round % hazards.size]
            val ledger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
            ledger.trustBroker(
                "broker-synthetic-0001",
                "sha256:1111111111111111111111111111111111111111111111111111111111111111",
            )
            val receipt = when (hazard) {
                "out_of_order" -> sealEdited(admittedTemplate) { root ->
                    root.obj("correlation")["sequence"] = 1L
                    root["issued_at"] = "2027-01-15T11:59:59Z"
                    root["expires_at"] = "2027-01-15T11:00:00Z"
                }
                "replay" -> sealTemplate(admittedTemplate).also {
                    ledger.markSeenExternally("rcpt-positive-admitted")
                }
                "expired" -> sealEdited(admittedTemplate) { root ->
                    root["expires_at"] = "2027-01-15T11:59:59Z"
                }
                "revoked" -> sealEdited(admittedTemplate) { root ->
                    root["status"] = "revoked"
                    root["revoked_at"] = "2027-01-15T11:30:00Z"
                }
                "cross_task" -> sealTemplate(admittedTemplate)
                "broken_chain" -> {
                    val first = sealTemplate(admittedTemplate)
                    val firstCtx = ledger.contextFor(
                        "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                        "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
                    )
                    assertReadOnly(ledger.submit(first, firstCtx))
                    sealEdited(admittedTemplate) { root ->
                        root["receipt_id"] = "rcpt-random-$round"
                        val corr = root.obj("correlation")
                        corr["sequence"] = 2L
                        corr["parent_receipt_id"] = "rcpt-positive-admitted"
                        val digit = rng.nextInt(10).toString(16).single()
                        val hex = if (digit == '2') "b" else digit.toString().repeat(64)
                        corr["parent_digest"] = "sha256:$hex"
                    }
                }
                "broker_spoof" -> sealEdited(admittedTemplate) { root ->
                    root.obj("provenance")["broker_id"] = "broker-untrusted-$round"
                }
                "execution_not_permitted" -> sealEdited(admittedTemplate) { root ->
                    val statuses = listOf("conditional", "alternative_only", "incompatible", "hold")
                    root.obj("decision").obj("recommendation")["status"] = statuses[rng.nextInt(statuses.size)]
                }
                "digest_mismatch" -> corruptDigest(sealTemplate(admittedTemplate), round % 2 == 0)
                "privacy_leak" -> sealEdited(admittedTemplate) { root ->
                    val leaks = listOf(
                        "/Users/synthetic-operator/file-$round.md",
                        "/home/synthetic/file-$round.txt",
                        "D:/Users/synthetic/file-$round",
                        "token=$round",
                    )
                    root.obj("decision")["execution_blockers"] = listOf(leaks[rng.nextInt(leaks.size)])
                }
                "unknown_version" -> sealEdited(admittedTemplate) { root ->
                    root["contract"] = "decision-receipt/v${2 + round}"
                }
                "unknown_field" -> sealEdited(admittedTemplate) { root ->
                    root["injected_$round"] = "x"
                }
                else -> sealEdited(admittedTemplate) { root ->
                    root["issued_at"] = "2027-02-${1 + (round % 28)}T25:99:99Z"
                }
            }

            val context = if (hazard == "cross_task") {
                baseContext(taskId = "task-synthetic-other", backendEnforced = round % 2 == 0)
            } else {
                ledger.contextFor(
                    deviceId = "pico-space-pro-01",
                    hostId = "host-synthetic-01",
                    target = "workspace/window/close",
                    actionScope = "workspace.window.close",
                    impactLevel = "low",
                    paramsSha256 = marketParams,
                    now = "2027-01-15T12:00:00Z",
                    backendEnforced = round % 2 == 0,
                )
            }
            val consumedBefore = ledger.consumed.size
            val seqBefore = ledger.lastSequence
            val outcome = ledger.submit(receipt, context)
            assertTrue(
                "round $round hazard $hazard must reject but was $outcome",
                outcome is DecisionReceiptOutcome.Rejected,
            )
            val rejectedOutcome = outcome as DecisionReceiptOutcome.Rejected
            assertNotEquals(ReceiptDisposition.EXECUTION_RELEASED, rejectedOutcome.disposition)
            assertTrue(
                "unexpected code ${rejectedOutcome.code} for $hazard",
                rejectedOutcome.code in expectedCodes(hazard),
            )
            assertEquals(seqBefore, ledger.lastSequence)
            assertEquals(consumedBefore, ledger.consumed.size)
            rejected++
            // Re-submission stability: same hazard rejects identically and still leaves zero effects.
            val again = ledger.submit(receipt, context)
            assertTrue(again is DecisionReceiptOutcome.Rejected)
            assertEquals(seqBefore, ledger.lastSequence)
        }
        assertEquals(100, rejected)
    }

    @Test
    fun malformedAdversarialStringsNeverThrowOrRelease() {
        val rng = Random(42L)
        val alphabet = "{}[]\",:\\/0123456789abcdef\"truefalsenull"
        val ledger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
        repeat(100) {
            val random = buildString {
                repeat(rng.nextInt(60)) { append(alphabet[rng.nextInt(alphabet.length)]) }
            }
            val outcome = ledger.submit(random, baseContext(backendEnforced = true))
            assertTrue(outcome is DecisionReceiptOutcome.Rejected)
            assertNotEquals(ReceiptDisposition.EXECUTION_RELEASED, outcome.disposition)
            assertEquals(0, ledger.lastSequence)
        }
        assertTrue(ledger.consumed.isEmpty())
    }

    private fun expectedCodes(hazard: String): Set<DecisionReceiptRejectionCode> = when (hazard) {
        "out_of_order" -> setOf(DecisionReceiptRejectionCode.OUT_OF_ORDER)
        "replay" -> setOf(DecisionReceiptRejectionCode.REPLAY)
        "expired" -> setOf(DecisionReceiptRejectionCode.EXPIRED)
        "revoked" -> setOf(DecisionReceiptRejectionCode.REVOKED)
        "cross_task" -> setOf(DecisionReceiptRejectionCode.CROSS_TASK)
        "broken_chain" -> setOf(DecisionReceiptRejectionCode.BROKEN_CHAIN)
        "broker_spoof" -> setOf(DecisionReceiptRejectionCode.BROKER_SPOOF)
        "execution_not_permitted" -> setOf(DecisionReceiptRejectionCode.EXECUTION_NOT_PERMITTED)
        "digest_mismatch" -> setOf(DecisionReceiptRejectionCode.DIGEST_MISMATCH)
        "privacy_leak" -> setOf(DecisionReceiptRejectionCode.PRIVACY_LEAK)
        "unknown_version" -> setOf(DecisionReceiptRejectionCode.UNKNOWN_VERSION)
        "unknown_field" -> setOf(DecisionReceiptRejectionCode.UNKNOWN_FIELD)
        else -> setOf(DecisionReceiptRejectionCode.SCHEMA)
    }

    @Test
    fun ledgerAllowsEachApprovalAtMostOnceAndRejectedReceiptsLeaveNoTrace() {
        val ledger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
        ledger.trustBroker(
            "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
        val sealed = sealTemplate(admittedTemplate)

        fun submitAt(now: String, device: String = "pico-space-pro-01", target: String = "workspace/window/close"): DecisionReceiptOutcome {
            val ctx = ledger.contextFor(
                deviceId = device,
                hostId = "host-synthetic-01",
                target = target,
                actionScope = "workspace.window.close",
                impactLevel = "low",
                paramsSha256 = marketParams,
                now = now,
            )
            return ledger.submit(sealed, ctx)
        }

        val first = submitAt("2027-01-15T12:00:00Z")
        val projection = assertReadOnly(first)
        assertEquals("rcpt-positive-admitted", projection.receipt.receiptId)
        assertEquals(1, ledger.lastSequence)
        assertEquals("rcpt-positive-admitted", ledger.lastReceiptId)
        assertEquals(1, ledger.consumed.size)

        // Duplicate submit of the same approval: rejected, ledger untouched.
        assertRejected(submitAt("2027-01-15T12:00:01Z"), DecisionReceiptRejectionCode.REPLAY)
        // Re-delivery after disconnect / out-of-order late arrival: still replay, no double effect.
        assertRejected(submitAt("2027-01-15T12:00:02Z"), DecisionReceiptRejectionCode.REPLAY)
        // Reuse on another device / target / scope / params: rejected, ledger untouched.
        assertRejected(submitAt("2027-01-15T12:00:03Z", device = "pico-space-pro-02"), DecisionReceiptRejectionCode.CROSS_DEVICE)
        assertRejected(
            submitAt("2027-01-15T12:00:04Z", target = "workspace/window/delete"),
            DecisionReceiptRejectionCode.TARGET_MISMATCH,
        )
        val changedParamsCtx = ledger.contextFor(
            deviceId = "pico-space-pro-01",
            hostId = "host-synthetic-01",
            target = "workspace/window/close",
            actionScope = "workspace.window.close",
            impactLevel = "low",
            paramsSha256 = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("changed" to "1")),
            now = "2027-01-15T12:00:05Z",
        )
        assertRejected(ledger.submit(sealed, changedParamsCtx), DecisionReceiptRejectionCode.ACTION_MISMATCH)

        // Ledger state never mutated by rejections.
        assertEquals(1, ledger.lastSequence)
        assertEquals("rcpt-positive-admitted", ledger.lastReceiptId)
        assertEquals(1, ledger.consumed.size)

        // Late arrival of a stale sequence-1 receipt after ledger advanced -> out_of_order.
        val secondReceipt = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-positive-second"
            val corr = root.obj("correlation")
            corr["sequence"] = 1L
        }
        val lateOld = ledger.submit(
            secondReceipt,
            ledger.contextFor(
                "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                "workspace.window.close", "low", marketParams, "2027-01-15T12:00:06Z",
            ),
        )
        assertRejected(lateOld, DecisionReceiptRejectionCode.OUT_OF_ORDER)

        // Revoked receipt submitted to a fresh ledger -> revoked, no consumption.
        val freshLedger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
        freshLedger.trustBroker(
            "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
        val revoked = sealEdited(admittedTemplate) { root ->
            root["status"] = "revoked"
            root["revoked_at"] = "2027-01-15T11:30:00Z"
        }
        val revokedCtx = freshLedger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
        )
        assertRejected(freshLedger.submit(revoked, revokedCtx), DecisionReceiptRejectionCode.REVOKED)
        assertEquals(0, freshLedger.lastSequence)
        assertNull(freshLedger.lastReceiptId)
        assertTrue(freshLedger.consumed.isEmpty())
    }

    // ---- P1-1: ledger task binding, authoritative chain state, concurrent single-use ----

    private fun newLedger(): DecisionReceiptLedger = DecisionReceiptLedger.create(
        "proj-synthetic-alpha",
        "run-synthetic-0001",
        "task-synthetic-0001",
    ).apply {
        trustBroker(
            "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
    }

    @Test
    fun ledgerLocksTaskTripleAndRejectsCrossTaskAndStaleContext() {
        val ledger = newLedger()
        val sealed = sealTemplate(admittedTemplate)
        // Receipt from another task is rejected before any consumption.
        val foreign = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-foreign-task"
            root.obj("correlation")["task_id"] = "task-synthetic-0002"
        }
        val foreignOutcome = ledger.submit(
            foreign,
            ledger.contextFor(
                "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
            ),
        )
        assertRejected(foreignOutcome, DecisionReceiptRejectionCode.CROSS_TASK)
        assertEquals(0, ledger.lastSequence)
        assertTrue(ledger.consumed.isEmpty())

        // Blank task triple is rejected at construction.
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptLedger.create("", "run-synthetic-0001", "task-synthetic-0001")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptLedger.create("proj-synthetic-alpha", "BAD ID", "task-synthetic-0001")
        }

        // Stale context (lastSequence=0 after ledger advanced) is rejected, never rolls back.
        val firstCtx = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
        )
        assertReadOnly(ledger.submit(sealed, firstCtx))
        assertEquals(1, ledger.lastSequence)
        val second = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-positive-second"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-positive-admitted"
            corr["parent_digest"] = parsePlain(sealed)["digest"] as String
        }
        val staleCtx = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:01Z",
        ).copy(
            lastSequence = 0,
            lastReceiptId = null,
            consumed = emptyMap(),
        )
        val staleOutcome = ledger.submit(second, staleCtx)
        assertTrue(staleOutcome is DecisionReceiptOutcome.Rejected)
        assertEquals(1, ledger.lastSequence)
        assertEquals("rcpt-positive-admitted", ledger.lastReceiptId)

        // Forked parent cannot bypass chain_fork even with a self-consistent context snapshot.
        val forkContext = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:05Z",
        ).copy(
            parents = ledger.parents + (
                "rcpt-parent-00000001" to "sha256:2222222222222222222222222222222222222222222222222222222222222222"
                ),
        )
        val forked = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-forked-child"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-parent-00000001"
            corr["parent_digest"] = "sha256:2222222222222222222222222222222222222222222222222222222222222222"
        }
        assertRejected(ledger.submit(forked, forkContext), DecisionReceiptRejectionCode.BROKEN_CHAIN)
        assertEquals(1, ledger.lastSequence)
    }

    @Test
    fun ledgerConcurrentSubmitConsumesExactlyOnceAcross200Rounds() {
        repeat(200) { round ->
            val ledger = newLedger()
            val sealed = sealEdited(admittedTemplate) { root ->
                root["receipt_id"] = "rcpt-race-$round"
            }
            val threads = 8
            val barrier = CyclicBarrier(threads)
            val start = CountDownLatch(1)
            val accepted = AtomicInteger(0)
            val rejected = AtomicInteger(0)
            val failures = ConcurrentLinkedQueue<Throwable>()
            val workers = List(threads) { index ->
                Thread {
                    try {
                        barrier.await()
                        start.await()
                        val ctx = ledger.contextFor(
                            deviceId = "pico-space-pro-01",
                            hostId = "host-synthetic-01",
                            target = "workspace/window/close",
                            actionScope = "workspace.window.close",
                            impactLevel = "low",
                            paramsSha256 = marketParams,
                            now = "2027-01-15T12:00:0${index % 5}Z",
                        )
                        val outcome = ledger.submit(sealed, ctx)
                        when (outcome) {
                            is DecisionReceiptOutcome.Rejected -> rejected.incrementAndGet()
                            else -> accepted.incrementAndGet()
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    }
                }
            }
            workers.forEach { it.start() }
            start.countDown()
            workers.forEach { it.join() }
            assertTrue("unexpected failures: $failures", failures.isEmpty())
            assertEquals("round $round accepted count", 1, accepted.get())
            assertEquals("round $round rejected count", threads - 1, rejected.get())
            assertEquals(1, ledger.lastSequence)
            assertEquals("rcpt-race-$round", ledger.lastReceiptId)
            assertEquals(1, ledger.consumed.size)
        }
    }

    // ---- P1-2: init/copy invariants ----

    @Test
    fun dataClassInvariantsRejectMalformedAndContradictoryValues() {
        val correlation = ReceiptCorrelation(
            "proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001", "dispatch-synthetic-0001",
            1, null, null,
        )
        val provenance = ReceiptProvenance(
            ReceiptProvenanceTier.BROKER, "issuer-synthetic-0001", null, "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
        val binding = ReceiptBinding(ReceiptClient.CODEX, "gpt-6.3-astra", "xhigh", "codex", "openai", true, false)
        val refusal = ReceiptRefusal("admission_shortfall", "缺口 2 席，未获准入")
        val decision = ReceiptDecision(
            ReceiptRecommendation(ReceiptRecommendationStatus.RECOMMENDED, ReceiptRecommendationBasis.SCREENED),
            ReceiptAdmission(ReceiptAdmissionStatus.ADMITTED, 0),
            true,
            emptyList(),
            binding,
            emptyList(),
        )
        val receipt = DecisionReceipt(
            "rcpt-positive-admitted", correlation, "2027-01-15T11:00:00Z", "2027-01-15T13:00:00Z",
            ReceiptStatus.ACTIVE, null, provenance,
            "sha256:8ff1f2509a17694f337be9d91eaa85cc91dfeca6c7c2943b172a1b4f5c0b38a0",
            decision,
        )
        // Blank identifier, bad digest, negative sequence, inverted window, revoked without time.
        assertThrows(IllegalArgumentException::class.java) { correlation.copy(projectId = " ") }
        assertThrows(IllegalArgumentException::class.java) { correlation.copy(sequence = 0) }
        assertThrows(IllegalArgumentException::class.java) {
            correlation.copy(parentDigest = "sha256:ABC")
        }
        assertThrows(IllegalArgumentException::class.java) { provenance.copy(issuer = "") }
        assertThrows(IllegalArgumentException::class.java) { provenance.copy(brokerDigest = "sha256:00") }
        assertThrows(IllegalArgumentException::class.java) {
            ReceiptAdmission(ReceiptAdmissionStatus.ADMITTED, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReceiptRefusal("not_a_code", null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            binding.copy(effort = "max", client = ReceiptClient.AGY, model = "gemini-helium", pool = "agy", vendor = "google")
        }
        assertThrows(IllegalArgumentException::class.java) { binding.copy(wallet = true) }
        assertThrows(IllegalArgumentException::class.java) { binding.copy(noExtraCharge = false) }
        assertThrows(IllegalArgumentException::class.java) {
            decision.copy(executionAllowed = true, binding = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            decision.copy(admission = ReceiptAdmission(ReceiptAdmissionStatus.ADMITTED, 0), executionAllowed = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            receipt.copy(expiresAt = "2027-01-15T10:00:00Z")
        }
        assertThrows(IllegalArgumentException::class.java) {
            receipt.copy(status = ReceiptStatus.REVOKED, revokedAt = null)
        }
        assertThrows(IllegalArgumentException::class.java) { receipt.copy(digest = "sha256:zz") }
        assertThrows(IllegalArgumentException::class.java) {
            receipt.copy(issuedAt = "2027-13-45T99:99:99Z")
        }
        // ExecutionReleased is unreachable through public verify while BACKEND_ENFORCED is false.
        assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(sealTemplate(admittedTemplate), baseContext(backendEnforced = true, backendVerifier = null)),
        )
        assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(
                sealTemplate(admittedTemplate),
                baseContext(backendEnforced = true, backendVerifier = { false }),
            ),
        )
        assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(
                sealTemplate(admittedTemplate),
                baseContext(backendEnforced = false),
            ),
        )
        assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(
                sealTemplate(admittedTemplate),
                baseContext(backendEnforced = true, backendVerifier = { true }),
            ),
        )
    }

    // ---- P1-3: delimiter collision ----

    @Test
    fun canonicalParamsDigestHasNoDelimiterCollision() {
        val a = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "1\nb=2"))
        val b = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "1", "b" to "2"))
        assertNotEquals(a, b)
        val c = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a=1" to "2"))
        val d = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "1=2"))
        assertNotEquals(c, d)
        // JSON escaping is unambiguous: quote/backslash payloads cannot alias structure.
        val e = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "\",\"b\":\"2"))
        val f = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "", "b" to "2"))
        assertNotEquals(e, f)
    }

    // ---- P1-4: lone UTF-16 surrogates ----

    @Test
    fun loneUtf16SurrogatesAreRejectedDeterministically() {
        val malicious = listOf(
            "{\"a\":\"\\uD800\"}",
            "{\"a\":\"\\uD801\"}",
            "{\"a\":\"\\uDC00\"}",
            "{\"a\":\"\\uD800x\"}",
            "{\"a\":\"\\uD800\\u0041\"}",
        )
        for (input in malicious) {
            assertThrows(IllegalArgumentException::class.java) { StrictJsonParser.parse(input) }
            val outcome = DecisionReceiptV1ConsumerContract.verify(input, baseContext())
            assertRejected(outcome, DecisionReceiptRejectionCode.SCHEMA)
            assertEquals("malformed_json", (outcome as DecisionReceiptOutcome.Rejected).detail)
        }
        // A valid surrogate pair round-trips and is distinct from the replacement char.
        val paired = StrictJsonParser.parse("{\"a\":\"\\uD83D\\uDE00\"}") as JsonValue.Obj
        val text = (paired.entries.getValue("a") as JsonValue.Str).value
        assertEquals("\uD83D\uDE00", text)
        val replacement = StrictJsonParser.parse("{\"a\":\"\\uFFFD\"}") as JsonValue.Obj
        assertNotEquals(text, (replacement.entries.getValue("a") as JsonValue.Str).value)
    }

    // ---- P2: strict enums, numeric canonicalization, extended safe_text, ledger integrity ----

    @Test
    fun strictWireLiteralsRejectCaseAndHyphenVariants() {
        val variants = listOf<Pair<String, (MutableMap<String, Any?>) -> Unit>>(
            "status" to { root -> root["status"] = "ACTIVE" },
            "tier" to { root -> root.obj("provenance")["tier"] = "BROKER" },
            "rec" to { root -> root.obj("decision").obj("recommendation")["status"] = "ALTERNATIVE-ONLY" },
            "basis" to { root -> root.obj("decision").obj("recommendation")["basis"] = "SCREENED" },
            "adm" to { root -> root.obj("decision")["admission"] = mapOf("status" to "ADMITTED", "shortfall" to 0L) },
        )
        for ((_, mutate) in variants) {
            val sealed = sealEdited(admittedTemplate) { root -> mutate(root) }
            assertRejected(
                DecisionReceiptV1ConsumerContract.verify(sealed, baseContext()),
                DecisionReceiptRejectionCode.SCHEMA,
            )
        }
    }

    @Test
    fun canonicalJsonRejectsNonFiniteNumbersAndAcceptsCanonicalIntegers() {
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":1e309}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":-1e999}")
        }
        assertEquals("{\"x\":1.50}", DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":1.50}"))
        assertEquals("{\"x\":42}", DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":42}"))
        assertEquals("{\"x\":-0.5}", DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":-0.5}"))
    }

    @Test
    fun extendedSafeTextPatternsRejectMoreCredentialShapes() {
        val leaks = listOf(
            listOf("sk-", "proj-abcdefghijkl1234").joinToString(""),
            "sk-ant-api03-abcdefgh1234",
            "gho_abcdefgh12345678",
            "ghs_abcdefgh12345678",
            "xoxp-1234567890-abcdefghij",
            listOf("AIzaSy", "abcdefgh12345678").joinToString(""),
            "glpat-abcdefgh1234",
            "/root/.ssh/id_rsa",
            "cat /root/notes.txt",
        )
        for (leak in leaks) {
            val sealed = sealEdited(admittedTemplate) { root ->
                root.obj("decision")["execution_blockers"] = listOf(leak)
            }
            assertRejected(
                DecisionReceiptV1ConsumerContract.verify(sealed, baseContext()),
                DecisionReceiptRejectionCode.PRIVACY_LEAK,
            )
        }
    }

    @Test
    fun ledgerParentConflictAndRejectionOrderAreEnforced() {
        val ledger = newLedger()
        val digestA = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val digestB = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        ledger.recordParent("rcpt-parent-00000009", digestA)
        assertThrows(IllegalArgumentException::class.java) {
            ledger.recordParent("rcpt-parent-00000009", digestB)
        }
        assertEquals(digestA, ledger.parents["rcpt-parent-00000009"])

        val sealed = sealTemplate(admittedTemplate)
        val ctx = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
        )
        // Consume once, then submit a re-sealed variant with the same receipt id: replay wins, ledger untouched.
        assertReadOnly(ledger.submit(sealed, ctx))
        val mutated = parsePlain(sealed).apply { obj("decision").obj("recommendation")["status"] = "conditional" }
        val mutatedSealed = seal(mutated)
        val replayOfMutated = ledger.submit(mutatedSealed, ctx)
        assertRejected(replayOfMutated, DecisionReceiptRejectionCode.REPLAY)
        // A structurally broken receipt with an already-consumed id still reports schema.
        val brokenWithUsedId = sealed.removeSuffix("}") + ",\"extra\":1}"
        assertRejected(ledger.submit(brokenWithUsedId, ctx), DecisionReceiptRejectionCode.UNKNOWN_FIELD)
        // Cross-task receipt with a used id reports cross_task (ledger task lock precedes replay).
        val crossTask = sealEdited(admittedTemplate) { root ->
            root.obj("correlation")["task_id"] = "task-synthetic-0002"
        }
        assertRejected(ledger.submit(crossTask, ctx), DecisionReceiptRejectionCode.CROSS_TASK)
    }

    // ---- P1-1e: ledger never trusts caller-supplied trustedBrokers/parents/consumed ----

    @Test
    fun ledgerIgnoresForgedTrustedBrokersAndParentsInCallerContext() {
        // Empty ledger + forged trustedBrokers entry: broker-tier receipt must be rejected, seq untouched.
        val emptyLedger = DecisionReceiptLedger.create("proj-synthetic-alpha", "run-synthetic-0001", "task-synthetic-0001")
        val rogueDigest = "sha256:7777777777777777777777777777777777777777777777777777777777777777"
        val rogueBroker = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["broker_id"] = "broker-evil"
            root.obj("provenance")["broker_digest"] = rogueDigest
        }
        val forgedBrokerCtx = emptyLedger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
        ).copy(trustedBrokers = mapOf("broker-evil" to rogueDigest))
        assertRejected(emptyLedger.submit(rogueBroker, forgedBrokerCtx), DecisionReceiptRejectionCode.BROKER_SPOOF)
        assertEquals(0, emptyLedger.lastSequence)
        assertTrue(emptyLedger.consumed.isEmpty())

        // Ledger with a real recorded parent + forged context.parents digest: chain must reject.
        val ledger = newLedger()
        val firstSealed = sealTemplate(admittedTemplate)
        val realDigest = parsePlain(firstSealed)["digest"] as String
        assertReadOnly(
            ledger.submit(
                firstSealed,
                ledger.contextFor(
                    "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                    "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
                ),
            ),
        )
        assertEquals(1, ledger.lastSequence)
        val fakeParentDigest = "sha256:8888888888888888888888888888888888888888888888888888888888888888"
        val fakeParentReceipt = sealEdited(admittedTemplate) { root ->
            root["receipt_id"] = "rcpt-forged-parent-child"
            val corr = root.obj("correlation")
            corr["sequence"] = 2L
            corr["parent_receipt_id"] = "rcpt-positive-admitted"
            corr["parent_digest"] = fakeParentDigest
        }
        val forgedParentCtx = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:05Z",
        ).copy(parents = mapOf("rcpt-positive-admitted" to fakeParentDigest))
        assertRejected(ledger.submit(fakeParentReceipt, forgedParentCtx), DecisionReceiptRejectionCode.BROKEN_CHAIN)
        assertEquals(1, ledger.lastSequence)
        assertEquals("rcpt-positive-admitted", ledger.lastReceiptId)
        assertEquals(realDigest, ledger.parents["rcpt-positive-admitted"])
        assertEquals(1, ledger.consumed.size)

        // Forged empty consumed map cannot bypass replay of an already consumed receipt id.
        val replayCtx = ledger.contextFor(
            "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
            "workspace.window.close", "low", marketParams, "2027-01-15T12:00:06Z",
        ).copy(consumed = emptyMap())
        assertRejected(ledger.submit(firstSealed, replayCtx), DecisionReceiptRejectionCode.REPLAY)
        assertEquals(1, ledger.lastSequence)
        assertEquals(1, ledger.consumed.size)
    }

    // ---- P1-2b: ExecutionReleased constructor sealing + BACKEND_ENFORCED hard cap ----

    @Test
    fun executionReleasedConstructorIsPrivateAndBackendBoundaryCapsRelease() {
        val releasedType = DecisionReceiptOutcome.ExecutionReleased::class.java
        assertFalse("ExecutionReleased must not be an interface", releasedType.isInterface)
        assertTrue("ExecutionReleased must be final", Modifier.isFinal(releasedType.modifiers))
        for (ctor in releasedType.declaredConstructors) {
            assertFalse(
                "ExecutionReleased must have no non-synthetic public constructor: $ctor",
                Modifier.isPublic(ctor.modifiers) && !ctor.isSynthetic,
            )
        }
        for (method in releasedType.declaredMethods.filterNot { it.isSynthetic }) {
            assertFalse(
                "ExecutionReleased must expose no non-synthetic public factory: $method",
                Modifier.isPublic(method.modifiers) && Modifier.isStatic(method.modifiers),
            )
        }
        val companion = releasedType.declaredClasses.firstOrNull { it.simpleName == "Companion" }
        assertTrue("ExecutionReleased must carry a companion factory holder", companion != null)
        for (method in companion!!.declaredMethods.filterNot { it.isSynthetic }) {
            assertFalse(
                "ExecutionReleased companion must expose no non-synthetic public factory: $method",
                Modifier.isPublic(method.modifiers),
            )
        }
        assertFalse(DecisionReceiptServerBoundary.BACKEND_ENFORCED)
        val sealed = sealTemplate(admittedTemplate)
        val permissive = BackendEnforcementVerifier { true }
        // Public verify: backendEnforced=true + permissive verifier still cannot release.
        val verifyOutcome = DecisionReceiptV1ConsumerContract.verify(
            sealed,
            baseContext(backendEnforced = true, backendVerifier = permissive),
        )
        assertNotEquals(ReceiptDisposition.EXECUTION_RELEASED, verifyOutcome.disposition)
        assertReadOnly(verifyOutcome)
        // Public submit through ledger: same hard cap.
        val ledger = newLedger()
        val submitOutcome = ledger.submit(
            sealed,
            ledger.contextFor(
                "pico-space-pro-01", "host-synthetic-01", "workspace/window/close",
                "workspace.window.close", "low", marketParams, "2027-01-15T12:00:00Z",
                backendEnforced = true,
                backendVerifier = permissive,
            ),
        )
        assertNotEquals(ReceiptDisposition.EXECUTION_RELEASED, submitOutcome.disposition)
        assertReadOnly(submitOutcome)
        // Verifier decision logic in isolation (for a future boundary=true) still requires all three gates.
        val receipt = assertReadOnly(
            DecisionReceiptV1ConsumerContract.verify(sealed, baseContext()),
        ).receipt
        assertThrows(IllegalStateException::class.java) {
            DecisionReceiptOutcome.ExecutionReleased.release(receipt, "server-enforced:${receipt.digest}")
        }
        val ctxEnforced = baseContext(backendEnforced = true, backendVerifier = permissive)
        assertTrue(DecisionReceiptV1ConsumerContract.backendAttested(receipt, ctxEnforced, true))
        assertFalse(DecisionReceiptV1ConsumerContract.backendAttested(receipt, ctxEnforced, false))
        assertFalse(
            DecisionReceiptV1ConsumerContract.backendAttested(
                receipt,
                baseContext(backendEnforced = false, backendVerifier = permissive),
                true,
            ),
        )
        assertFalse(
            DecisionReceiptV1ConsumerContract.backendAttested(
                receipt,
                baseContext(backendEnforced = true, backendVerifier = { false }),
                true,
            ),
        )
        assertFalse(
            DecisionReceiptV1ConsumerContract.backendAttested(
                receipt,
                baseContext(backendEnforced = true, backendVerifier = null),
                true,
            ),
        )
    }

    // ---- P1-4b: direct JVM API rejects lone UTF-16 surrogates ----

    @Test
    fun directJvmApisRejectLoneUtf16Surrogates() {
        for (lone in listOf("\uD800", "\uD801", "\uDBFF", "\uDC00", "\uDFFF")) {
            assertThrows(IllegalArgumentException::class.java) {
                DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to lone))
            }
            assertThrows(IllegalArgumentException::class.java) {
                ReceiptRefusal("hold", lone)
            }
            assertFalse(ReceiptRules.isWellFormedUtf16(lone))
            assertFalse(ReceiptRules.isSafeText(lone))
            assertFalse(ReceiptRules.isSafeTextLenient(lone))
        }
        // High surrogate followed by non-low unit is still lone.
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "\uD800x"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReceiptRefusal("hold", "x\uDC00")
        }
        // Valid surrogate pair is accepted and distinct from a replacement-char payload.
        val pair = "\uD83D\uDE00"
        val pairedDigest = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to pair))
        val replacementDigest = DecisionReceiptV1ConsumerContract.canonicalParamsSha256(mapOf("a" to "\uFFFD"))
        assertNotEquals(pairedDigest, replacementDigest)
        assertEquals(pair, ReceiptRefusal("hold", pair).detail)
    }

    // ---- P2/P3: new secret/path patterns and numeric underflow ----

    @Test
    fun newSecretPathPatternsAndNumericUnderflowAreRejected() {
        val leaks = listOf(
            "github_pat_11ABCDEFG0123456789_abcdefghij",
            "sk_live_abcdefgh12345678",
            "xoxe-1234567890-abcdefghij",
            "cat /proc/self/environ",
            "/proc/1234/cmdline",
        )
        for (leak in leaks) {
            val sealed = sealEdited(admittedTemplate) { root ->
                root.obj("decision")["execution_blockers"] = listOf(leak)
            }
            assertRejected(
                DecisionReceiptV1ConsumerContract.verify(sealed, baseContext()),
                DecisionReceiptRejectionCode.PRIVACY_LEAK,
            )
            assertFalse(ReceiptRules.isSafeTextLenient(leak))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":1e-400}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":-1e-400}")
        }
        assertEquals("{\"x\":0e-400}", DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":0e-400}"))
        assertEquals("{\"x\":0.0}", DecisionReceiptV1ConsumerContract.canonicalJson("{\"x\":0.0}"))
    }

    // ---- D2: mutable inputs are frozen into defensive copies ----

    @Test
    fun receiptContextAndDecisionFreezeCollectionsAgainstLaterMutation() {
        val consumed = HashMap<String, String>()
        consumed["rcpt-prior-00000001"] = ""
        val parents = HashMap<String, String>()
        parents["rcpt-parent-00000001"] =
            "sha256:2222222222222222222222222222222222222222222222222222222222222222"
        val trustedBrokers = HashMap<String, String>()
        trustedBrokers["broker-synthetic-0001"] =
            "sha256:1111111111111111111111111111111111111111111111111111111111111111"
        val ctx = ReceiptContext(
            projectId = "proj-synthetic-alpha",
            runId = "run-synthetic-0001",
            taskId = "task-synthetic-0001",
            now = "2027-01-15T12:00:00Z",
            lastSequence = 0,
            consumed = consumed,
            parents = parents,
            trustedBrokers = trustedBrokers,
            lastReceiptId = null,
            deviceId = "pico-space-pro-01",
            hostId = "host-synthetic-01",
            target = "workspace/window/close",
            actionScope = "workspace.window.close",
            impactLevel = "low",
            paramsSha256 = marketParams,
        )
        val sealed = sealTemplate(admittedTemplate)
        val before = assertReadOnly(DecisionReceiptV1ConsumerContract.verify(sealed, ctx))
        val snapshot = ctx.copy()

        consumed.clear()
        consumed["rcpt-positive-admitted"] = "pico-space-pro-01|host-synthetic-01|workspace/window/close|workspace.window.close|low|$marketParams"
        parents.clear()
        parents["rcpt-parent-00000001"] =
            "sha256:9999999999999999999999999999999999999999999999999999999999999999"
        trustedBrokers.clear()

        assertEquals(setOf("rcpt-prior-00000001"), ctx.seenReceiptIds)
        assertEquals("", ctx.consumed["rcpt-prior-00000001"])
        assertNull(ctx.consumed["rcpt-positive-admitted"])
        assertEquals(
            "sha256:2222222222222222222222222222222222222222222222222222222222222222",
            ctx.parents["rcpt-parent-00000001"],
        )
        assertEquals(
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
            ctx.trustedBrokers["broker-synthetic-0001"],
        )
        assertEquals(snapshot, ctx)
        assertEquals(snapshot.hashCode(), ctx.hashCode())
        val after = assertReadOnly(DecisionReceiptV1ConsumerContract.verify(sealed, ctx))
        assertEquals(before, after)
        assertThrows(UnsupportedOperationException::class.java) {
            (ctx.trustedBrokers as MutableMap<String, String>)["broker-evil"] =
                "sha256:7777777777777777777777777777777777777777777777777777777777777777"
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (ctx.parents as MutableMap<String, String>).clear()
        }

        val blockers = ArrayList<String>()
        blockers.add("admission_pending")
        val refusals = ArrayList<ReceiptRefusal>()
        refusals.add(ReceiptRefusal("admission_shortfall", "缺口 2 席，未获准入"))
        val decision = ReceiptDecision(
            ReceiptRecommendation(ReceiptRecommendationStatus.RECOMMENDED, ReceiptRecommendationBasis.SCREENED),
            ReceiptAdmission(ReceiptAdmissionStatus.ADMITTED, 0),
            false,
            blockers,
            null,
            refusals,
        )
        val decisionSnapshot = decision.copy()
        blockers.clear()
        blockers.add("tampered_after_construction")
        refusals.clear()
        refusals.add(ReceiptRefusal("hold", "mutated"))

        assertEquals(listOf("admission_pending"), decision.executionBlockers)
        assertEquals(listOf(ReceiptRefusal("admission_shortfall", "缺口 2 席，未获准入")), decision.refusalReasons)
        assertEquals(decisionSnapshot, decision)
        assertEquals(decisionSnapshot.hashCode(), decision.hashCode())
        assertThrows(UnsupportedOperationException::class.java) {
            (decision.executionBlockers as MutableList<String>).add("x")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (decision.refusalReasons as MutableList<ReceiptRefusal>).clear()
        }
    }

    @Test
    fun receiptContextCopyFreezesFreshMutableInputs() {
        val copiedConsumed = HashMap<String, String>()
        copiedConsumed["rcpt-prior-00000001"] = ""
        val copiedParents = HashMap<String, String>()
        copiedParents["rcpt-parent-00000001"] =
            "sha256:2222222222222222222222222222222222222222222222222222222222222222"
        val copiedBrokers = HashMap<String, String>()
        copiedBrokers["broker-synthetic-0001"] =
            "sha256:1111111111111111111111111111111111111111111111111111111111111111"
        val copied = baseContext().copy(
            consumed = copiedConsumed,
            parents = copiedParents,
            trustedBrokers = copiedBrokers,
        )

        // Mutate every source collection after copy(); the copied context must stay frozen.
        copiedConsumed["rcpt-positive-admitted"] =
            "pico-space-pro-01|host-synthetic-01|workspace/window/close|workspace.window.close|low|$marketParams"
        copiedParents.clear()
        copiedParents["rcpt-parent-00000001"] =
            "sha256:9999999999999999999999999999999999999999999999999999999999999999"
        copiedBrokers.clear()
        copiedBrokers["broker-evil"] =
            "sha256:7777777777777777777777777777777777777777777777777777777777777777"

        assertEquals(setOf("rcpt-prior-00000001"), copied.seenReceiptIds)
        assertEquals("", copied.consumed["rcpt-prior-00000001"])
        assertNull(copied.consumed["rcpt-positive-admitted"])
        assertEquals(
            "sha256:2222222222222222222222222222222222222222222222222222222222222222",
            copied.parents["rcpt-parent-00000001"],
        )
        assertEquals(
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
            copied.trustedBrokers["broker-synthetic-0001"],
        )
        assertNull(copied.trustedBrokers["broker-evil"])
        assertThrows(UnsupportedOperationException::class.java) {
            (copied.consumed as MutableMap<String, String>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (copied.parents as MutableMap<String, String>)["rcpt-parent-00000002"] =
                "sha256:4444444444444444444444444444444444444444444444444444444444444444"
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (copied.trustedBrokers as MutableMap<String, String>)["broker-evil"] =
                "sha256:7777777777777777777777777777777777777777777777777777777777777777"
        }

        // The rogue broker added to the source map is invisible to the copy: verify rejects it.
        val rogueDigest = "sha256:7777777777777777777777777777777777777777777777777777777777777777"
        val rogueBroker = sealEdited(admittedTemplate) { root ->
            root.obj("provenance")["broker_id"] = "broker-evil"
            root.obj("provenance")["broker_digest"] = rogueDigest
        }
        assertRejected(
            DecisionReceiptV1ConsumerContract.verify(rogueBroker, copied),
            DecisionReceiptRejectionCode.BROKER_SPOOF,
        )
        // The source-map pollution of consumed does not make the copy see a replay either.
        val sealed = sealTemplate(admittedTemplate)
        assertReadOnly(DecisionReceiptV1ConsumerContract.verify(sealed, copied))
    }

    @Test
    fun receiptDecisionCopyFreezesFreshMutableInputs() {
        val initialBlockers = ArrayList<String>()
        initialBlockers.add("initial_blocker")
        val initialRefusals = ArrayList<ReceiptRefusal>()
        initialRefusals.add(ReceiptRefusal("admission_shortfall", "缺口 2 席，未获准入"))
        val decision = ReceiptDecision(
            ReceiptRecommendation(ReceiptRecommendationStatus.RECOMMENDED, ReceiptRecommendationBasis.SCREENED),
            ReceiptAdmission(ReceiptAdmissionStatus.REJECTED, 2),
            false,
            initialBlockers,
            null,
            initialRefusals,
        )
        val copiedBlockers = ArrayList<String>()
        copiedBlockers.add("copied_blocker")
        val copiedRefusals = ArrayList<ReceiptRefusal>()
        copiedRefusals.add(ReceiptRefusal("hold", "copied detail"))
        val copied = decision.copy(executionBlockers = copiedBlockers, refusalReasons = copiedRefusals)

        // Mutate every source list after copy(); the copied decision must stay frozen.
        copiedBlockers.clear()
        copiedBlockers.add("tampered_after_copy")
        copiedRefusals.clear()
        copiedRefusals.add(ReceiptRefusal("policy", "tampered_after_copy"))

        assertEquals(listOf("copied_blocker"), copied.executionBlockers)
        assertEquals(listOf(ReceiptRefusal("hold", "copied detail")), copied.refusalReasons)
        assertThrows(UnsupportedOperationException::class.java) {
            (copied.executionBlockers as MutableList<String>).add("x")
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (copied.refusalReasons as MutableList<ReceiptRefusal>).clear()
        }
    }

    @Test
    fun ledgerSnapshotsWithTwoOrMoreEntriesAreUnmodifiable() {
        val ledger = DecisionReceiptLedger.create(
            "proj-synthetic-alpha",
            "run-synthetic-0001",
            "task-synthetic-0001",
        )
        ledger.trustBroker(
            "broker-synthetic-0001",
            "sha256:1111111111111111111111111111111111111111111111111111111111111111",
        )
        ledger.trustBroker(
            "broker-synthetic-0002",
            "sha256:3333333333333333333333333333333333333333333333333333333333333333",
        )
        ledger.recordParent(
            "rcpt-parent-00000001",
            "sha256:2222222222222222222222222222222222222222222222222222222222222222",
        )
        ledger.recordParent(
            "rcpt-parent-00000002",
            "sha256:4444444444444444444444444444444444444444444444444444444444444444",
        )
        ledger.markSeenExternally("rcpt-prior-00000001")
        ledger.markSeenExternally("rcpt-prior-00000002")

        assertEquals(2, ledger.consumed.size)
        assertEquals(2, ledger.parents.size)
        assertEquals(2, ledger.trustedBrokers.size)
        assertThrows(UnsupportedOperationException::class.java) {
            (ledger.consumed as MutableMap<String, String>)["rcpt-evil"] = ""
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (ledger.parents as MutableMap<String, String>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (ledger.trustedBrokers as MutableMap<String, String>)["broker-evil"] =
                "sha256:7777777777777777777777777777777777777777777777777777777777777777"
        }
    }

    // ---- D3: internal helpers are hidden from plain Java via @JvmSynthetic ----

    @Test
    fun internalHelpersAreMarkedJvmSynthetic() {
        val contractClass = DecisionReceiptV1ConsumerContract::class.java
        for (name in listOf("verifyDecoded", "backendAttested", "classifyReuseForLedger", "consumptionFingerprint")) {
            val matches = contractClass.declaredMethods.filter {
                Modifier.isPublic(it.modifiers) && (it.name == name || it.name.startsWith("$name\$"))
            }
            assertTrue("expected declared internal helper $name", matches.isNotEmpty())
            for (method in matches) {
                assertTrue("internal helper must be synthetic: $method", method.isSynthetic)
            }
        }
        val companion = DecisionReceiptOutcome.ExecutionReleased::class.java.declaredClasses
            .first { it.simpleName == "Companion" }
        val factories = companion.declaredMethods.filter { it.name == "release" || it.name.startsWith("release\$") }
        assertTrue("expected internal release factory", factories.isNotEmpty())
        for (method in factories) {
            assertTrue("release factory must be synthetic: $method", method.isSynthetic)
        }
    }
}
