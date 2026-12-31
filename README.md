<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/header-dark.png">
  <img alt="Vita Code" src="docs/images/header-light.png" width="100%">
</picture>

Vita Code is an alternative Android client for [T3 Code](https://github.com/pingdotgg/t3code), built with Kotlin and Jetpack Compose.

[![Latest release](https://img.shields.io/github/v/release/mako-code/vita-code?label=release&color=187864)](https://github.com/mako-code/vita-code/releases/latest) [![MIT license](https://img.shields.io/badge/license-MIT-52616b)](LICENSE) [![CI](https://github.com/mako-code/vita-code/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/mako-code/vita-code/actions/workflows/ci.yml)

<picture>
  <source media="(max-width: 600px)" srcset="docs/images/phones-small.png">
  <img alt="Home shows two running agents. An offline search thread shows a test result. The pull request list shows changes and their checks." src="docs/images/phones.png" width="100%">
</picture>

## What you can do

- **Threads** · Start tasks, attach files, dictate messages and answer questions and approval requests. Tap the chat avatar to switch between pinned chats, active work and conversations that need you. Read saved conversations and queue messages while offline.
- **Gallery** · Choose **Gallery** from the navigation menu to browse pictures across chats. The picture icon in a chat shows only that conversation. Compare pictures, check older chats or jump back to the original message.
- **Sharing** · Send text, pictures and files from other apps to a thread.
- **Code review** · Browse files and diffs, hide whitespace changes in a turn, comment on lines, undo one file and see what changed since your last review. Watch a linked pull request from the Git menu, file an issue or start a task from one.
- **Workflows** · Review runs and edit the workflow files on your computer.
- **Tools** · Open a terminal on your computer, search inside files, preview local web pages and check the usage limits of your accounts.
- **Agents** · Install and update supported providers, configure agents from the Agent Client Protocol (ACP) registry and open existing agent sessions.
- **Computers** · See threads from all your computers in one list or filter by computer. Manage access and choose which computers receive an agent configuration.
- **Usage** · Connect a quota source, change the reporting period or open your 2026 recap with `/wrapped`.
- **Alerts** · Get notified when an agent needs input, finishes or fails.
- **Widgets** · Check agent activity and account usage on your home screen.
- **Wide screens** · View a thread alongside its files, changes or terminal.
- **Pets** · Keep a pet on the message box. It grows as you work.
- **Languages** · Choose from 11 languages in Settings.

## Install

Vita Code requires Android 12 or later. Choose **Connect a computer** on the welcome screen. Your paired computers supply your projects, accounts, models and other T3 Code settings. To explore offline, choose **Try a sample workspace**. Changes in the sample stay there.

In T3 Code on your computer, open **Settings → Sharing & access → Create link**. Scan the QR code, paste the link, choose a QR image or enter the address and pairing code. Check the destination before tapping **Connect**. You can also sign in with T3 Connect.

After pairing, choose which notifications to receive, or tap **Not now**. The **Helpers** step is the last one. Tap **Personalize the app** there to also choose your language, theme, wave, pet, Home layout, chat display, voice and keyboard behavior. Your choices save on this phone as you go, and all of them are in Settings.

The **Helpers** step lets you turn off automatic summaries and progress updates or disable all helpers. Check token usage and estimated costs in **Settings → Helpers**.

To revisit your current preferences and notifications, open **Settings → About → Getting started → Replay onboarding**. Choose **Chat tour** to practice reviewing commands, polishing a draft, sending a follow-up and changing models. Try **Undo rewrite** to get your original draft back. The tour works offline, uses no tokens and leaves your paired computers and drafts in place.

<details>
<summary>Preview the setup screens</summary>

![Wave and pet selection, chat preview and editable preferences in Vita Code](docs/images/setup.png)

</details>

- **APK** · Download the APK from [Releases](https://github.com/mako-code/vita-code/releases/latest) and open it on your phone. Use the smaller `arm64` file for a 64-bit ARM device or `armeabi-v7a` for a 32-bit ARM device. If unsure, choose the APK without an architecture suffix.
- **Obtainium** · In [Obtainium](https://github.com/ImranR98/Obtainium), select **Add app** and enter `https://github.com/mako-code/vita-code`. Choose the same APK variant for future updates.

### Updates

Already using Vita Code? Keep the app installed to preserve your connections and drafts. If your version cannot find an update, download the latest APK from [Releases](https://github.com/mako-code/vita-code/releases/latest) and install it over the existing app. If Android reports a signature mismatch, stop and check where you obtained the original app.

If you installed the APK yourself, the app looks for new versions in the [releases of this repository](https://github.com/mako-code/vita-code/releases) and tells you when there is one. To look by hand, open **Settings → Updates** and tap **Check for updates**. Tap **Download**, then **Install**. Android asks you to allow Vita Code to install apps.

On the same page you can choose **Automatically on Wi-Fi** or turn the check off. Before it installs a file, the app compares its size, checksum, version and signature. If a store or Obtainium installed the app, it is updated there and the page does not appear.

## Connect a computer

1. Connect the phone and computer to the same trusted Wi-Fi network.
2. In T3 Code on the computer, open **Settings → Sharing & access**. Enable **Network access** and create a pairing code. You can also run `t3 pair`.
3. In Vita Code, tap **Connect a computer**. Scan the QR code or choose the computer under **On this network** and enter the code.

For remote access, enable **T3 Connect** under **Sharing & access** and sign in to the same account on your phone. Only approve a pairing request if the codes match.

### Add a project from GitHub

When your computer is signed in to GitHub.com, choose **Add project → GitHub** to browse the account’s public repositories. Search the loaded list or enter `owner/name` directly. Picking a repository opens the destination screen. Check the computer and folder, then tap **Clone project**.

**Include private repos** accepts an optional [fine-grained token with read-only metadata access](https://docs.github.com/en/rest/repos/repos#list-repositories-for-the-authenticated-user) for the repositories you choose. This changes what the phone can list. Cloning still uses the computer’s own access. You can also enter private repository names directly without a token on your phone.

### Read and revisit a chat

In **Settings → Chat → Reading**, choose a color for your messages and another for agent replies. **Match wave** follows your wave as it changes. **Custom** keeps a fixed color from a swatch, the color controls or a six-digit hex code. **Neutral** uses the phone theme. Turning off **Chat bubbles** leaves agent replies as plain text and keeps your own color.

**Vibrate while an answer arrives** works independently of bubble colors. Opening an existing conversation stays quiet.

Use the menu on a request or reply to bookmark it. Open **Bookmarks** from the chat menu to jump back to it. On Home, choose **Filter → Bookmarks** to search across chats or narrow the list by computer or project.

Vita saves the message text on this phone so you can search and read it offline. Expand a long reply with **Read full message** or tap the row to open the original chat. For bookmarks saved by older versions, open **Bookmarks** in the chat with the message loaded to update the saved text.

Tap **Quote in original chat** beside a saved reply to add it to the end of that chat’s draft. A search result quotes the saved reply in full, even when only a few matching words are visible. For a reply that’s too long, open the chat and select the passage you want.

On Home, choose **Filter → Status → Inbox** to find unread results, failures and chats waiting for you.

Open **Not sent** on Home to resume a reply, new task, issue, scheduled task or workflow file. Tap a draft to return to the original chat or editor. A scheduled task still needs a project before it can run. If an issue says **Check issue**, look for the original submission before trying again.

The **Gallery** can keep small previews of screenshots on this phone. While a chat is open on an unmetered connection, Vita can also fetch previews of files the agent is viewing before a temporary folder is cleaned up. Android can clear these previews to free space. Keep the originals on the computer for full resolution. If files return to their original paths, tap **Try again** in the Gallery.

### Choose an account and reasoning level

Tap the model name in the message box. When the same model is available through several accounts, each row shows the account name and its remaining usage when the computer reports it. For a CLI login, pick its row or open **All models** and choose the CLI account, then the model. The new account applies to your next message, including a follow-up in an existing chat. Each account needs its own sign-in on the computer.

For models with reasoning levels, drag the slider or hold the model name in the message box and slide sideways. The level changes as you move. Lift your finger to save it. Tap **Permissions** to see what the agent can do, or turn on **Plan first** to review a plan before work begins. Other controls depend on the provider.

### Follow a task

When an agent shares a plan, tap **Steps** under your request. Each request keeps its own list. To jump to the latest one from anywhere in the chat, tap the chat title and choose **Steps**. If the latest request has no plan, **Earlier steps** takes you to the last one. Both ways work with Helpers off.

While a step is in progress, tap the count above the message field to see the checklist. Tap the text beside it to open **Now**. With **Live progress** enabled in **Settings → Helpers**, Now also shows up to two previous updates from the current run. The count always comes from the agent’s plan.

Tap **Agents** beside the model or in the chat title menu to see who’s working. **Active** shows agents still on the task, including those waiting for input. An agent waiting for its next assignment stays in **Active** with a pause icon. It doesn’t keep the task running. **History** shows past agents. **All** lets you explore a workflow by phase. Each agent counts once, even when several work in the same phase.

In a read-only subagent chat, look for **Steps** under the request or at the top if there’s no opening message. **Open parent** takes you back to the chat that started it.

Leave **Now** open to see when the agent finishes, stops or runs into a problem. When a reply is ready, tap the preview to jump to the beginning of the answer.

### Show the agent a page

Start your app in the terminal. When its page answers, tap **Open page**. A project script that is set to open a preview does so by itself. Pages that are already running are under **Running pages** in the chat menu. Tap **Show the agent** beside the address to attach a picture of the page, or to point at the part you mean. Draw on the picture and say what should change. Everything goes into your message, and you send it.

If the page reports errors, a row above the address counts them. Reloading starts the count again.

In **Running pages**, tap the stop button beside a server to see which job will end. Stopping it can also close other pages started by the same job. The button appears for servers started by a chat when the computer supports stopping them and the phone can run terminal commands.

### File an issue and start a task

Open **Issues → New issue** and choose a destination if several are available. Pick a template, write a title and description, and choose labels and assignees. The options depend on the tracker and your access. Closing the form keeps an encrypted draft on this phone for that destination.

Check the destination before tapping **Create issue**. When the new issue opens, tap **Ask the agent**. If the important details are in a reply, tap **Ask about this comment** beside its author. The draft includes the issue and that one comment. Internal notes stay out.

When the issue has an available linked chat, choose it to add the context to your existing draft, or choose **Start a new thread**. Your text and attachments stay in place. Review the message and send it when ready.

If the connection drops during creation, choose **Find matching issues** in the draft. Vita checks recent open and closed issues at the same destination against the title you submitted, even if you’ve edited it since. Opening a match keeps your draft. If nothing matches, check the tracker before submitting again.

### Ask about a pull request comment

Tap **Ask about this comment** on the activity page or in a discussion beside the diff. The draft includes the selected feedback and, when available, the file, line and nearby code. Tap the pull request in the composer to review what the agent will receive. You can edit the message before sending it.

### Search a project

In **Files**, tap **Search files → Contents**. Combine **Match case**, **Whole words** and **Regex** to narrow the results. Tap a matching line to open it. Vita shows up to 200 matches. If the computer falls back to a literal search, correct the pattern or turn off **Regex**.

To investigate several lines together, hold a match or tap **Select matches**. Choose lines from one or more files, then tap **Ask the agent**. Vita adds the excerpts with their paths and line numbers to your draft. You can remove individual excerpts and edit the question before sending.

### Edit a workflow

Choose a computer in Settings and open **Workflows → Workflow files**. This option appears when workflows are enabled on that computer. Open a file or tap **New workflow** to start with an example. Computers configured to use one file keep all workflows in that file.

Tap **Review changes** to see additions and deletions with line numbers. If the file changed on the computer, **Compare with the computer** shows how each version differs from the original. Vita checks the file again before saving.

Saving requires permission to run terminal commands. The computer runs the file’s top-level code to validate it, and saving can activate schedules. Review the code before confirming.

Use **Keep draft** to leave unfinished edits on this phone. Reopen them under **Drafts on this phone** for the same computer. Drafts are encrypted on the phone. Reconnecting checks for changes on the computer without running or saving your draft.

To investigate a failure, open the failed step in a workflow run and tap **Ask an agent to investigate**. Choose a project if prompted. Check the error and output in the new task draft, remove any sensitive details and send it when ready.

### Undo one file

In a chat’s changes, hold the name of a file and choose **Undo changes**. Only that file changes, and later edits to it stay. If the same lines have changed since, nothing is undone and you can ask the agent instead. New, deleted, renamed and binary files always go to the agent.

### Check what a chat has used

Choose **Cost so far** in the chat menu to see tokens and estimated API costs for the chat and its subagents. Prices come from the computer, which needs to share usage with this phone. A dash means the price is unknown. Estimates are not charges.

### Move your prompts and settings

**Settings → About** saves your prompts and settings to a file and loads them on another phone. The file has no sign-ins, computers or chats. Loading replaces the settings it names and adds the prompts you don’t have yet.

On Android 13 or later, **Settings → Chat** adds Quick Settings tiles for a new thread or a dictated one.

### Reuse a prompt

Pin frequently used prompts to bring them to the top of matching results. In a saved prompt, write `{{?file}}` wherever you want a file name. Choose the prompt from the slash menu and fill in the field once to replace every occurrence. Review the draft before sending.

### Polish a prompt

Press and hold **Send** to polish a draft. Review the result before sending it. Select a model in **Settings → Helpers → Model for each task → Polish**.

**Settings → Helpers** also lets you disable all six helpers together and see seven days of requests, tokens and estimated API costs on this phone. Open **Details** for a breakdown. If the computer omits token counts, Vita estimates one token per four bytes of prompt and reply text. This excludes hidden instructions, reasoning and earlier context. Prices come from recent usage on that computer. A dash means unavailable, and a fraction shows how many requests are covered. Estimates are not charges.

To use Codex without starting a chat, select the same account and model as the computer’s **Text cleanup model**. **Automatic** also uses cleanup when the computer supports it. Changing the cleanup model requires confirmation because it affects dictation and automatic writing help for everyone on that computer. With a different model or an older server, the provider may keep a chat.

## Notifications

Turn on **Agent alerts** under **Settings → Notifications**. Choose **When an agent needs me** for questions and approvals and **When an agent is done** for completed work. Failures still get through when completion alerts are off.

A project can have its own choice under **Settings → Notifications**, and a single chat in its menu. The chat’s choice counts first. Android keeps a separate sound for finished tasks.

By default, the completion alert waits for subagents. Turn on **Don’t wait for subagents** to hear when the main session finishes its turn. If you’re already reading the chat, you’ll see the reply there. Vita Code groups subagent questions under the parent chat and doesn’t send a separate notification for each finished subagent or checklist step. Open **Agents** in the chat to see individual results.

Choose how to stay connected.

- **Stay connected** · The phone keeps its connection to your computers. **While agents work** rests a few minutes after the last agent finishes. **Always** also notices work that was started elsewhere and uses a little more battery. This needs no setup.
- **Your own push relay** · A relay wakes the phone when it is not connected. There is no relay in the app and no shared one. [Run your own](relay/README.md) with a Firebase project of your own, then enter its address and password under **Settings → Notifications → Relay**.

The relay gets a signed message from your computer when there is news and passes a wake-up without content to the phone through Firebase Cloud Messaging. The phone then asks your computer what is new.

## Privacy

Your computer runs the agents. Vita Code sends messages, attachments, dictation and commands to the connected T3 Code server. Its settings determine which providers receive that data. Writing assistance can use another computer if you select one. Use an encrypted connection on untrusted networks.

T3 Connect uses T3’s sign-in and relay services. Update checks contact GitHub. Opening the GitHub.com repository picker sends the public login to GitHub. Filtering happens on the phone. If you enter an optional token, the phone sends it only to GitHub and discards it when you leave the list. Opening external content can contact the site that hosts it. Vita Code sends no usage analytics or automatic crash reports. Saved conversations, drafts and crash reports are stored on the phone.

## Build

Install JDK 17 and the [Android SDK packages](CONTRIBUTING.md#setup). Set `ANDROID_HOME` or put `sdk.dir` in an untracked `local.properties`.

```sh
./gradlew :app:assembleDebug
```

The debug APK is in `app/build/outputs/apk/debug/app-debug.apk`.

## Questions and contributions

[Ask a question](https://github.com/mako-code/vita-code/issues/new?template=question.yml), [report a bug or suggest a feature](https://github.com/mako-code/vita-code/issues/new/choose), or read the [contribution guide](CONTRIBUTING.md) and [changelog](CHANGELOG.md). Please [report security problems privately](SECURITY.md).

## License

Vita Code’s source code is available under the [MIT license](LICENSE). The released APK also includes components under other terms, including Google Play services. See the [third-party notices](licenses/).

Vita Code is an independent, unofficial project maintained by [mako-code](https://github.com/mako-code). It is not affiliated with, endorsed by or maintained by T3 Tools, Inc.
