package dev.mako.vita.code.review.issue

import dev.mako.vita.code.data.IssueAddress
import dev.mako.vita.code.data.IssueDrafts
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ToldException
import dev.mako.vita.code.review.say
import dev.mako.vita.protocol.review.CreatedIssue
import dev.mako.vita.protocol.review.IssueDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The tracker has no idempotency key. A restart during the call must not offer a blind second submission. */
internal suspend fun IssueDrafts.create(address: IssueAddress, draft: IssueDraft, ready: () -> Boolean, post: suspend () -> CreatedIssue): CreatedIssue =
    withContext(Dispatchers.Main.immediate) {
        if (draft.unconfirmed || this@create[address] != draft || !ready()) throw ToldException(say(R.string.review_connect_to_change))
        keep(address, draft.copy(unconfirmed = true, submittedTitle = draft.title.trim()))
        if (!flush()) {
            keep(address, draft)
            throw ToldException(say(R.string.review_drafts_unsaved))
        }
        if (!ready()) {
            keep(address, draft)
            throw ToldException(say(R.string.review_connect_to_change))
        }
        val result = post()
        keep(address, IssueDraft())
        flush()
        result
    }
