[← Vita Code](../README.md) · [Chats and agents](CHAT.md) · [Code review](REVIEW.md) · [Notifications and privacy](NOTIFICATIONS.md)

# Set up Vita Code

Vita Code runs on **Android 12 or later**. It’s an independent app from [mako-code](https://github.com/mako-code), with no affiliation with T3 or T3 Tools, Inc. For help with the Android app, [ask here](https://github.com/mako-code/vita-code/issues/new?template=question.yml).

## Install

Download one APK from the [latest release](https://github.com/mako-code/vita-code/releases/latest) and open it on your phone.

| Your phone | Which APK to pick |
| --- | --- |
| Unsure | The file without an architecture suffix |
| 64-bit ARM | The smaller `arm64` file |
| 32-bit ARM | The `armeabi-v7a` file |

Prefer [Obtainium](https://github.com/ImranR98/Obtainium)? Choose **Add app**, enter `https://github.com/mako-code/vita-code` and keep the same variant for future updates.

**Try it offline** by tapping **Try a sample workspace** on the welcome screen. Changes stay in the sample. To use your own projects, accounts and models, leave [T3 Code](https://github.com/pingdotgg/t3code) running on your computer.

## Connect a computer

1. Join the same trusted Wi-Fi network on both devices.
2. On the computer, open **Settings → Sharing & access** in T3 Code. Enable **Network access** and choose **Create link**. You can also run `t3 pair`.
3. On the phone, tap **Connect a computer**. Scan the QR code, choose a QR image or paste the link. Check the destination before tapping **Connect**.

**No camera?** Pick the computer under **On this network** and enter its pairing code, or enter the address and code manually.

**Away from home?** Enable **T3 Connect** under **Sharing & access** and sign in to the same account on your phone. Approve the request only if the codes match.

## Make it yours

Choose [which notifications to receive](NOTIFICATIONS.md) or tap **Not now**. On the **Helpers** screen you can turn off summaries, progress updates or all helpers. Check token usage and estimated costs in **Settings → Helpers**.

Tap **Personalize the app** to choose a language, theme, wave, pet, Home layout and chat, voice and keyboard settings. Choices save on this phone as you go.

<details>
<summary>Preview the setup screens</summary>

![Choose a wave and pet, preview a chat and adjust preferences](images/setup.png)

</details>

To revisit setup, open **Settings → About → Getting started → Replay onboarding**. Choose **Chat tour** to practice reviewing commands, polishing a draft, sending a follow-up and changing models. Try **Undo rewrite** to get your original draft back. The tour works offline, uses no tokens and leaves paired computers and drafts in place.

## Add a project from GitHub

When the computer is signed in to GitHub.com, choose **Add project → GitHub**. Search the loaded public repositories or enter `owner/name` directly. Pick a repository, check the destination computer and folder, then tap **Clone project**.

You can enter a private repository name directly. To browse private repositories, **Include private repos** accepts a [fine-grained token with read-only metadata access](https://docs.github.com/en/rest/repos/repos#list-repositories-for-the-authenticated-user) for the repositories you choose. This affects the list on your phone. Cloning still uses the computer’s own access.

## Updates

**Keep the app installed** to preserve your connections and drafts. If you installed through a store or Obtainium, update there. Vita hides its update page for those installs.

For a manually installed APK, open **Settings → Updates → Check for updates**. Tap **Download**, then **Install**. Android asks you to allow Vita Code to install apps. Vita checks the size, checksum, version and signature before installation. You can also choose **Automatically on Wi-Fi** or turn off checks.

If your version can’t find an update, install the [latest APK](https://github.com/mako-code/vita-code/releases/latest) over the existing app. If Android reports a signature mismatch, stop and check where you obtained the original app.
