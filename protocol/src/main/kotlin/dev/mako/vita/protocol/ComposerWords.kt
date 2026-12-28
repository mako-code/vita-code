package dev.mako.vita.protocol

/**
 * What the model catalog, Git steps, the outbox, uploads and moves say. The English here is the
 * default. The app answers from its resources, in the language the user chose.
 */
interface ComposerWords {
    // Models. [name] is an agent such as Claude.
    fun chooseModel(): String = "Choose a model first."
    fun agentGone(): String = "This model’s agent is no longer set up."
    fun notAllowedBy(organization: String, name: String): String = "$organization does not allow $name."
    fun notAllowed(name: String): String = "Your organization does not allow $name."
    fun offForProject(name: String): String = "$name is turned off for this project."
    fun turnedOff(name: String): String = "$name is turned off."
    fun checking(name: String): String = "Checking $name"
    fun notInstalled(name: String): String = "$name is not installed."
    fun signedOut(name: String): String = "$name is signed out."
    fun setUpFirst(name: String): String = "Set up $name on that computer first."
    fun updateForModel(name: String): String = "Update $name on that computer to use this model."
    fun versionNotSupported(name: String): String = "$name’s version is not supported."
    fun fastOption(): String = "Fast"

    // What an agent may do without asking.
    fun modeAsks(): String = "Ask before everything"
    fun modeAsksDetail(): String = "Asks before commands and file changes."
    fun modeEdits(): String = "Edit files, ask for the rest"
    fun modeEditsDetail(): String = "Changes files by itself. Asks before commands."
    fun modeAuto(): String = "Decide by itself"
    fun modeAutoDetail(): String = "Approves routine steps itself and asks about the others."
    fun modeFull(): String = "Full access"
    fun modeFullDetail(): String = "Runs commands and changes files without asking."
    fun modeLimitBy(organization: String, mode: String): String = "The policy of $organization allows up to “$mode”."
    fun modeLimit(mode: String): String = "Your organization’s policy allows up to “$mode”."
    fun autoOffByOrganization(): String = "Your organization’s Claude settings do not allow this."
    fun autoOffByUser(): String = "Your Claude settings do not allow this."
    fun autoOffByProject(): String = "This project’s Claude settings do not allow this."
    fun autoOff(): String = "Claude’s settings do not allow this."

    // Git. PR, MR and change request are the names forges give the same thing.
    fun notRepository(): String = "Not a Git repository"
    fun noBranch(): String = "No branch checked out"
    fun filesChanged(count: Int): String = if (count == 1) "$count file changed" else "$count files changed"
    fun commitsAhead(count: Int): String = if (count == 1) "$count commit ahead" else "$count commits ahead"
    fun commitsBehind(count: Int): String = if (count == 1) "$count commit behind" else "$count commits behind"
    fun upToDate(): String = "Up to date"
    fun pullRequestNumber(number: Int): String = "PR #$number"
    fun mergeRequestNumber(number: Int): String = "MR #$number"
    fun changeRequestNumber(number: Int): String = "Change request #$number"
    fun viewPullRequest(): String = "View PR"
    fun viewMergeRequest(): String = "View MR"
    fun viewChangeRequest(): String = "View change request"
    fun createPullRequest(): String = "Create PR"
    fun createMergeRequest(): String = "Create MR"
    fun createChangeRequest(): String = "Create change request"
    fun pushPullRequest(): String = "Push & create PR"
    fun pushMergeRequest(): String = "Push & create MR"
    fun pushChangeRequest(): String = "Push & create change request"
    fun commitPullRequest(): String = "Commit, push & PR"
    fun commitMergeRequest(): String = "Commit, push & MR"
    fun commitChangeRequest(): String = "Commit, push & change request"
    fun commitStep(): String = "Commit"
    fun commitPushStep(): String = "Commit & push"
    fun pushStep(): String = "Push"
    fun pullStep(): String = "Pull"
    fun syncStep(): String = "Sync branch"
    fun gitBusy(): String = "Git is already at work here."
    fun gitUnknown(): String = "The state of this folder is not known yet."
    fun noRemote(): String = "Add a remote called “origin” first."
    fun folderNotRepository(): String = "This folder is not a Git repository."
    fun branchFirst(): String = "Check out a branch first."
    fun commitFirst(): String = "Commit your changes first."
    fun pullFirst(): String = "Pull first. The branch is behind."
    fun nothingToPush(): String = "No local commits to push."
    fun nothingToRequest(): String = "No local commits to include."
    fun nothingToCommit(): String = "There is nothing to commit."
    fun diverged(): String = "This branch and its remote have both moved on. Rebase or merge first."

    // Queue and usage limits.
    fun queuedMessage(): String = "Queued message"
    fun savedResets(count: Int): String = if (count == 1) "$count saved reset" else "$count saved resets"
    fun savedResetsOf(kind: String, count: Int): String = if (count == 1) "$kind · $count left" else "$kind · $count left"
    fun savedResetDetail(): String = "It clears the current usage limits of this account."

    // Sending. [machine] is a computer's name, [file] a file's.
    fun notConnected(machine: String): String = "$machine isn’t connected."
    fun refused(machine: String): String = "$machine refused this."
    fun messageNotSaved(): String = "This phone could not save the message."
    fun projectGone(machine: String): String = "That project is no longer on $machine."
    fun worktreeChanged(): String = "The pull request’s worktree has local changes and could not update. Resolve them, then try again."
    fun branchNotSwitched(branch: String, reason: String): String = "Could not switch to $branch. $reason"
    fun picturesNotStored(machine: String): String = "$machine did not store the pictures."
    fun threadArchived(): String = "Archived threads can’t receive messages. Unarchive the thread to send this."
    fun backgroundRunning(): String = "Background work is still running. Wait for it to finish or stop it before sending again."
    fun threadDeleted(): String = "That thread was deleted, so what you wrote is here as a new task."
    fun fileGone(file: String): String = "$file is no longer on this phone. Attach it again."
    fun uploadFailed(): String = "The upload failed."
    fun machineGone(): String = "That computer is no longer paired."
    fun uploadNotOffered(machine: String): String = "$machine gave no place to upload to."
    fun uploadNotAccepted(file: String, code: Int): String = "$file was not accepted (error $code)."
    fun uploadNotFinished(file: String, code: Int): String = "$file did not upload (error $code)."

    // Notes above the message box, kept with a draft.
    fun modelUnavailable(): String = "The requested model isn’t available, so your default is used."
    fun pullRequestNotLoaded(number: String): String = "Pull request #$number couldn’t be loaded, so this task starts from your default branch."
    fun messageReturned(): String = "Message not sent. Draft saved."
    fun editReturned(): String = "That message already started. Your edit is back in the message box."
    fun editDiscarded(): String = "That message already started, so the edit was discarded."
    fun modelNotSaved(): String = "The model was not saved on the thread. It is used with your next message."
    fun taskNotStarted(): String = "The task did not start."
    fun sideChatNotStarted(): String = "The side chat did not start."

    // Moving a thread to another computer.
    fun moveNotSaved(): String = "This phone could not save the move, so it was not started."
    fun moveMachineGone(): String = "The thread’s computer is no longer paired."
    fun moveThreadGone(): String = "This thread is no longer there."
    fun moveUnderWay(): String = "This thread is already moving."
    fun moveMessageWaiting(): String = "A message is still waiting to send from this phone. Send or discard it first."

    companion object {
        /** Set once, when the app starts. */
        @Volatile var current: ComposerWords = object : ComposerWords {}
    }
}
