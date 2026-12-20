package com.spatialworkbench.agentworkbench.review

internal object ReviewValidator {
    fun spatialError(spatial: SpatialTarget): String? = when (spatial) {
        is SpatialTarget.Point -> {
            if (!spatial.x.isFinite() || !spatial.y.isFinite()) {
                "坐标必须是有限数值"
            } else if (spatial.x < 0f || spatial.x > 1f || spatial.y < 0f || spatial.y > 1f) {
                "点坐标必须在归一化区间 [0,1] 内"
            } else {
                null
            }
        }
        is SpatialTarget.Region -> {
            val coords = listOf(spatial.left, spatial.top, spatial.right, spatial.bottom)
            if (coords.any { !it.isFinite() }) {
                "区域坐标必须是有限数值"
            } else if (coords.any { it < 0f || it > 1f }) {
                "区域坐标必须在归一化区间 [0,1] 内"
            } else if (spatial.left >= spatial.right || spatial.top >= spatial.bottom) {
                "区域必须满足 left < right 且 top < bottom"
            } else {
                null
            }
        }
    }

    fun validateWork(work: WorkRecord): String? {
        if (work.workId.isBlank()) return "workId must not be blank"
        if (work.title.isBlank()) return "title must not be blank"
        if (work.versions.isEmpty()) return "work ${work.workId} must contain at least one version"
        val versionIds = work.versions.map { it.versionId }.toSet()
        if (versionIds.size != work.versions.size) return "work ${work.workId} has duplicate versionId"
        for (version in work.versions) {
            if (version.workId != work.workId) {
                return "version ${version.versionId} belongs to ${version.workId}, not ${work.workId}"
            }
            if (version.versionId.isBlank()) return "versionId must not be blank"
            if (version.versionNumber < 1) return "version ${version.versionId} versionNumber must be >= 1"
            if (version.displayName.isBlank()) return "version ${version.versionId} displayName must not be blank"
            if (version.sourceRef.isBlank()) return "version ${version.versionId} sourceRef must not be blank"
            if (version.durationMs < 0L) return "version ${version.versionId} durationMs must be >= 0"
            if (version.media.width < 0 || version.media.height < 0 || version.media.frameCount < 0) {
                return "version ${version.versionId} media dimensions and frameCount must be >= 0"
            }
            if (version.media.frameDigests.any { it.isBlank() }) {
                return "version ${version.versionId} frameDigests must not contain blank digests"
            }
            when (val origin = version.origin) {
                is ReviewOrigin.LocalSynthetic -> if (origin.assetLabel.isBlank()) {
                    return "version ${version.versionId} local synthetic assetLabel must not be blank"
                }
                is ReviewOrigin.RemoteTask -> if (origin.taskId.isBlank()) {
                    return "version ${version.versionId} remote taskId must not be blank"
                }
            }
            if (version.previousVersionId != null) {
                if (version.previousVersionId == version.versionId) {
                    return "version ${version.versionId} cannot reference itself as previousVersionId"
                }
                if (version.previousVersionId !in versionIds) {
                    return "version ${version.versionId} previousVersionId ${version.previousVersionId} is not in the same work"
                }
            }
            if (version.createdAtMs < 0L) return "version ${version.versionId} createdAtMs must be >= 0"
        }
        return null
    }

