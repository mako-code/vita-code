package dev.mako.vita.code.data

import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable

@Serializable
data class IssueAddress(val pairing: String, val scope: IssueScope)

/** Preserve the on-disk address and draft fields used by earlier versions. */
@Serializable
data class LocalIssue(val address: IssueAddress, val draft: IssueDraft) : PairedDraft {
    override val pairing get() = address.pairing
    override val draftId get() = address.scope.json().toString()
}

/** One unfinished issue per destination. Drafts never enter the outbox. */
class IssueDrafts internal constructor(vault: Vault, scope: CoroutineScope, paired: (String) -> Boolean) :
    PairedDrafts<LocalIssue>(vault, scope, paired, "issue-drafts", LocalIssue.serializer()) {
    operator fun get(address: IssueAddress) = all.value?.find { it.address == address }?.draft ?: IssueDraft()

    fun keep(address: IssueAddress, draft: IssueDraft) {
        if (all.value == null) return
        val issue = LocalIssue(address, draft)
        if (draft == IssueDraft()) remove(issue.pairing, issue.draftId) else keep(issue)
    }
}
