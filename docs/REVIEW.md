[← Vita Code](../README.md) · [Setup](SETUP.md) · [Chats and agents](CHAT.md) · [Notifications and privacy](NOTIFICATIONS.md)

# Code review and workflows

[Pull requests](#review-a-pull-request) · [Issues](#file-an-issue) · [Project search](#search-a-project) · [Page previews](#show-the-agent-a-page) · [Workflows](#edit-a-workflow)

## Review a pull request

Open the Git menu to watch a linked pull request. Read the diff, hide whitespace changes in a turn, comment on individual lines or see what changed since your last review. On a wide screen you can keep a thread beside its files, changes or terminal.

**Ask about a comment.** Tap **Ask about this comment** on the activity page or beside the diff. The draft includes the selected feedback and, when available, the file, line and nearby code. Tap the pull request in the composer to review what the agent will receive. Edit the message before sending.

**Return to the discussion.** Tap the quoted context in chat and choose **Show original**. The shortcut for an issue or pull request stays on the phone where you created the draft. You can read the saved excerpt even if the original is unavailable.

### Investigate a failed check

1. Open the pull request’s checks. Choose **Investigate a check** and select one job. Tap the check itself to read the full log on the hosting site.
2. Continue in an available linked chat or start a new task. Vita checks the commit and result again before adding the job to your draft.
3. Review the description and link, then send when ready.

[Choose a failed check](images/review-check-picker.png) · [Return to the original discussion](images/review-show-original.png)

### Undo one file

In a chat’s changes, hold a file name and choose **Undo changes**. Other files and later edits stay in place. If the same lines have changed since, Vita leaves the file alone and offers to ask the agent. New, deleted, renamed and binary files always go to the agent.

## File an issue

1. Open **Issues → New issue** and choose a destination. Pick a template, write a title and description, and choose labels and assignees where supported. Closing the form saves an encrypted draft on this phone for that destination.
2. Check the destination and tap **Create issue**. When the issue opens, tap **Ask the agent**. To include a particular reply, tap **Ask about this comment** beside its author. The draft includes the issue and that one comment. Internal notes stay out.
3. Pick an available linked chat or **Start a new thread**. Your existing text and attachments stay in place. Review the message and send it when ready.

**Lost the connection?** Choose **Find matching issues** in the draft. Vita checks recent open and closed issues at the same destination against the title you submitted, even if you’ve edited it since. Opening a match keeps the draft. If nothing matches, check the tracker before submitting again.

[See the new issue screen](images/new-issue.png)

## Search a project

In **Files**, tap **Search files → Contents**. Combine **Match case**, **Whole words** and **Regex** to narrow results. Tap a matching line to open it. Vita shows up to 200 matches. If the computer falls back to a literal search, correct the pattern or turn off **Regex**.

Hold a match or tap **Select matches**. Choose lines across files, then tap **Ask the agent**. The excerpts include paths and line numbers. Remove any you don’t need and edit the question before sending.

[See project search](images/project-search.png)

## Show the agent a page

Start your app in the terminal. Tap **Open page** when the page answers, or find it under **Running pages** in the chat menu. Project scripts configured to open a preview do so automatically.

Tap **Show the agent** beside the address to attach a screenshot. Mark the area you mean and describe what should change. Review the message and send it. A row above the address counts page errors and resets on reload.

On a local page opened from chat, use **Show the agent** to try a change in place.

1. Choose **Save before view**. Turn on **Refresh after each task** if you want the page to reload when the agent succeeds. Reloading can clear unsaved form entries.
2. Choose **Point at an element**, tap the part you want to change and select **Use this element**. Add your instructions and send the draft from chat. You can also choose **Float over chat** without attaching anything.
3. Tap **Full screen**, then **Show the agent → Compare with before**. Drag the divider to compare the two snapshots. The original is held in memory for this page. Choose **Clear before view** to discard it.

In **Running pages**, tap the stop button beside a server to see which job will end. Stopping it can close other pages started by the same job. This option requires a chat-started server, support on the computer and permission to run terminal commands.

[See running pages](images/running-pages.png)

## Edit a workflow

Choose a computer in Settings and open **Workflows → Workflow files**. This option appears when workflows are enabled on that computer. Open a file or tap **New workflow** for an example. Some computers keep all workflows in one file.

1. Tap **Review changes** for additions and deletions by line number. If the computer’s file has changed, **Compare with the computer** shows how each version differs from the original.
2. Choose **Merge into draft** to keep edits on different lines. Where edits overlap, pick the phone or computer version for each highlighted section. This changes only the draft.
3. Review the combined draft before saving. Vita checks the computer’s file again.

> **Before you save**
>
> Saving requires permission to run terminal commands. The computer runs the file’s top-level code to validate it, and saving can activate schedules. Review the code before confirming.

Choose **Keep draft** to store unfinished edits encrypted on this phone. Reopen them under **Drafts on this phone** for the same computer. Reconnecting checks for changes without running or saving your draft.

[See the workflow editor](images/workflow-editor.png) · [Resolve overlapping edits](images/workflow-merge.png)

### Investigate a failed step

Open the failed step in a workflow run. Tap **Ask an agent to investigate**, choose up to six lines of filtered output and tap **Open draft**. Choose a project if prompted. Remove any sensitive details before you send the task.

[Choose lines to share](images/workflow-evidence.png)