    fun validateState(state: ReviewState): String? {
        if (state.nextIssueSeq < 1) return "nextIssueSeq must be >= 1"
        if (state.nextReportSeq < 1) return "nextReportSeq must be >= 1"

        val workById = LinkedHashMap<String, WorkRecord>()
        val versionById = LinkedHashMap<String, WorkVersion>()
        for (work in state.works) {
            if (workById.containsKey(work.workId)) return "duplicate workId ${work.workId}"
            validateWork(work)?.let { return it }
            workById[work.workId] = work
            for (version in work.versions) {
                if (versionById.containsKey(version.versionId)) {
                    return "duplicate versionId ${version.versionId}"
                }
                versionById[version.versionId] = version
            }
        }

        val taskIds = HashSet<String>()
        for (link in state.taskLinks) {
            if (link.taskId.isBlank()) return "taskId must not be blank"
            if (!taskIds.add(link.taskId)) return "duplicate taskId ${link.taskId}"
            when (link) {
                is TaskWorkLink.LocalTask -> {
                    val work = workById[link.workId] ?: return "task ${link.taskId} references unknown work ${link.workId}"
                    val version = versionById[link.versionId]
                        ?: return "task ${link.taskId} references unknown version ${link.versionId}"
                    if (version.workId != work.workId) {
                        return "task ${link.taskId} version ${link.versionId} is not in work ${link.workId}"
                    }
                    if (version.origin !is ReviewOrigin.LocalSynthetic) {
                        return "task ${link.taskId} local link requires a local synthetic version"
                    }
                }
                is TaskWorkLink.RemoteTaskLink -> {
                    if (link.agentId != null && link.agentId.isBlank()) {
                        return "task ${link.taskId} agentId must not be blank when present"
                    }
                }
            }
        }

        val selectedWorkId = state.selectedWorkId
        val selectedVersionId = state.selectedVersionId
        if ((selectedWorkId == null) != (selectedVersionId == null)) {
            return "selectedWorkId and selectedVersionId must be set together"
        }
        if (selectedWorkId != null && selectedVersionId != null) {
            val work = workById[selectedWorkId] ?: return "selectedWorkId $selectedWorkId does not exist"
            val version = versionById[selectedVersionId]
                ?: return "selectedVersionId $selectedVersionId does not exist"
            if (version.workId != work.workId) {
                return "selectedVersionId $selectedVersionId does not belong to selectedWorkId $selectedWorkId"
            }
        }

        val viewed = HashSet<String>()
        for (versionId in state.viewedVersionIds) {
            if (versionId !in versionById) return "viewed version $versionId does not exist"
            if (!viewed.add(versionId)) return "duplicate viewed version $versionId"
        }

        val issueById = LinkedHashMap<String, ReviewIssue>()
        for (issue in state.issues) {
            if (issue.issueId.isBlank()) return "issueId must not be blank"
            if (issueById.containsKey(issue.issueId)) return "duplicate issueId ${issue.issueId}"
            val version = versionById[issue.versionId]
                ?: return "issue ${issue.issueId} references unknown version ${issue.versionId}"
            if (issue.text.isBlank()) return "issue ${issue.issueId} text must not be blank"
            if (issue.timeMs == null && issue.spatial == null) {
                return "issue ${issue.issueId} must carry a time point or spatial target"
            }
            if (issue.timeMs != null) {
                if (issue.timeMs < 0L) return "issue ${issue.issueId} timeMs must be >= 0"
                if (issue.timeMs > version.durationMs) {
                    return "issue ${issue.issueId} timeMs ${issue.timeMs} exceeds duration ${version.durationMs}"
                }
            }
            issue.spatial?.let { spatial ->
                spatialError(spatial)?.let { return "issue ${issue.issueId}: $it" }
            }
            if (issue.createdAtMs < 0L || issue.updatedAtMs < 0L) {
                return "issue ${issue.issueId} timestamps must be >= 0"
            }
            if (issue.revision < 1) return "issue ${issue.issueId} revision must be >= 1"
            issueById[issue.issueId] = issue
        }

        val requestIds = HashSet<String>()
        val idempotencyKeys = HashSet<String>()
        for (request in state.changeRequests) {
            if (request.requestId.isBlank()) return "requestId must not be blank"
            if (!requestIds.add(request.requestId)) return "duplicate requestId ${request.requestId}"
            if (request.workId !in workById) return "request ${request.requestId} references unknown work"
            val sourceVersion = versionById[request.sourceVersionId]
                ?: return "request ${request.requestId} references unknown source version"
            if (sourceVersion.workId != request.workId) {
                return "request ${request.requestId} source version is not in work ${request.workId}"
            }
            if (request.roundId.isBlank()) return "request ${request.requestId} roundId must not be blank"
            if (request.idempotencyKey.isBlank()) return "request ${request.requestId} idempotencyKey must not be blank"
            if (!idempotencyKeys.add(request.idempotencyKey)) {
                return "duplicate idempotencyKey ${request.idempotencyKey}"
            }
            if (request.issueIds.isEmpty()) return "request ${request.requestId} must reference at least one issue"
            if (request.issueIds.distinct().size != request.issueIds.size) {
                return "request ${request.requestId} has duplicate issueIds"
            }
            for (issueId in request.issueIds) {
                val issue = issueById[issueId]
                    ?: return "request ${request.requestId} references unknown issue $issueId"
                if (issue.versionId != request.sourceVersionId) {
                    return "request ${request.requestId} issue $issueId does not belong to ${request.sourceVersionId}"
                }
            }
            if (request.createdAtMs < 0L) return "request ${request.requestId} createdAtMs must be >= 0"
            when (request.status) {
                ChangeRequestStatus.WAITING_FOR_NEW_VERSION -> {
                    if (request.targetVersionId != null || request.comparison != null) {
                        return "request ${request.requestId} is waiting and must not carry a target or comparison"
                    }
                }
                ChangeRequestStatus.READY_FOR_COMPARISON -> {
                    val targetId = request.targetVersionId
                        ?: return "request ${request.requestId} is ready but has no target version"
                    val comparison = request.comparison
                        ?: return "request ${request.requestId} is ready but has no comparison"
                    val target = versionById[targetId]
                        ?: return "request ${request.requestId} references unknown target version $targetId"
                    if (target.workId != request.workId) {
                        return "request ${request.requestId} target version is not in work ${request.workId}"
                    }
                    if (targetId == request.sourceVersionId) {
                        return "request ${request.requestId} target version equals source version"
                    }
                    if (comparison.beforeVersionId != request.sourceVersionId ||
                        comparison.afterVersionId != targetId
                    ) {
                        return "request ${request.requestId} comparison does not match source/target"
                    }
                }
            }
        }

        val decisionVersions = HashSet<String>()
        for (decision in state.decisions) {
            if (decision.versionId !in versionById) {
                return "decision references unknown version ${decision.versionId}"
            }
            if (!decisionVersions.add(decision.versionId)) {
                return "duplicate decision for version ${decision.versionId}"
            }
            if (decision.revision < 0) return "decision for ${decision.versionId} revision must be >= 0"
            if (decision.revision == 0) {
                if (decision.status != ReviewDecisionStatus.PENDING_REVIEW ||
                    decision.actor != null ||
                    decision.decidedAtMs != null
                ) {
                    return "decision for ${decision.versionId} with revision 0 must be untouched pending"
                }
            } else {
                if (decision.actor != ReviewDecisionActor.HUMAN_OPERATOR) {
                    return "decision for ${decision.versionId} must be a human operator decision"
                }
                if (decision.decidedAtMs == null) {
                    return "decision for ${decision.versionId} must record decidedAtMs"
                }
                if (decision.decidedAtMs < 0L) {
                    return "decision for ${decision.versionId} decidedAtMs must be >= 0"
                }
            }
        }

        val reportIds = HashSet<String>()
        for (report in state.automatedReports) {
            if (report.versionId !in versionById) {
                return "automated report references unknown version ${report.versionId}"
            }
            if (report.reportId.isBlank()) return "automated reportId must not be blank"
            if (!reportIds.add(report.reportId)) return "duplicate automated reportId ${report.reportId}"
            if (report.summary.isBlank()) return "automated report ${report.reportId} summary must not be blank"
            if (report.reportedAtMs < 0L) return "automated report ${report.reportId} reportedAtMs must be >= 0"
        }
        return null
    }
}
