package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.OnceEach

// What of a forge is told apart by what, as the lists that show it do.

internal object LabelsOnce : OnceEach<ForgeLabel>(ForgeLabel.serializer(), "labels", { it.name.lowercase() })
internal object LabelCandidatesOnce : OnceEach<LabelCandidate>(LabelCandidate.serializer(), "labels", { it.name.lowercase() })
internal object ReviewersOnce : OnceEach<ReviewerCandidate>(ReviewerCandidate.serializer(), "reviewers", { it.kind to it.id })
internal object AssigneesOnce : OnceEach<AssigneeCandidate>(AssigneeCandidate.serializer(), "assignees", { it.id })
internal object PullsOnce : OnceEach<PullEntry>(PullEntry.serializer(), "pull requests", { it.key })
internal object PullCommentsOnce : OnceEach<PullComment>(PullComment.serializer(), "comments", { it.id })
internal object ThreadCommentsOnce : OnceEach<ThreadComment>(ThreadComment.serializer(), "comments", { it.id })
internal object DiscussionsOnce : OnceEach<Discussion>(Discussion.serializer(), "discussions", { it.id })
internal object CommitsOnce : OnceEach<PullCommit>(PullCommit.serializer(), "commits", { it.oid })
internal object LinkedThreadsOnce : OnceEach<LinkedThread>(LinkedThread.serializer(), "linked threads", { it.id })
internal object ArtifactsOnce : OnceEach<Artifact>(Artifact.serializer(), "artifacts", { it.number })
internal object ExcerptsOnce : OnceEach<GuideExcerpt>(GuideExcerpt.serializer(), "excerpts", { Triple(it.path, it.side, it.start) })
internal object IssuesOnce : OnceEach<IssueEntry>(IssueEntry.serializer(), "issues", { it.identity })
internal object IssueCommentsOnce : OnceEach<IssueComment>(IssueComment.serializer(), "comments", { it.id })
internal object IssueEventsOnce : OnceEach<IssueEvent>(IssueEvent.serializer(), "events", { it.id })
internal object IssuePullsOnce : OnceEach<IssuePull>(IssuePull.serializer(), "linked pull requests", { it.url })
internal object FoldersOnce : OnceEach<FolderEntry>(FolderEntry.serializer(), "files", { it.path })
internal object WorkFilesOnce : OnceEach<WorkFile>(WorkFile.serializer(), "changed files", { it.path to it.changeType })
