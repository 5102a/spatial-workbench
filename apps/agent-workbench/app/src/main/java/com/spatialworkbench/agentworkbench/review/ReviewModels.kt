package com.spatialworkbench.agentworkbench.review

import java.security.MessageDigest

/**
 * KR1.8 REVIEW-01..04 local two-version review models.
 *
 * Everything in this package is pure JVM state and deterministic validation/comparison logic so
 * that it can be exercised by JVM unit tests without an Android runtime, real media files, or a
 * connected AetherDesk host. Remote task dispatch and receipts are explicitly modelled as
 * upstream-unavailable and are never reported as sent or received.
 */

enum class ReviewOriginKind(val wireId: String) {
    LOCAL_SYNTHETIC("local_synthetic"),
    REMOTE_TASK("remote_task"),
    ;

    companion object {
        fun fromWireId(value: String?): ReviewOriginKind? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

sealed interface ReviewOrigin {
    val kind: ReviewOriginKind
    val label: String

    data class LocalSynthetic(val assetLabel: String) : ReviewOrigin {
        override val kind: ReviewOriginKind get() = ReviewOriginKind.LOCAL_SYNTHETIC
        override val label: String get() = "local_synthetic:$assetLabel"
    }

    /**
     * Remote task origin. Upstream AetherDesk task/receipt integration is not implemented yet, so
     * this origin is always reported as not connected and can never be opened or approved locally.
     */
    data class RemoteTask(val taskId: String, val agentId: String? = null) : ReviewOrigin {
        override val kind: ReviewOriginKind get() = ReviewOriginKind.REMOTE_TASK
        override val label: String get() = "remote_task:$taskId"
        val connected: Boolean get() = false
    }
}

enum class VersionAvailability(val wireId: String) {
    AVAILABLE("available"),
    MISSING("missing"),
    EXPIRED("expired"),
    UNREADABLE("unreadable"),
    ;

    companion object {
        fun fromWireId(value: String?): VersionAvailability? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

data class MediaProfile(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val frameDigests: List<String>,
) {
    val sampleCount: Int get() = frameDigests.size
}

data class WorkVersion(
    val workId: String,
    val versionId: String,
    val versionNumber: Int,
    val displayName: String,
    val sourceRef: String,
    val origin: ReviewOrigin,
    val availability: VersionAvailability = VersionAvailability.AVAILABLE,
    val durationMs: Long,
    val media: MediaProfile,
    val previousVersionId: String? = null,
    val createdAtMs: Long = 0L,
) {
    val stableKey: String get() = "$workId#$versionId"

    /** Distinguishes same-name versions by stable version id, ordinal and origin. */
    val disambiguatedLabel: String
        get() = "$displayName · v$versionNumber · $versionId · ${origin.kind.wireId}"
}

data class WorkRecord(
    val workId: String,
    val title: String,
    val versions: List<WorkVersion>,
)

sealed interface TaskWorkLink {
    val taskId: String
    val kind: ReviewOriginKind

    data class LocalTask(
        override val taskId: String,
        val workId: String,
        val versionId: String,
    ) : TaskWorkLink {
        override val kind: ReviewOriginKind get() = ReviewOriginKind.LOCAL_SYNTHETIC
    }

    data class RemoteTaskLink(
        override val taskId: String,
        val agentId: String? = null,
    ) : TaskWorkLink {
        override val kind: ReviewOriginKind get() = ReviewOriginKind.REMOTE_TASK
    }
}

data class VersionListEntry(
    val workId: String,
    val versionId: String,
    val versionNumber: Int,
    val displayName: String,
    val disambiguatedLabel: String,
    val origin: ReviewOrigin,
    val availability: VersionAvailability,
    val durationMs: Long,
    val previousVersionId: String?,
)

enum class ReviewOpenError(val wireId: String) {
    TASK_NOT_FOUND("task_not_found"),
    REMOTE_TASK_NOT_CONNECTED("remote_task_not_connected"),
    WORK_NOT_FOUND("work_not_found"),
    VERSION_NOT_FOUND("version_not_found"),
    VERSION_NOT_IN_WORK("version_not_in_work"),
    SOURCE_UNAVAILABLE("source_unavailable"),
}

sealed interface ReviewOpenResult {
    data class Opened(
        val workId: String,
        val version: WorkVersion,
        val viaTaskId: String?,
        val wasAlreadyViewed: Boolean,
        val switchNotice: VersionSwitchNotice? = null,
    ) : ReviewOpenResult

    data class Rejected(
        val error: ReviewOpenError,
        val detail: String,
    ) : ReviewOpenResult
}

sealed interface ReviewSelectionResult {
    data class Selected(
        val entry: VersionListEntry,
        val switchNotice: VersionSwitchNotice? = null,
    ) : ReviewSelectionResult
    data class Rejected(val error: ReviewOpenError, val detail: String) : ReviewSelectionResult
}

enum class CatalogError(val wireId: String) {
    INVALID_WORK("invalid_work"),
    DUPLICATE_WORK_ID("duplicate_work_id"),
    DUPLICATE_VERSION_ID("duplicate_version_id"),
    TASK_ID_REQUIRED("task_id_required"),
    TASK_ID_INVALID("task_id_invalid"),
    TASK_DUPLICATE("task_duplicate"),
    WORK_NOT_FOUND("work_not_found"),
    VERSION_NOT_FOUND("version_not_found"),
    VERSION_NOT_IN_WORK("version_not_in_work"),
    ORIGIN_NOT_LOCAL_SYNTHETIC("origin_not_local_synthetic"),
}

sealed interface WorkRegistrationResult {
    data class Accepted(val work: WorkRecord) : WorkRegistrationResult
    data class Rejected(val error: CatalogError, val detail: String) : WorkRegistrationResult
}

sealed interface TaskLinkResult {
    data class Linked(val link: TaskWorkLink) : TaskLinkResult
    data class Rejected(val error: CatalogError, val detail: String) : TaskLinkResult
}

enum class SpatialTargetKind(val wireId: String) {
    POINT("point"),
    REGION("region"),
    ;

    companion object {
        fun fromWireId(value: String?): SpatialTargetKind? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

/**
 * Spatial localization of an issue.
 *
 * Drafts handed to [ReviewWorkspace.submitIssue] / [ReviewWorkspace.updateIssue] carry viewport-normalized
 * coordinates. Once persisted, [ReviewIssue.spatial] is normalized against the active picture: the
 * coordinate space is the content rect itself, so the same picture pixel stores the same value
 * under a full-frame landscape viewport and a letterboxed portrait viewport.
 */
sealed interface SpatialTarget {
    val kind: SpatialTargetKind

    data class Point(val x: Float, val y: Float) : SpatialTarget {
        override val kind: SpatialTargetKind get() = SpatialTargetKind.POINT
    }

    data class Region(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) : SpatialTarget {
        fun edgeValue(edge: SpatialEdge): Float = when (edge) {
            SpatialEdge.LEFT -> left
            SpatialEdge.TOP -> top
            SpatialEdge.RIGHT -> right
            SpatialEdge.BOTTOM -> bottom
        }

        override val kind: SpatialTargetKind get() = SpatialTargetKind.REGION
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }
}

/** One edge of a region target, used to express partial (single-edge) viewport edits. */
enum class SpatialEdge { LEFT, TOP, RIGHT, BOTTOM }

/**
 * Normalized active picture rectangle (contentRect) inside the playback viewport.
 *
 * Coordinates share the same [0,1] viewport-normalized space as [SpatialTarget]. Letterbox or
 * pillarbox bars live outside this rectangle and must never receive issue annotations.
 */
data class ContentRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun containsPoint(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    fun contains(spatial: SpatialTarget): Boolean = when (spatial) {
        is SpatialTarget.Point -> containsPoint(spatial.x, spatial.y)
        is SpatialTarget.Region ->
            spatial.left >= left &&
                spatial.right <= right &&
                spatial.top >= top &&
                spatial.bottom <= bottom
    }

    /**
     * Maps a viewport-normalized [spatial] target that lies inside this rectangle to content-relative
     * coordinates: `relX = (x - left) / width`, `relY = (y - top) / height`. Arithmetic runs in
     * Double so results do not depend on float rounding of the bar widths.
     */
    fun toContentRelative(spatial: SpatialTarget): SpatialTarget = when (spatial) {
        is SpatialTarget.Point -> SpatialTarget.Point(relativeX(spatial.x), relativeY(spatial.y))
        is SpatialTarget.Region -> SpatialTarget.Region(
            left = relativeX(spatial.left),
            top = relativeY(spatial.top),
            right = relativeX(spatial.right),
            bottom = relativeY(spatial.bottom),
        )
    }

    private fun relativeX(x: Float): Float =
        ((x.toDouble() - left.toDouble()) / (right.toDouble() - left.toDouble())).toFloat()
    /**
     * Inverse of [toContentRelative]: maps a persisted content-relative target back to viewport
     * coordinates of this rectangle. Only used to pre-fill edit boxes; never persisted.
     */
    fun fromContentRelative(spatial: SpatialTarget): SpatialTarget = when (spatial) {
        is SpatialTarget.Point -> SpatialTarget.Point(absoluteX(spatial.x), absoluteY(spatial.y))
        is SpatialTarget.Region -> SpatialTarget.Region(
            left = absoluteX(spatial.left),
            top = absoluteY(spatial.top),
            right = absoluteX(spatial.right),
            bottom = absoluteY(spatial.bottom),
        )
    }

    /** Single-axis viewport -> content-relative conversion for partial edits. */
    fun toRelativeX(value: Float): Float = relativeX(value)

    fun toRelativeY(value: Float): Float = relativeY(value)

    /** True when a viewport x/y component lies inside this rectangle (never in a bar). */
    fun containsViewportX(value: Float): Boolean = value >= left && value <= right

    fun containsViewportY(value: Float): Boolean = value >= top && value <= bottom

    private fun absoluteX(value: Float): Float =
        (left.toDouble() + value.toDouble() * (right.toDouble() - left.toDouble())).toFloat()

    private fun absoluteY(value: Float): Float =
        (top.toDouble() + value.toDouble() * (bottom.toDouble() - top.toDouble())).toFloat()


    private fun relativeY(y: Float): Float =
        ((y.toDouble() - top.toDouble()) / (bottom.toDouble() - top.toDouble())).toFloat()
}

/** Active picture rectangle bound to the version it was computed for. Never serialized. */
data class VersionContentRect(
    val versionId: String,
    val contentRect: ContentRect,
)

sealed interface ContentRectResult {
    data class Bound(val binding: VersionContentRect) : ContentRectResult
    data class Rejected(val error: IssueInputError, val detail: String) : ContentRectResult
}

object ReviewViewportGeometry {
    /**
     * Computes the centered content rectangle for [media] fitted inside a viewport of
     * [viewportWidth] x [viewportHeight]. Returns null for zero/invalid dimensions or when the
     * active area rounds to zero extent.
     */
    fun contentRect(media: MediaProfile, viewportWidth: Int, viewportHeight: Int): ContentRect? =
        fitRect(media.width, media.height, viewportWidth, viewportHeight)

    fun fitRect(mediaWidth: Int, mediaHeight: Int, viewportWidth: Int, viewportHeight: Int): ContentRect? {
        if (mediaWidth <= 0 || mediaHeight <= 0 || viewportWidth <= 0 || viewportHeight <= 0) return null
        val mediaAspect = mediaWidth.toDouble() / mediaHeight.toDouble()
        val viewportAspect = viewportWidth.toDouble() / viewportHeight.toDouble()
        val rect = if (mediaAspect > viewportAspect) {
            // Letterbox: full width, bars top/bottom.
            val activeHeight = (viewportWidth.toDouble() / mediaAspect) / viewportHeight.toDouble()
            val top = ((1.0 - activeHeight) / 2.0).toFloat()
            ContentRect(0f, top, 1f, 1f - top)
        } else if (mediaAspect < viewportAspect) {
            // Pillarbox: full height, bars left/right.
            val activeWidth = (viewportHeight.toDouble() * mediaAspect) / viewportWidth.toDouble()
            val left = ((1.0 - activeWidth) / 2.0).toFloat()
            ContentRect(left, 0f, 1f - left, 1f)
        } else {
            ContentRect(0f, 0f, 1f, 1f)
        }
        // An extreme aspect ratio can round the active area to zero extent; that is not a rectangle.
        return rect.takeUnless { it.width <= 0f || it.height <= 0f }
    }
}

data class VersionSwitchNotice(
    val fromVersionId: String,
    val toVersionId: String,
    val durationBeforeMs: Long,
    val durationAfterMs: Long,
    val durationDeltaMs: Long,
    val timeAlignment: TimeAlignment,
    val requiresAttention: Boolean,
    val message: String,
)

data class PlaybackState(
    val versionId: String,
    val positionMs: Long,
    val isPaused: Boolean,
    val durationMs: Long,
) {
    /** Absolute distance to [timeMs]; saturates at [Long.MAX_VALUE] instead of overflowing. */
    fun errorAgainstMs(timeMs: Long): Long {
        val distance = if (positionMs >= timeMs) positionMs - timeMs else timeMs - positionMs
        return if (distance < 0L) Long.MAX_VALUE else distance
    }
}

enum class PlaybackError(val wireId: String) {
    NO_SELECTED_VERSION("no_selected_version"),
    NEGATIVE_POSITION("negative_position"),
    POSITION_OUT_OF_RANGE("position_out_of_range"),
    ;

    companion object {
        fun fromWireId(value: String?): PlaybackError? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

sealed interface PlaybackSeekResult {
    data class Positioned(val state: PlaybackState, val suggestedPositionMs: Long? = null) : PlaybackSeekResult
    data class Rejected(
        val error: PlaybackError,
        val detail: String,
        val suggestedPositionMs: Long? = null,
    ) : PlaybackSeekResult
}

data class IssueDraft(
    val versionId: String,
    val timeMs: Long? = null,
    val spatial: SpatialTarget? = null,
    val text: String,
    val contentRect: ContentRect? = null,
)

data class PauseCursor(
    val versionId: String,
    val positionMs: Long,
    val isPaused: Boolean,
)

enum class IssueInputError(val wireId: String) {
    VERSION_REQUIRED("version_required"),
    VERSION_ID_INVALID("version_id_invalid"),
    VERSION_NOT_SELECTED("version_not_selected"),
    ISSUE_VERSION_MISMATCH("issue_version_mismatch"),
    UNKNOWN_VERSION("unknown_version"),
    REMOTE_VERSION_NOT_CONNECTED("remote_version_not_connected"),
    SOURCE_UNAVAILABLE("source_unavailable"),
    CURSOR_VERSION_MISMATCH("cursor_version_mismatch"),
    NOT_PAUSED("not_paused"),
    NEGATIVE_TIME("negative_time"),
    TIME_OUT_OF_RANGE("time_out_of_range"),
    SPATIAL_OUTSIDE_CONTENT_RECT("spatial_outside_content_rect"),
    CONTENT_RECT_INVALID("content_rect_invalid"),
    LOCATION_REQUIRED("location_required"),
    EMPTY_TEXT("empty_text"),
    NON_FINITE_COORDINATE("non_finite_coordinate"),
    POINT_OUT_OF_BOUNDS("point_out_of_bounds"),
    REGION_OUT_OF_BOUNDS("region_out_of_bounds"),
    REGION_INVALID("region_invalid"),
    ISSUE_ID_INVALID("issue_id_invalid"),
    DUPLICATE_ISSUE_ID("duplicate_issue_id"),
    ISSUE_NOT_FOUND("issue_not_found"),
}

data class ReviewIssue(
    val issueId: String,
    val versionId: String,
    val timeMs: Long?,
    val spatial: SpatialTarget?,
    val text: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val revision: Int,
) {
    val hasTimePoint: Boolean get() = timeMs != null
    val hasSpatial: Boolean get() = spatial != null
}

sealed interface IssueSubmitResult {
    data class Accepted(val issue: ReviewIssue) : IssueSubmitResult

    data class Rejected(
        val error: IssueInputError,
        val detail: String,
        val suggestedTimeMs: Long? = null,
        val suggestedSpatial: SpatialTarget? = null,
    ) : IssueSubmitResult
}

data class ReviewIssueView(
    val issue: ReviewIssue,
    val belongsToSelectedVersion: Boolean,
    val versionLabel: String?,
)

enum class ChangeRequestStatus(val wireId: String) {
    WAITING_FOR_NEW_VERSION("waiting_for_new_version"),
    READY_FOR_COMPARISON("ready_for_comparison"),
    ;

    companion object {
        fun fromWireId(value: String?): ChangeRequestStatus? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

enum class RemoteDispatchStatus(val wireId: String) {
    NOT_IMPLEMENTED_UPSTREAM("not_implemented_upstream"),
    ;

    companion object {
        fun fromWireId(value: String?): RemoteDispatchStatus? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

enum class RemoteReceiptStatus(val wireId: String) {
    NOT_AVAILABLE_UPSTREAM("not_available_upstream"),
    ;

    companion object {
        fun fromWireId(value: String?): RemoteReceiptStatus? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

enum class TimeAlignment(val wireId: String) {
    EXACT("exact"),
    UNAVAILABLE_DURATION_CHANGED("unavailable_duration_changed"),
    ;

    companion object {
        fun fromWireId(value: String?): TimeAlignment? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

data class VersionComparison(
    val beforeVersionId: String,
    val afterVersionId: String,
    val durationBeforeMs: Long,
    val durationAfterMs: Long,
    val durationDeltaMs: Long,
    val timeAlignment: TimeAlignment,
    val alignmentNotice: String?,
    val widthChanged: Boolean,
    val heightChanged: Boolean,
    val frameCountChanged: Boolean,
    val sampleCount: Int,
    val changedSampleIndices: List<Int>,
    val unchangedSampleCount: Int,
    val digest: String,
) {
    val hasDifferences: Boolean
        get() = durationDeltaMs != 0L ||
            widthChanged ||
            heightChanged ||
            frameCountChanged ||
            changedSampleIndices.isNotEmpty()
}

data class ChangeRequest(
    val requestId: String,
    val workId: String,
    val sourceVersionId: String,
    val roundId: String,
    val idempotencyKey: String,
    val issueIds: List<String>,
    val status: ChangeRequestStatus,
    val targetVersionId: String? = null,
    val comparison: VersionComparison? = null,
    val remoteDispatchStatus: RemoteDispatchStatus = RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM,
    val remoteReceiptStatus: RemoteReceiptStatus = RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM,
    val createdAtMs: Long,
)

enum class RemoteDispatchOutcome(val wireId: String) {
    NOT_IMPLEMENTED_UPSTREAM("not_implemented_upstream"),
}

interface ReviewRemoteDispatchPort {
    fun requestRevision(request: ChangeRequest): RemoteDispatchOutcome
}

object UpstreamUnavailableReviewDispatchPort : ReviewRemoteDispatchPort {
    override fun requestRevision(request: ChangeRequest): RemoteDispatchOutcome =
        RemoteDispatchOutcome.NOT_IMPLEMENTED_UPSTREAM
}

enum class ChangeRequestError(val wireId: String) {
    NO_SELECTED_VERSION("no_selected_version"),
    VERSION_ID_INVALID("version_id_invalid"),
    ROUND_ID_REQUIRED("round_id_required"),
    ROUND_ID_INVALID("round_id_invalid"),
    ISSUES_REQUIRED("issues_required"),
    ISSUE_ID_INVALID("issue_id_invalid"),
    UNKNOWN_ISSUE("unknown_issue"),
    ISSUE_VERSION_MISMATCH("issue_version_mismatch"),
    DUPLICATE_ISSUE_IDS("duplicate_issue_ids"),
    REQUEST_NOT_FOUND("request_not_found"),
    SOURCE_VERSION_NOT_FOUND("source_version_not_found"),
    TARGET_VERSION_NOT_FOUND("target_version_not_found"),
    TARGET_VERSION_WRONG_WORK("target_version_wrong_work"),
    TARGET_VERSION_SAME_AS_SOURCE("target_version_same_as_source"),
    TARGET_VERSION_UNAVAILABLE("target_version_unavailable"),
}

sealed interface ChangeRequestSubmitResult {
    data class Accepted(val request: ChangeRequest, val reused: Boolean) : ChangeRequestSubmitResult
    data class Rejected(val error: ChangeRequestError, val detail: String) : ChangeRequestSubmitResult
}

sealed interface ChangeRequestAttachResult {
    data class Attached(val request: ChangeRequest) : ChangeRequestAttachResult
    data class Rejected(val error: ChangeRequestError, val detail: String) : ChangeRequestAttachResult
}

sealed interface VersionComparisonResult {
    data class Compared(val comparison: VersionComparison) : VersionComparisonResult
    data class Rejected(val detail: String) : VersionComparisonResult
}

/**
 * Result of projecting a time point from [sourceVersionId] onto [targetVersionId].
 *
 * When durations differ, time points are never silently remapped: [Rejected] carries an explicit
 * warning instead of a guessed offset.
 */
sealed interface TimeProjectionResult {
    data class Projected(val timeMs: Long, val exact: Boolean = true) : TimeProjectionResult
    data class Rejected(val detail: String) : TimeProjectionResult
}

enum class ReviewDecisionStatus(val wireId: String) {
    PENDING_REVIEW("pending_review"),
    NEEDS_CHANGES("needs_changes"),
    APPROVED("approved"),
    ;

    companion object {
        fun fromWireId(value: String?): ReviewDecisionStatus? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

enum class ReviewDecisionActor(val wireId: String) {
    HUMAN_OPERATOR("human_operator"),
    AUTOMATED_QUALITY_REPORT("automated_quality_report"),
    ;

    companion object {
        fun fromWireId(value: String?): ReviewDecisionActor? {
            val normalized = value?.trim() ?: return null
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

data class HumanDecisionTrigger(
    val actor: ReviewDecisionActor = ReviewDecisionActor.HUMAN_OPERATOR,
    val explicitConfirmation: Boolean = false,
    val channel: String = "explicit_ui",
)

data class ReviewDecision(
    val versionId: String,
    val status: ReviewDecisionStatus = ReviewDecisionStatus.PENDING_REVIEW,
    val actor: ReviewDecisionActor? = null,
    val decidedAtMs: Long? = null,
    val note: String? = null,
    val revision: Int = 0,
)

data class AutomatedQualityReport(
    val versionId: String,
    val reportId: String,
    val summary: String,
    val reportedAtMs: Long,
)

enum class ReviewDecisionError(val wireId: String) {
    UNKNOWN_VERSION("unknown_version"),
    VERSION_ID_INVALID("version_id_invalid"),
    VERSION_UNAVAILABLE("version_unavailable"),
    HUMAN_TRIGGER_REQUIRED("human_trigger_required"),
    EXPLICIT_CONFIRMATION_REQUIRED("explicit_confirmation_required"),
    EMPTY_REPORT_ID("empty_report_id"),
    REPORT_ID_INVALID("report_id_invalid"),
    EMPTY_REPORT_SUMMARY("empty_report_summary"),
    DUPLICATE_REPORT_ID("duplicate_report_id"),
}

sealed interface ReviewDecisionResult {
    data class Accepted(
        val decision: ReviewDecision,
        val reused: Boolean = false,
    ) : ReviewDecisionResult
    data class Rejected(val error: ReviewDecisionError, val detail: String) : ReviewDecisionResult
}

sealed interface AutomatedReportResult {
    data class Accepted(
        val report: AutomatedQualityReport,
        val humanDecision: ReviewDecision,
    ) : AutomatedReportResult

    data class Rejected(val error: ReviewDecisionError, val detail: String) : AutomatedReportResult
}

/**
 * Injection seam for side effects that local review must never trigger.
 *
 * Current production code has zero call sites: [ReviewWorkspace] never invokes any method on this
 * port. Zero side effects are therefore guaranteed structurally by the absence of calls; tests
 * inject a counting stub to assert the invariant, and future wiring must keep that count at zero
 * unless an explicit human-triggered flow is added and audited.
 */
interface ReviewSideEffectPort {
    fun publish(versionId: String)
    fun sendExternal(versionId: String)
    fun deleteOriginal(versionId: String)
    fun overwriteOriginal(versionId: String)
}

object NoOpReviewSideEffects : ReviewSideEffectPort {
    override fun publish(versionId: String) = Unit
    override fun sendExternal(versionId: String) = Unit
    override fun deleteOriginal(versionId: String) = Unit
    override fun overwriteOriginal(versionId: String) = Unit
}

data class ReviewState(
    val works: List<WorkRecord> = emptyList(),
    val taskLinks: List<TaskWorkLink> = emptyList(),
    val selectedWorkId: String? = null,
    val selectedVersionId: String? = null,
    val viewedVersionIds: List<String> = emptyList(),
    val issues: List<ReviewIssue> = emptyList(),
    val changeRequests: List<ChangeRequest> = emptyList(),
    val decisions: List<ReviewDecision> = emptyList(),
    val automatedReports: List<AutomatedQualityReport> = emptyList(),
    val nextIssueSeq: Int = 1,
)

object ReviewDigest {
    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

    fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        val hex = "0123456789abcdef"
        val sb = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xFF
            sb.append(hex[value ushr 4])
            sb.append(hex[value and 0x0F])
        }
        return sb.toString()
    }
}

object ReviewIds {
    fun changeRequestId(idempotencyKey: String): String =
        "cr-" + ReviewDigest.sha256Hex(idempotencyKey).take(24)

    /**
     * Injective idempotency key for one (workId, sourceVersionId, roundId) triple.
     *
     * Triples whose parts contain no `|` keep the v1 persisted shape `work|version|round`. Any part
     * containing `|` switches to length prefixes (`3:a|b|1:c`), so `A` + `B|R` and `A|B` + `R` can
     * never produce the same key: a plain key has exactly two separators, a prefixed one at least
     * three, and the prefixes make the prefixed form unambiguous.
     */
    fun changeRequestKey(workId: String, sourceVersionId: String, roundId: String): String {
        val parts = listOf(workId, sourceVersionId, roundId)
        if (parts.none { it.contains('|') }) return parts.joinToString("|")
        return parts.joinToString("|") { "${it.length}:$it" }
    }

    /** Explicit versioned key used when a legacy v1 key already occupies [baseKey]. */
    fun changeRequestKeyV2(baseKey: String, attempt: Int): String =
        if (attempt <= 0) "v2:$baseKey" else "v2:$baseKey#$attempt"
}

object ReviewComparisonEngine {
    fun compare(before: WorkVersion, after: WorkVersion): VersionComparison {
        val beforeDigests = before.media.frameDigests
        val afterDigests = after.media.frameDigests
        val sampleCount = maxOf(beforeDigests.size, afterDigests.size)
        val changed = ArrayList<Int>()
        for (index in 0 until sampleCount) {
            if (beforeDigests.getOrNull(index) != afterDigests.getOrNull(index)) {
                changed.add(index)
            }
        }
        val durationDelta = after.durationMs - before.durationMs
        val alignment = if (durationDelta == 0L) {
            TimeAlignment.EXACT
        } else {
            TimeAlignment.UNAVAILABLE_DURATION_CHANGED
        }
        val notice = if (alignment == TimeAlignment.UNAVAILABLE_DURATION_CHANGED) {
            "时长由 ${before.durationMs}ms 变为 ${after.durationMs}ms，时间点不能直接对齐"
        } else {
            null
        }
        val widthChanged = before.media.width != after.media.width
        val heightChanged = before.media.height != after.media.height
        val frameCountChanged = before.media.frameCount != after.media.frameCount
        val canonical = listOf(
            "before=${before.versionId}",
            "after=${after.versionId}",
            "durationBefore=${before.durationMs}",
            "durationAfter=${after.durationMs}",
            "widthBefore=${before.media.width}",
            "widthAfter=${after.media.width}",
            "heightBefore=${before.media.height}",
            "heightAfter=${after.media.height}",
            "frameCountBefore=${before.media.frameCount}",
            "frameCountAfter=${after.media.frameCount}",
            "beforeDigests=${beforeDigests.joinToString(",")}",
            "afterDigests=${afterDigests.joinToString(",")}",
            "changedSamples=${changed.joinToString(",")}",
        ).joinToString("|")
        return VersionComparison(
            beforeVersionId = before.versionId,
            afterVersionId = after.versionId,
            durationBeforeMs = before.durationMs,
            durationAfterMs = after.durationMs,
            durationDeltaMs = durationDelta,
            timeAlignment = alignment,
            alignmentNotice = notice,
            widthChanged = widthChanged,
            heightChanged = heightChanged,
            frameCountChanged = frameCountChanged,
            sampleCount = sampleCount,
            changedSampleIndices = changed,
            unchangedSampleCount = sampleCount - changed.size,
            digest = ReviewDigest.sha256Hex(canonical),
        )
    }
}
