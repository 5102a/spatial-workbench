package com.spatialworkbench.agentworkbench.review

import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonNull
import com.spatialworkbench.agentcore.json.JsonNumber
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonString
import com.spatialworkbench.agentcore.json.JsonValue
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.File

/**
 * Versioned JSON codec for local review state. Uses the pure [MiniJson] AST so it runs in JVM
 * unit tests without Android org.json stubs and fails closed on malformed or inconsistent input.
 */
object ReviewStateCodec {
    const val VERSION: Int = 1

    private val REQUIRED_STATE_FIELDS = listOf(
        "version",
        "works",
        "taskLinks",
        "selectedWorkId",
        "selectedVersionId",
        "viewedVersionIds",
        "issues",
        "changeRequests",
        "decisions",
        "automatedReports",
        "nextIssueSeq",
        "nextReportSeq",
    )

    fun encode(state: ReviewState): String {
        val payload = jsonObject {
            put("version", VERSION)
            put("works", JsonArray(state.works.map(::encodeWork)))
            put("taskLinks", JsonArray(state.taskLinks.map(::encodeTaskLink)))
            put("selectedWorkId", state.selectedWorkId)
            put("selectedVersionId", state.selectedVersionId)
            putStringArray("viewedVersionIds", state.viewedVersionIds)
            put("issues", JsonArray(state.issues.map(::encodeIssue)))
            put("changeRequests", JsonArray(state.changeRequests.map(::encodeChangeRequest)))
            put("decisions", JsonArray(state.decisions.map(::encodeDecision)))
            put("automatedReports", JsonArray(state.automatedReports.map(::encodeReport)))
            put("nextIssueSeq", state.nextIssueSeq)
            put("nextReportSeq", state.nextReportSeq)
        }
        return MiniJson.stringify(payload)
    }

