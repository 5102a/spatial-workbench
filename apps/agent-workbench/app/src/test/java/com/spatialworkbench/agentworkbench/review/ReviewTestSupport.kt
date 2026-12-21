package com.spatialworkbench.agentworkbench.review

internal class CountingDispatchPort : ReviewRemoteDispatchPort {
    var calls: Int = 0
        private set

    override fun requestRevision(request: ChangeRequest): RemoteDispatchOutcome {
        calls += 1
        return RemoteDispatchOutcome.NOT_IMPLEMENTED_UPSTREAM
    }
}

internal class CountingSideEffects : ReviewSideEffectPort {
    var publishCount: Int = 0
        private set
    var sendExternalCount: Int = 0
        private set
    var deleteCount: Int = 0
        private set
    var overwriteCount: Int = 0
        private set

    override fun publish(versionId: String) {
        publishCount += 1
    }

    override fun sendExternal(versionId: String) {
        sendExternalCount += 1
    }

    override fun deleteOriginal(versionId: String) {
        deleteCount += 1
    }

    override fun overwriteOriginal(versionId: String) {
        overwriteCount += 1
    }

    val totalCalls: Int
        get() = publishCount + sendExternalCount + deleteCount + overwriteCount
}

internal object ReviewFixtures {
    const val WORK_ID: String = "work-demo"
    const val VERSION_V1: String = "work-demo@v1"
    const val VERSION_V2: String = "work-demo@v2"
    const val SHARED_DISPLAY_NAME: String = "final_cut.mp4"

    fun digests(prefix: String, count: Int = 4): List<String> =
        (0 until count).map { ReviewDigest.sha256Hex("$prefix:frame:$it") }

    fun localVersion(
        workId: String = WORK_ID,
        versionId: String,
        versionNumber: Int,
        displayName: String = SHARED_DISPLAY_NAME,
        sourceRef: String = "synthetic://kr18/$workId/$versionId.mp4",
        assetLabel: String = versionId,
        durationMs: Long = 4_000L,
        width: Int = 1_280,
        height: Int = 720,
        frameCount: Int = 400,
        frameDigests: List<String> = digests(versionId),
        previousVersionId: String? = null,
        createdAtMs: Long = 1_000L,
        availability: VersionAvailability = VersionAvailability.AVAILABLE,
    ): WorkVersion = WorkVersion(
        workId = workId,
        versionId = versionId,
        versionNumber = versionNumber,
        displayName = displayName,
        sourceRef = sourceRef,
        origin = ReviewOrigin.LocalSynthetic(assetLabel),
        availability = availability,
        durationMs = durationMs,
        media = MediaProfile(
            width = width,
            height = height,
            frameCount = frameCount,
            frameDigests = frameDigests,
        ),
        previousVersionId = previousVersionId,
        createdAtMs = createdAtMs,
    )

    fun remoteVersion(
        workId: String,
        versionId: String,
        versionNumber: Int = 1,
        displayName: String = SHARED_DISPLAY_NAME,
        taskId: String = "remote-task-1",
        agentId: String? = "agent-1",
    ): WorkVersion = WorkVersion(
        workId = workId,
        versionId = versionId,
        versionNumber = versionNumber,
        displayName = displayName,
        sourceRef = "remote://$taskId/$versionId.mp4",
        origin = ReviewOrigin.RemoteTask(taskId, agentId),
        availability = VersionAvailability.AVAILABLE,
        durationMs = 3_000L,
        media = MediaProfile(1280, 720, 300, digests("remote-$versionId")),
        previousVersionId = null,
        createdAtMs = 500L,
    )

    fun twoVersionWork(
        v2DurationMs: Long = 5_000L,
        v2Digests: List<String> = digests(VERSION_V1).toMutableList().also {
            it[1] = ReviewDigest.sha256Hex("v2:changed:1")
            it[3] = ReviewDigest.sha256Hex("v2:changed:3")
        },
        v2Width: Int = 1_280,
        v2Height: Int = 720,
    ): WorkRecord {
        val v1 = localVersion(
            versionId = VERSION_V1,
            versionNumber = 1,
            durationMs = 4_000L,
            frameDigests = digests(VERSION_V1),
            createdAtMs = 1_000L,
        )
        val v2 = localVersion(
            versionId = VERSION_V2,
            versionNumber = 2,
            durationMs = v2DurationMs,
            width = v2Width,
            height = v2Height,
            frameDigests = v2Digests,
            previousVersionId = VERSION_V1,
            createdAtMs = 2_000L,
        )
        return WorkRecord(workId = WORK_ID, title = "KR1.8 合成两版作品", versions = listOf(v1, v2))
    }

    fun workspaceWithTwoVersions(
        clock: () -> Long = { 1_000L },
        dispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
        sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
        v2DurationMs: Long = 5_000L,
    ): ReviewWorkspace {
        val workspace = ReviewWorkspace(
            clock = clock,
            remoteDispatch = dispatch,
            sideEffects = sideEffects,
        )
        val registered = workspace.registerWork(twoVersionWork(v2DurationMs = v2DurationMs))
        check(registered is WorkRegistrationResult.Accepted)
        val task1 = workspace.linkLocalTask("task-local-1", WORK_ID, VERSION_V1)
        check(task1 is TaskLinkResult.Linked)
        val task2 = workspace.linkLocalTask("task-local-2", WORK_ID, VERSION_V2)
        check(task2 is TaskLinkResult.Linked)
        return workspace
    }

    fun openV1(workspace: ReviewWorkspace): ReviewOpenResult.Opened {
        val opened = workspace.openFromTask("task-local-1")
        check(opened is ReviewOpenResult.Opened)
        return opened
    }

    fun explicitHumanTrigger(): HumanDecisionTrigger = HumanDecisionTrigger(
        actor = ReviewDecisionActor.HUMAN_OPERATOR,
        explicitConfirmation = true,
        channel = "explicit_ui",
    )
}
