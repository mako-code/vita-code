[← Vita Code](../README.md) · [Setup](SETUP.md) · [Chats and agents](CHAT.md) · [Code review](REVIEW.md)

# Notifications and privacy

Open **Settings → Notifications** and turn on **Agent alerts**. A connected phone can receive alerts without a relay.

## Pick the alerts you want

| When | What to choose |
| --- | --- |
| A question or approval needs you | **When an agent needs me** |
| Work finishes | **When an agent is done** |
| A task fails | Failures still get through with completion alerts off. |

Set a project preference under **Settings → Notifications**, or override it in a chat’s menu. The chat’s choice takes priority. Android has a separate sound for finished tasks.

If you opened a local page from a chat, its completion alert can offer **Open preview**. Vita keeps the page address in memory. If the shortcut expires or Android restarts Vita, the action opens the chat instead.

By default, the completion alert waits for subagents. Turn on **Don’t wait for subagents** to hear when the main session finishes its turn. If you’re reading the chat, you’ll see the reply there. Vita groups subagent questions under the parent chat. Open **Agents** for individual results.

## Stay connected

- **While agents work** keeps the phone connected until a few minutes after the last agent finishes.
- **Always** picks up tasks started elsewhere too. It uses a little more battery.
- **Your own push relay** can wake a disconnected phone. Vita provides no shared relay. [Set up a relay](../relay/README.md) with your own Firebase project, then enter its address and password under **Settings → Notifications → Relay**.

Your computer sends a signed event to the relay. The relay passes a wake-up through Firebase Cloud Messaging without chat content. The phone then asks your computer what’s new. [What can the relay see?](../relay/README.md#what-a-relay-can-see)

## Privacy

Vita Code sends **no usage analytics or automatic crash reports**. Saved conversations, drafts and crash reports stay on the phone.

| Destination | What goes there |
| --- | --- |
| Your computer | Messages, attachments, dictation and commands go to the connected T3 Code server. Its settings determine which providers receive the data. Writing assistance can use another computer if you select one. |
| T3 Connect | If you choose it, T3 handles sign-in and relays the connection. |
| GitHub | Update checks contact GitHub. The repository picker sends the public login and filters results locally. An optional private repository token goes only to GitHub. The phone discards it when you leave the list. |
| Other sites | Opening external content can contact the site hosting it. |

Use an encrypted connection on untrusted networks. [Report a security issue privately](../SECURITY.md).
