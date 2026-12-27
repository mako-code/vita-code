package dev.mako.vita.code.review

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.issue
import dev.mako.vita.protocol.pull
import java.io.File

// The screens of this module, under the names the app opens them by.

@Composable
fun PullRequestsPane(padding: PaddingValues) = dev.mako.vita.code.review.pull.PullRequestsPane(padding)

@Composable
fun IssuesPane(padding: PaddingValues) = dev.mako.vita.code.review.issue.IssuesPane(padding)

@Composable
fun PullRequestScreen(route: Route.PullRequest) = dev.mako.vita.code.review.pull.PullRequestScreen(route)

@Composable
fun PullRequestDiffScreen(route: Route.PullRequestDiff) = dev.mako.vita.code.review.pull.PullRequestDiffScreen(route)

@Composable
fun IssueScreen(route: Route.Issue) = dev.mako.vita.code.review.issue.IssueScreen(route)

@Composable
fun ReviewScreen(route: Route.Review) = dev.mako.vita.code.review.work.ReviewScreen(route)

@Composable
fun FilesScreen(route: Route.Files) = dev.mako.vita.code.review.file.FilesScreen(route)

@Composable
fun FileScreen(route: Route.File) = dev.mako.vita.code.review.file.FileScreen(route)

@Composable
fun AttachmentScreen(route: Route.Attachment) = dev.mako.vita.code.review.file.AttachmentScreen(route)
