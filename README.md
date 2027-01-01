<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/header-dark.png">
  <img alt="Vita Code" src="docs/images/header-light.png" width="100%">
</picture>

**Vita Code is an open-source Android client for [T3 Code](https://github.com/pingdotgg/t3code), built natively with Kotlin and Jetpack Compose.** Your computer runs the agents. From your phone, you can start tasks, answer questions, approve commands and review code in your existing projects.

**[Download the APK](https://github.com/mako-code/vita-code/releases/latest)** · Android 12+ · [Setup](docs/SETUP.md) · [What’s new](CHANGELOG.md) · [Build from source](#build-from-source)

> Vita Code is an independent project by [mako-code](https://github.com/mako-code). **It has no affiliation with T3 or T3 Tools, Inc.** T3 does not sponsor, endorse or support this app.

## Too comfy to leave the couch?

Your pull request is ready. Your laptop is *all the way over there*. Open the chat on your phone, ask for one more test, then review the fix line by line.

<picture>
  <source media="(max-width: 600px)" srcset="docs/images/phones-small.png">
  <img alt="Two active tasks in Vita Code, a chat about a disappearing cart, and the pull request to keep it after a failed payment." src="docs/images/phones.png" width="100%">
</picture>

## From a rough idea to a reviewed fix

**[Prompt Polish](docs/CHAT.md#polish-a-draft)** turns “keep cart if payment fails. test it” into a clear request for a fix and a regression test. Tap **+ → Polish** to try it. The rewrite stays in your message box. Edit it, undo it or send it when you’re ready.

<p align="center">
  <picture>
    <source media="(prefers-reduced-motion: reduce)" srcset="docs/images/polish.png">
    <img src="docs/images/polish.webp" width="460" alt="The wave travels around the message box as the draft becomes “Keep the cart when payment fails. Add a regression test.” The result is still editable.">
  </picture>
</p>

- **[Capture an idea](docs/CHAT.md#pick-up-a-draft)** · Tap the Android widget, dictate what you want and choose a project later. Or start from a screenshot in your gallery.
- **[Watch it take shape](docs/REVIEW.md#show-the-agent-a-page)** · Float a running page over chat. Point to a button, ask for a change and slide between the old and new designs.
- **[Follow the work](docs/CHAT.md#follow-a-task)** · See the plan, check what each subagent is doing and approve commands. Open a terminal on your computer when you want to run something yourself.
- **[Review the change](docs/REVIEW.md#review-a-pull-request)** · Read diffs, comment on a line, check what changed since your last review or turn a reviewer’s comment into a follow-up.
- **[Investigate a failure](docs/REVIEW.md#investigate-a-failed-check)** · Pick one failed pull request check. For a failed workflow step, choose the output lines to share before sending the draft.

<details>
<summary>See the check picker, original discussion and workflow editor</summary>

<p>
  <img src="docs/images/review-check-picker.png" width="31%" alt="Choose one failing check to investigate">
  <img src="docs/images/review-show-original.png" width="31%" alt="Jump from a quoted comment to the original discussion">
  <img src="docs/images/workflow-merge.png" width="31%" alt="Choose between phone and computer edits in a workflow">
</p>

</details>

## Made for a phone

| Feature | How it helps |
| --- | --- |
| [One inbox](docs/CHAT.md#find-the-right-chat) | See which agents need you across all your computers. Filter by project, computer or status. |
| [Offline work](docs/CHAT.md#pick-up-a-draft) | Read saved chats, search bookmarked replies and queue messages. Resume an unfinished issue, task or workflow from **Not sent**. |
| [Alerts and widgets](docs/NOTIFICATIONS.md) | Choose which questions, approvals and completions reach you. Check agent activity and account usage on your home screen. |
| [Models and accounts](docs/CHAT.md#choose-a-model) | Switch accounts, check limits and slide to adjust reasoning effort for your next message. |
| [Files and workflows](docs/REVIEW.md) | Search across files, attach specific lines and merge workflow edits made on your phone and computer. |
| [Personalization](docs/CHAT.md#personalize-chat) | Pick from 11 languages, pair your chat colors with an animated wave and give Soot the cat a home on your message box. |

On tablets and foldables, keep your conversation beside the files, diff or terminal. On a smaller screen, share text, pictures or files straight into a chat from another Android app.

## Get started

1. **Install Vita Code** from [GitHub Releases](https://github.com/mako-code/vita-code/releases/latest). Choose the smaller `arm64` APK for a 64-bit ARM phone. If you’re unsure, use the APK without an architecture suffix.
2. **On your computer**, open T3 Code and go to **Settings → Sharing & access**. Enable **Network access** on trusted Wi-Fi and choose **Create link**.
3. **On your phone**, tap **Connect a computer**, scan the QR code and check the destination. For remote access, use [T3 Connect](docs/SETUP.md#connect-a-computer).

Just exploring? Tap **Try a sample workspace** on the welcome screen. The offline chat tour lets you practice approvals, prompt rewrites and model changes without using tokens.

[Install with Obtainium](docs/SETUP.md#install) · [Update the app](docs/SETUP.md#updates) · [Connect a GitHub project](docs/SETUP.md#add-a-project-from-github)

## Where your data goes

Messages, commands, dictation and attachments go to the connected T3 Code server. Its settings determine which providers receive them. Vita Code stores drafts and saved conversations on your phone and sends no usage analytics or automatic crash reports.

[Privacy and notifications](docs/NOTIFICATIONS.md#privacy) · [Optional self-hosted push relay](relay/README.md) · [Report a security issue privately](SECURITY.md)

## Build from source

The UI uses **Jetpack Compose** with custom controls, icons and animations. A plain Kotlin [protocol module](protocol/) handles the T3 Code connection and wire messages with OkHttp, coroutines and Kotlin serialization. The [core module](core/) manages reconnection, offline storage, shared controls and motion. The [feature modules](feature/) contain the screens.

Install **JDK 17** and the [Android SDK packages](CONTRIBUTING.md#setup). Set `ANDROID_HOME` or put `sdk.dir` in an untracked `local.properties`, then run from the project root.

```sh
./gradlew :app:assembleDebug
```

Open `app/build/outputs/apk/debug/app-debug.apk` on your phone. The debug build installs alongside the release and keeps separate data.

[Architecture](docs/ARCHITECTURE.md) · [Design](docs/DESIGN.md) · [Run the tests](CONTRIBUTING.md#tests) · [CI results](https://github.com/mako-code/vita-code/actions/workflows/ci.yml)

## Contribute

[Ask a question](https://github.com/mako-code/vita-code/issues/new?template=question.yml), [report a bug or suggest a feature](https://github.com/mako-code/vita-code/issues/new/choose), or read the [contribution guide](CONTRIBUTING.md). Fixes, translations and accessibility improvements are welcome.

Vita Code’s source is available under the [MIT license](LICENSE). The APK includes components under other terms. See the [third-party notices](licenses/).