    fun decode(raw: String?): ReviewState? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val obj = runCatching { MiniJson.parseObject(text) }.getOrNull() ?: return null
        if (REQUIRED_STATE_FIELDS.any { !obj.fields.containsKey(it) }) return null
        if (intField(obj, "version") != VERSION) return null
        val works = decodeList(obj, "works", ::decodeWork) ?: return null
        val taskLinks = decodeList(obj, "taskLinks", ::decodeTaskLink) ?: return null
        val selectedWorkId = decodeNullableString(obj, "selectedWorkId") ?: return null
        val selectedVersionId = decodeNullableString(obj, "selectedVersionId") ?: return null
        val viewedVersionIds = decodeStringList(obj, "viewedVersionIds") ?: return null
        val issues = decodeList(obj, "issues", ::decodeIssue) ?: return null
        val changeRequests = decodeList(obj, "changeRequests", ::decodeChangeRequest) ?: return null
        val decisions = decodeList(obj, "decisions", ::decodeDecision) ?: return null
        val automatedReports = decodeList(obj, "automatedReports", ::decodeReport) ?: return null
        val nextIssueSeq = intField(obj, "nextIssueSeq") ?: return null
        val nextReportSeq = intField(obj, "nextReportSeq") ?: return null
        val state = ReviewState(
            works = works,
            taskLinks = taskLinks,
            selectedWorkId = selectedWorkId.value,
            selectedVersionId = selectedVersionId.value,
            viewedVersionIds = viewedVersionIds,
            issues = issues,
            changeRequests = changeRequests,
            decisions = decisions,
            automatedReports = automatedReports,
            nextIssueSeq = nextIssueSeq,
            nextReportSeq = nextReportSeq,
        )
        if (ReviewValidator.validateState(state) != null) return null
        return state
    }

    private fun encodeOrigin(origin: ReviewOrigin): JsonObject = when (origin) {
        is ReviewOrigin.LocalSynthetic -> jsonObject {
            put("kind", origin.kind.wireId)
            put("assetLabel", origin.assetLabel)
        }
        is ReviewOrigin.RemoteTask -> jsonObject {
            put("kind", origin.kind.wireId)
            put("taskId", origin.taskId)
            put("agentId", origin.agentId)
        }
    }

    private fun encodeMedia(media: MediaProfile): JsonObject = jsonObject {
        put("width", media.width)
        put("height", media.height)
        put("frameCount", media.frameCount)
        putStringArray("frameDigests", media.frameDigests)
    }

    private fun encodeWork(work: WorkRecord): JsonObject = jsonObject {
        put("workId", work.workId)
        put("title", work.title)
        put("versions", JsonArray(work.versions.map(::encodeVersion)))
    }

    private fun encodeVersion(version: WorkVersion): JsonObject = jsonObject {
        put("workId", version.workId)
        put("versionId", version.versionId)
        put("versionNumber", version.versionNumber)
        put("displayName", version.displayName)
        put("sourceRef", version.sourceRef)
        put("origin", encodeOrigin(version.origin))
        put("availability", version.availability.wireId)
        put("durationMs", version.durationMs)
        put("media", encodeMedia(version.media))
        put("previousVersionId", version.previousVersionId)
        put("createdAtMs", version.createdAtMs)
    }

    private fun encodeTaskLink(link: TaskWorkLink): JsonObject = when (link) {
        is TaskWorkLink.LocalTask -> jsonObject {
            put("kind", link.kind.wireId)
            put("taskId", link.taskId)
            put("workId", link.workId)
            put("versionId", link.versionId)
        }
        is TaskWorkLink.RemoteTaskLink -> jsonObject {
            put("kind", link.kind.wireId)
            put("taskId", link.taskId)
            put("agentId", link.agentId)
        }
    }

    private fun encodeSpatial(spatial: SpatialTarget): JsonObject = when (spatial) {
        is SpatialTarget.Point -> jsonObject {
            put("kind", spatial.kind.wireId)
            put("x", spatial.x)
            put("y", spatial.y)
        }
        is SpatialTarget.Region -> jsonObject {
            put("kind", spatial.kind.wireId)
            put("left", spatial.left)
            put("top", spatial.top)
            put("right", spatial.right)
            put("bottom", spatial.bottom)
        }
    }

    private fun encodeIssue(issue: ReviewIssue): JsonObject = jsonObject {
        put("issueId", issue.issueId)
        put("versionId", issue.versionId)
        put("timeMs", issue.timeMs?.let { JsonNumber(it) } ?: JsonNull)
        put("spatial", issue.spatial?.let(::encodeSpatial) ?: JsonNull)
        put("text", issue.text)
        put("createdAtMs", issue.createdAtMs)
        put("updatedAtMs", issue.updatedAtMs)
        put("revision", issue.revision)
    }

    private fun encodeComparison(comparison: VersionComparison): JsonObject = jsonObject {
        put("beforeVersionId", comparison.beforeVersionId)
        put("afterVersionId", comparison.afterVersionId)
        put("durationBeforeMs", comparison.durationBeforeMs)
        put("durationAfterMs", comparison.durationAfterMs)
        put("durationDeltaMs", comparison.durationDeltaMs)
        put("timeAlignment", comparison.timeAlignment.wireId)
        put("alignmentNotice", comparison.alignmentNotice)
        put("widthChanged", comparison.widthChanged)
        put("heightChanged", comparison.heightChanged)
        put("frameCountChanged", comparison.frameCountChanged)
        put("sampleCount", comparison.sampleCount)
        put(
            "changedSampleIndices",
            JsonArray(comparison.changedSampleIndices.map { JsonNumber(it) }),
        )
        put("unchangedSampleCount", comparison.unchangedSampleCount)
        put("digest", comparison.digest)
    }

    private fun encodeChangeRequest(request: ChangeRequest): JsonObject = jsonObject {
        put("requestId", request.requestId)
        put("workId", request.workId)
        put("sourceVersionId", request.sourceVersionId)
        put("roundId", request.roundId)
        put("idempotencyKey", request.idempotencyKey)
        putStringArray("issueIds", request.issueIds)
        put("status", request.status.wireId)
        put("targetVersionId", request.targetVersionId)
        put("comparison", request.comparison?.let(::encodeComparison) ?: JsonNull)
        put("remoteDispatchStatus", request.remoteDispatchStatus.wireId)
        put("remoteReceiptStatus", request.remoteReceiptStatus.wireId)
        put("createdAtMs", request.createdAtMs)
    }

    private fun encodeDecision(decision: ReviewDecision): JsonObject = jsonObject {
        put("versionId", decision.versionId)
        put("status", decision.status.wireId)
        put("actor", decision.actor?.wireId)
        put("decidedAtMs", decision.decidedAtMs?.let { JsonNumber(it) } ?: JsonNull)
        put("note", decision.note)
        put("revision", decision.revision)
    }

    private fun encodeReport(report: AutomatedQualityReport): JsonObject = jsonObject {
        put("versionId", report.versionId)
        put("reportId", report.reportId)
        put("summary", report.summary)
        put("reportedAtMs", report.reportedAtMs)
    }

    private fun decodeWork(obj: JsonObject): WorkRecord? {
        val workId = obj.str("workId")?.takeIf { it.isNotBlank() } ?: return null
        val title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return null
        val versions = decodeList(obj, "versions", ::decodeVersion) ?: return null
        return WorkRecord(workId = workId, title = title, versions = versions)
    }

    private fun decodeVersion(obj: JsonObject): WorkVersion? {
        val workId = obj.str("workId")?.takeIf { it.isNotBlank() } ?: return null
        val versionId = obj.str("versionId")?.takeIf { it.isNotBlank() } ?: return null
        val versionNumber = intField(obj, "versionNumber") ?: return null
        val displayName = obj.str("displayName")?.takeIf { it.isNotBlank() } ?: return null
        val sourceRef = obj.str("sourceRef")?.takeIf { it.isNotBlank() } ?: return null
        val origin = decodeOrigin(obj["origin"]) ?: return null
        val availability = VersionAvailability.fromWireId(obj.str("availability")) ?: return null
        val durationMs = longField(obj, "durationMs") ?: return null
        val media = decodeMedia(obj["media"]) ?: return null
        val previousVersionId = decodeNullableString(obj, "previousVersionId") ?: return null
        val createdAtMs = longField(obj, "createdAtMs") ?: return null
        return WorkVersion(
            workId = workId,
            versionId = versionId,
            versionNumber = versionNumber,
            displayName = displayName,
            sourceRef = sourceRef,
            origin = origin,
            availability = availability,
            durationMs = durationMs,
            media = media,
            previousVersionId = previousVersionId.value,
            createdAtMs = createdAtMs,
        )
    }

    private fun decodeOrigin(value: JsonValue?): ReviewOrigin? {
        val obj = value as? JsonObject ?: return null
        val kind = ReviewOriginKind.fromWireId(obj.str("kind")) ?: return null
        return when (kind) {
            ReviewOriginKind.LOCAL_SYNTHETIC -> {
                val label = obj.str("assetLabel")?.takeIf { it.isNotBlank() } ?: return null
                ReviewOrigin.LocalSynthetic(label)
            }
            ReviewOriginKind.REMOTE_TASK -> {
                val taskId = obj.str("taskId")?.takeIf { it.isNotBlank() } ?: return null
                val agentId = decodeNullableString(obj, "agentId") ?: return null
                ReviewOrigin.RemoteTask(taskId, agentId.value)
            }
        }
    }

    private fun decodeMedia(value: JsonValue?): MediaProfile? {
        val obj = value as? JsonObject ?: return null
        val width = intField(obj, "width") ?: return null
        val height = intField(obj, "height") ?: return null
        val frameCount = intField(obj, "frameCount") ?: return null
        val digests = decodeStringList(obj, "frameDigests") ?: return null
        if (digests.any { it.isBlank() }) return null
        return MediaProfile(width = width, height = height, frameCount = frameCount, frameDigests = digests)
    }

    private fun decodeTaskLink(obj: JsonObject): TaskWorkLink? {
        val kind = ReviewOriginKind.fromWireId(obj.str("kind")) ?: return null
        val taskId = obj.str("taskId")?.takeIf { it.isNotBlank() } ?: return null
        return when (kind) {
            ReviewOriginKind.LOCAL_SYNTHETIC -> {
                val workId = obj.str("workId")?.takeIf { it.isNotBlank() } ?: return null
                val versionId = obj.str("versionId")?.takeIf { it.isNotBlank() } ?: return null
                TaskWorkLink.LocalTask(taskId, workId, versionId)
            }
            ReviewOriginKind.REMOTE_TASK -> {
                val agentId = decodeNullableString(obj, "agentId") ?: return null
                TaskWorkLink.RemoteTaskLink(taskId, agentId.value)
            }
        }
    }

    private fun decodeSpatial(value: JsonValue?): SpatialTarget? {
        val obj = value as? JsonObject ?: return null
        val kind = SpatialTargetKind.fromWireId(obj.str("kind")) ?: return null
        return when (kind) {
            SpatialTargetKind.POINT -> {
                val x = floatField(obj, "x") ?: return null
                val y = floatField(obj, "y") ?: return null
                SpatialTarget.Point(x, y)
            }
            SpatialTargetKind.REGION -> {
                val left = floatField(obj, "left") ?: return null
                val top = floatField(obj, "top") ?: return null
                val right = floatField(obj, "right") ?: return null
                val bottom = floatField(obj, "bottom") ?: return null
                SpatialTarget.Region(left, top, right, bottom)
            }
        }
    }

    private fun decodeIssue(obj: JsonObject): ReviewIssue? {
        val issueId = obj.str("issueId")?.takeIf { it.isNotBlank() } ?: return null
        val versionId = obj.str("versionId")?.takeIf { it.isNotBlank() } ?: return null
        val timeMs = decodeNullableLong(obj, "timeMs") ?: return null
        val spatial = when (val raw = obj["spatial"]) {
            null -> return null
            JsonNull -> null
            else -> decodeSpatial(raw) ?: return null
        }
        val text = obj.str("text")?.takeIf { it.isNotBlank() } ?: return null
        val createdAtMs = longField(obj, "createdAtMs") ?: return null
        val updatedAtMs = longField(obj, "updatedAtMs") ?: return null
        val revision = intField(obj, "revision") ?: return null
        return ReviewIssue(
            issueId = issueId,
            versionId = versionId,
            timeMs = timeMs.value,
            spatial = spatial,
            text = text,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
            revision = revision,
        )
    }

    private fun decodeComparison(value: JsonValue?): VersionComparison? {
        val obj = value as? JsonObject ?: return null
        val before = obj.str("beforeVersionId")?.takeIf { it.isNotBlank() } ?: return null
        val after = obj.str("afterVersionId")?.takeIf { it.isNotBlank() } ?: return null
        val durationBefore = longField(obj, "durationBeforeMs") ?: return null
        val durationAfter = longField(obj, "durationAfterMs") ?: return null
        val durationDelta = longField(obj, "durationDeltaMs") ?: return null
        val alignment = TimeAlignment.fromWireId(obj.str("timeAlignment")) ?: return null
        val notice = decodeNullableString(obj, "alignmentNotice") ?: return null
        val widthChanged = obj.bool("widthChanged") ?: return null
        val heightChanged = obj.bool("heightChanged") ?: return null
        val frameCountChanged = obj.bool("frameCountChanged") ?: return null
        val sampleCount = intField(obj, "sampleCount") ?: return null
        val changedSamples = decodeIntList(obj, "changedSampleIndices") ?: return null
        val unchangedSamples = intField(obj, "unchangedSampleCount") ?: return null
        val digest = obj.str("digest")?.takeIf { it.isNotBlank() } ?: return null
        return VersionComparison(
            beforeVersionId = before,
            afterVersionId = after,
            durationBeforeMs = durationBefore,
            durationAfterMs = durationAfter,
            durationDeltaMs = durationDelta,
            timeAlignment = alignment,
            alignmentNotice = notice.value,
            widthChanged = widthChanged,
            heightChanged = heightChanged,
            frameCountChanged = frameCountChanged,
            sampleCount = sampleCount,
            changedSampleIndices = changedSamples,
            unchangedSampleCount = unchangedSamples,
            digest = digest,
        )
    }

    private fun decodeChangeRequest(obj: JsonObject): ChangeRequest? {
        val requestId = obj.str("requestId")?.takeIf { it.isNotBlank() } ?: return null
        val workId = obj.str("workId")?.takeIf { it.isNotBlank() } ?: return null
        val sourceVersionId = obj.str("sourceVersionId")?.takeIf { it.isNotBlank() } ?: return null
        val roundId = obj.str("roundId")?.takeIf { it.isNotBlank() } ?: return null
        val idempotencyKey = obj.str("idempotencyKey")?.takeIf { it.isNotBlank() } ?: return null
        val issueIds = decodeStringList(obj, "issueIds") ?: return null
        val status = ChangeRequestStatus.fromWireId(obj.str("status")) ?: return null
        val targetVersionId = decodeNullableString(obj, "targetVersionId") ?: return null
        val comparison = when (val raw = obj["comparison"]) {
            null -> return null
            JsonNull -> null
            is JsonObject -> decodeComparison(raw) ?: return null
            else -> return null
        }
        val remoteDispatchStatus = RemoteDispatchStatus.fromWireId(obj.str("remoteDispatchStatus"))
            ?: return null
        val remoteReceiptStatus = RemoteReceiptStatus.fromWireId(obj.str("remoteReceiptStatus"))
            ?: return null
        val createdAtMs = longField(obj, "createdAtMs") ?: return null
        return ChangeRequest(
            requestId = requestId,
            workId = workId,
            sourceVersionId = sourceVersionId,
            roundId = roundId,
            idempotencyKey = idempotencyKey,
            issueIds = issueIds,
            status = status,
            targetVersionId = targetVersionId.value,
            comparison = comparison,
            remoteDispatchStatus = remoteDispatchStatus,
            remoteReceiptStatus = remoteReceiptStatus,
            createdAtMs = createdAtMs,
        )
    }

    private fun decodeDecision(obj: JsonObject): ReviewDecision? {
        val versionId = obj.str("versionId")?.takeIf { it.isNotBlank() } ?: return null
        val status = ReviewDecisionStatus.fromWireId(obj.str("status")) ?: return null
        val actor = when (val raw = obj["actor"]) {
            null -> return null
            JsonNull -> null
            is JsonString -> ReviewDecisionActor.fromWireId(raw.value) ?: return null
            else -> return null
        }
        val decidedAtMs = decodeNullableLong(obj, "decidedAtMs") ?: return null
        val note = decodeNullableString(obj, "note") ?: return null
        val revision = intField(obj, "revision") ?: return null
        return ReviewDecision(
            versionId = versionId,
            status = status,
            actor = actor,
            decidedAtMs = decidedAtMs.value,
            note = note.value,
            revision = revision,
        )
    }

    private fun decodeReport(obj: JsonObject): AutomatedQualityReport? {
        val versionId = obj.str("versionId")?.takeIf { it.isNotBlank() } ?: return null
        val reportId = obj.str("reportId")?.takeIf { it.isNotBlank() } ?: return null
        val summary = obj.str("summary")?.takeIf { it.isNotBlank() } ?: return null
        val reportedAtMs = longField(obj, "reportedAtMs") ?: return null
        return AutomatedQualityReport(
            versionId = versionId,
            reportId = reportId,
            summary = summary,
            reportedAtMs = reportedAtMs,
        )
    }

    private fun <T> decodeList(
        obj: JsonObject,
        key: String,
        decoder: (JsonObject) -> T?,
    ): List<T>? {
        val array = obj.arr(key) ?: return null
        val out = ArrayList<T>(array.items.size)
        for (item in array.items) {
            val itemObj = item as? JsonObject ?: return null
            val decoded = decoder(itemObj) ?: return null
            out.add(decoded)
        }
        return out
    }

    private fun decodeStringList(obj: JsonObject, key: String): List<String>? {
        val array = obj.arr(key) ?: return null
        val out = ArrayList<String>(array.items.size)
        for (item in array.items) {
            val value = (item as? JsonString)?.value ?: return null
            out.add(value)
        }
        return out
    }

    private fun decodeIntList(obj: JsonObject, key: String): List<Int>? {
        val array = obj.arr(key) ?: return null
        val out = ArrayList<Int>(array.items.size)
        for (item in array.items) {
            val number = item as? JsonNumber ?: return null
            val value = number.value
            if (!value.isFinite() || value != value.toLong().toDouble()) return null
            val longValue = value.toLong()
            if (longValue < Int.MIN_VALUE || longValue > Int.MAX_VALUE) return null
            out.add(longValue.toInt())
        }
        return out
    }

    private data class NullableString(val value: String?)

    private fun decodeNullableString(obj: JsonObject, key: String): NullableString? {
        val raw = obj[key] ?: return null
        return when (raw) {
            JsonNull -> NullableString(null)
            is JsonString -> {
                if (raw.value.isBlank()) return null
                NullableString(raw.value)
            }
            else -> null
        }
    }

    private fun decodeNullableLong(obj: JsonObject, key: String): NullableLong? {
        val raw = obj[key] ?: return null
        return when (raw) {
            JsonNull -> NullableLong(null)
            is JsonNumber -> {
                val value = raw.value
                if (!value.isFinite() || value != value.toLong().toDouble()) return null
                NullableLong(value.toLong())
            }
            else -> null
        }
    }

    private data class NullableLong(val value: Long?)

    private fun intField(obj: JsonObject, key: String): Int? {
        val longValue = longField(obj, key) ?: return null
        if (longValue < Int.MIN_VALUE || longValue > Int.MAX_VALUE) return null
        return longValue.toInt()
    }

    private fun longField(obj: JsonObject, key: String): Long? {
        val number = obj[key] as? JsonNumber ?: return null
        val value = number.value
        if (!value.isFinite() || value != value.toLong().toDouble()) return null
        return value.toLong()
    }

    private fun floatField(obj: JsonObject, key: String): Float? {
        val number = obj[key] as? JsonNumber ?: return null
        val value = number.value.toFloat()
        if (!value.isFinite()) return null
        return value
    }
}

/**
 * Persists review state JSON to a caller-supplied state file. Callers must point this at a
 * dedicated review state path, never at source media/original work files.
 */
class ReviewStateFileStore(private val file: File) {
    fun save(json: String) {
        val target = file.absoluteFile
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val temp = File(parent, target.name + ".tmp")
        temp.writeText(json, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(json, Charsets.UTF_8)
            temp.delete()
        }
    }

    fun load(): String? = if (file.isFile) file.readText(Charsets.UTF_8) else null
}
