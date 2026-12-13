package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.data.db.AttachmentEntity

internal val AttachmentEntity.limitedPolicy: LimitedMediaPolicy
    get() = limitedMediaPolicy(viewOnce, viewMode)

/** Preserve the identity and policy only; no restricted URLs, cache paths or identifiers. */
internal fun AttachmentEntity.restrictedNotice(policy: LimitedMediaPolicy = limitedPolicy): AttachmentEntity {
    if (!policy.restricted) return this
    return AttachmentEntity(
        messageId = messageId,
        partIndex = partIndex,
        kind = kind,
        viewOnce = true,
        viewMode = policy.wireMode,
    )
}

/** A stale ordinary update must not turn an already restricted part into a download.
 * A new restricted policy always wins; otherwise retain observed restrictions for
 * this message/part or its explicitly correlated offline-threading duplicate. */
internal fun mergeAttachmentWithCache(
    incoming: AttachmentEntity,
    existing: AttachmentEntity?,
    duplicate: AttachmentEntity?,
): AttachmentEntity {
    for (candidate in listOfNotNull(incoming, existing, duplicate)) {
        if (candidate.limitedPolicy.restricted) return incoming.restrictedNotice(candidate.limitedPolicy)
    }
    if (existing == null && duplicate == null) return incoming
    val localPath = existing?.localPath.orEmpty().ifBlank { duplicate?.localPath.orEmpty() }
    val downloadState = existing?.downloadState?.takeIf { it != AttachmentEntity.DOWNLOAD_NONE }
        ?: duplicate?.downloadState ?: AttachmentEntity.DOWNLOAD_NONE
    return incoming.copy(
        localPath = localPath,
        downloadState = downloadState,
        waveform = incoming.waveform ?: existing?.waveform?.takeIf { it.isNotBlank() }
            ?: duplicate?.waveform?.takeIf { it.isNotBlank() },
        transcript = incoming.transcript?.takeIf { it.isNotBlank() }
            ?: existing?.transcript?.takeIf { it.isNotBlank() }
            ?: duplicate?.transcript?.takeIf { it.isNotBlank() },
        remoteFbid = incoming.remoteFbid.ifBlank { existing?.remoteFbid.orEmpty().ifBlank { duplicate?.remoteFbid.orEmpty() } },
    )
}

/** An omitted part is not evidence that a restriction has disappeared. */
internal fun reconcileAttachmentPolicies(
    incoming: List<AttachmentEntity>,
    existing: Map<Int, AttachmentEntity>,
    duplicate: Map<Int, AttachmentEntity>,
): List<AttachmentEntity> {
    val present = incoming.mapTo(HashSet()) { it.partIndex }
    return incoming.map { mergeAttachmentWithCache(it, existing[it.partIndex], duplicate[it.partIndex]) } +
        existing.values.filter { it.partIndex !in present && it.limitedPolicy.restricted }
            .sortedBy { it.partIndex }.map { it.restrictedNotice() }
}
