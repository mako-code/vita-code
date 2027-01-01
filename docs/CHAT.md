[← Vita Code](../README.md) · [Setup](SETUP.md) · [Code review](REVIEW.md) · [Notifications and privacy](NOTIFICATIONS.md)

# Chats and agents

[Find a draft](#pick-up-a-draft) · [Choose a model](#choose-a-model) · [Follow a task](#follow-a-task) · [Bookmarks](#save-a-reply) · [Prompts](#reuse-a-prompt) · [Usage](#check-usage)

## Find the right chat

Open **Filter → Status → Inbox** on Home for unread results, failures and chats waiting for you. Filter by computer to focus on one machine. Inside a chat, tap the avatar to switch between pinned chats, active work and conversations that need you.

Start a task by typing or dictating. Attach files in the composer or share text, pictures and files from another app. Offline, you can read saved conversations and queue messages.

## Pick up a draft

Open **Not sent** on Home. Tap a reply, task, issue, schedule or workflow to return to the original chat or editor. A scheduled task still needs a project before it can run.

- Hold a draft to preview it. For workflows you’ll see the file name and line count.
- Tap **Edit** to continue, or **Discard** and confirm. Swiping also asks for confirmation. Reopen a changed draft before discarding it.
- If an issue says **Check issue**, [check the tracker](REVIEW.md#file-an-issue) before trying again. The draft stays protected while the submission is uncertain.

[See a draft preview](images/home-draft-preview.png)

## Choose a model

Tap the model name in the message box. If several accounts offer the same model, look for the account name and remaining usage. For a CLI login, pick its row or open **All models** and choose the CLI account, then the model. The selection applies to your next message, even in an existing chat. Sign in to each account on the computer.

- **Reasoning** · When available, drag the slider or hold the model name and slide sideways. Lift your finger to save.
- **Permissions** · Check what the agent can do. Turn on **Plan first** to review a plan before work begins.
- **Other agents** · Install or update supported providers, configure agents from the Agent Client Protocol (ACP) registry and open existing sessions. Choose which computers receive an agent configuration.

## Follow a task

**Steps** shows the plan for a request. Tap it below the request or choose **Steps** from the chat title menu for the latest plan. If the latest request has no plan, choose **Earlier steps**. Both work with Helpers off.

**Now** shows what’s happening. Tap the text above the message field to open it, or the count to see the checklist. The count comes from the plan. **Settings → Helpers → Live progress** adds up to two previous updates. When a reply is ready, tap the preview to jump to the beginning.

**Agents** sits beside the model and in the title menu. **Active** includes agents waiting for input. A pause icon means an agent is available for another assignment and doesn’t keep the task running. **History** shows past agents. **All** groups work by phase and counts each agent once.

In a read-only subagent chat, look for **Steps** under the request or at the top. **Open parent** returns to the chat that started it.

## Save a reply

1. Bookmark a request or reply from its menu.
2. Open **Bookmarks** in that chat, or **Filter → Bookmarks** on Home to search across chats. Narrow results by computer or project.
3. Tap **Read full message** to expand a long reply or tap the row to return to the chat. **Quote in original chat** appends the full reply to that chat’s draft, even if the search result shows only a few words. For a shorter quote, select the passage in the chat.

Vita saves the text on your phone for offline search and reading. For older bookmarks, open **Bookmarks** in the chat with the message loaded to update the saved text.

[See the bookmarks screen](images/bookmarks.png)

## Find a picture

Open **Gallery** from the navigation menu for pictures across chats, or tap the picture icon in a chat for that conversation. Compare pictures or jump to the original message.

Gallery can keep small previews on the phone. While a chat is open on an unmetered connection, Vita can also fetch previews before temporary files disappear. Android can clear previews to free space. Keep originals on the computer for full resolution. If files return to their original paths, tap **Try again**.

## Reuse a prompt

Pin frequent prompts to bring them to the top of matching results. In a saved prompt, write `{{?file}}` wherever you want a file name. Choose the prompt from the slash menu and fill in the field once to replace every occurrence. Review the draft before sending.

## Polish a draft

Open **+** and tap **Polish**. Review or edit the new words, or tap **Undo** to get your original draft back. The message waits for you to send it.

**If Polish is off, holding Send sends your original message.** When Polish is available for your draft, you can also hold **Send** until the ring fills and the wave starts, then release.

For example, “keep cart if payment fails. test it” can become “Keep the cart when payment fails. Add a regression test.” Your attachments stay in place.

Choose a model in **Settings → Helpers → Model for each task → Polish**.

To use Codex without starting a chat, select the same account and model as the computer’s **Text cleanup model**. **Automatic** also uses cleanup when available. Changing the cleanup model requires confirmation because it affects dictation and writing help for everyone on that computer. With a different model or older server, the provider may keep a chat.

## Check usage

- **Cost so far** in the chat menu shows tokens and estimated API costs for the chat and its subagents. Your computer needs to share usage. A dash means the price is unknown. Actual charges may differ.
- **Settings → Helpers** shows seven days of requests, tokens and cost estimates. Open **Details** for a breakdown. If counts are missing, Vita estimates one token per four bytes of prompt and reply text, excluding hidden instructions, reasoning and earlier context. Prices come from recent usage on that computer. A fraction shows how many requests are covered. You can turn off all six helpers here.
- Connect a quota source, change the reporting period or open your 2026 recap with `/wrapped`. Home screen widgets can show agent activity and account usage.

## Personalize chat

Choose a wave and a pet during [setup](SETUP.md#make-it-yours) or change them in Settings. Your pet lives on the message box and grows as you work. The cat in the [Polish demo](../README.md#from-a-rough-idea-to-a-reviewed-fix) is Soot.

In **Settings → Chat → Reading**, pick separate colors for messages and replies. **Match wave** follows your wave, **Custom** uses a swatch, color controls or a six-digit hex code, and **Neutral** uses your phone theme. Turning off **Chat bubbles** leaves agent replies as plain text and keeps your own color.

**Vibrate while an answer arrives** works independently. Opening an existing conversation stays quiet. On Android 13 or later, **Settings → Chat** also adds Quick Settings tiles for a new thread or a dictated one.

To move prompts and settings between phones, use **Settings → About** to save or load a file. It excludes sign-ins, computers and chats. Loading replaces the settings it names and adds prompts you don’t have yet.
