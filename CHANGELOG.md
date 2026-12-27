## 1.31.0 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.
- `[inv]` views and chat menus close when the plugin is disabled or reloaded.

## 1.30.0 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling for config.yml and announcements.yml now comes from Vystorm Core. A broken file is still left unchanged and named with its line and column; a broken announcements.yml is copied aside before the next change writes it, and if that copy cannot be made, the file is not written at all.

## 1.29.1 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.29.0 — 2026-12-20

- Chat menu (/vchat): the second tab is called "Personal" instead of repeating "Chat settings", which is also a button inside it. Private message comes first and is the one highlighted button; chat settings, the new Emojis button and Report a player follow; staff tools (announcements, social spy) are at the end. The line under the title that only repeated the tabs is gone.
- New Emojis button in the Personal tab: closes the menu and lists the emoji codes in chat, the same as /vchat emojis (only shown when emojis are on and the player may use them).
- Channel details: "Write here" (switch to the channel) is the first, highlighted button, "Send once" follows.
- Moderation menu: Mute a player first, then slow mode, then Clear chat (red, still asks first). The description line under the title is gone.
- Report case: Resolve / Reopen comes first and is highlighted. The mute row is labelled "Muted" instead of "Current chat restriction", which was cut off on screens.
- Chat history: the line "Reading: <channel>" is gone (the open tab already shows it) and a selected line lists only sender and full message; the time stays in its badge.
- Ignored players, Muted players and Player reports no longer show the hint "Select an entry to see its details".
- Shorter labels where screens cut them: "Price" instead of "Cost per message", "Phrases" instead of "Saved phrases", and shorter words in German, French, Italian, Portuguese and Russian (for example the "Menu" tab in French, Italian, Portuguese and Russian).
- Buttons follow the other Vystorm plugins: one highlighted main action per screen, red only for actions that ask before they act (Clear chat, Unmute).

## 1.28.1 — 2026-12-17

- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Commands, permissions, configs and saved data stay exactly the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.28.0 — 2026-12-16

- Runs on Folia: menus, speech bubbles, mentions, keyword alerts, the chat HUD, chat tabs, the tab list and paid channels work on the thread of each player, and messages that run a command (`/msg` forwards) run on the writer's own thread. It still runs on Paper, Purpur and Spigot as before.
- Requires Vystorm Core 0.88.0 or newer.
- `/vchat msg NAME`: a vanished player never shadows a visible one with a similar name any more (`/msg Ste` reaches the visible Steve2), and the exact name of a vanished player finds nobody instead of a similar visible player.
- Chat plugin check (`compatibility-check.enabled`, on): when another chat plugin is installed (EssentialsChat, ChatControl, VentureChat, CarbonChat, LPC, ChatEx, DeluxeChat ...) or another plugin changes chat after Vystorm Chat, the console says so once at start. When another plugin replaces Vystorm Chat's chat format on a real message, the console names it once. Two chat plugins on the same messages are the usual cause of lines that come twice or in the wrong format. Nothing is shown in the chat.

## 1.27.1 — 2026-12-12

- `/channel join`, `/channel leave` and `/slowmode SECONDS CHANNEL` now accept a channel's short alias, like `/channel g` already did: `/ch leave g` hides Global instead of answering "There is no channel 'g'". Upper or lower case does not matter.

## 1.27.0 — 2026-12-10

- Tab list, chat HUD, history and chat tabs are on by default. A fresh install now starts with the tab list (`tablist.enabled`), the chat HUD (`chat-hud.enabled`), the chat history screen (`chat-history.enabled`) and the chat tabs (`chat-tabs.enabled`) switched on. Servers that already have these keys in their config.yml keep their value; only a missing key counts as on now. The Discord bridge and the network chat stay off. Every switch has a plain name in `/vadmin features`; to turn one off set it to `false` in config.yml and use `/vchat reload`.

## 1.26.0 — 2026-12-07

- Requires Vystorm Core again (the no-Core Lite mode was removed).
- Vystorm look for the normal chat (needs Vystorm Core 0.83.0 and its resource pack, on by default, `chat-look.enabled`): the chat box and the input field are drawn as a Vystorm panel instead of the black box, every channel line starts with a bar in its channel colour at the left edge (private messages pink), and the tab line shows its tabs as chips: the selected one gold, unread and mention chips pulse. Players switch bars and chips off in their personal settings ("Vystorm chat look"), the server with `chat-look.enabled: false` or Core's `screens.chat-look: false`. The box style applies at the default chat scale and line spacing.

## 1.25.0 — 2026-12-06

- New chat tabs, switched off until you set `chat-tabs.enabled: true`: a clickable tab line in the normal chat, like in Warframe. Tabs: All, every channel you can read (Party and City only while you are a member, Vystorm Parties and VystormCityClaim are used when installed), Discord (when a channel is bridged) and one tab for each private conversation, which opens by itself when someone writes to you. Click a tab and your next message goes there; a private tab writes to that player, a channel prefix like `!` still picks a channel. With `chat-tabs.filter` another tab than All shows only its own lines (plus your own, private messages and mentions); switching replays the tab's last lines (`chat-tabs.replay-lines`).
- Tabs with unread lines blink, mentions and private messages faster and in red. The blinking needs the Vystorm Core resource pack with the chat blink shader; without it unread tabs stay gold or orange. The chat HUD tile of the HUD dock shows the same tabs, blinking, and stays while something is unread.
- The tab line comes on join, on every tab change and when a new private tab opens; after that only when it scrolled away and something changed, or when a tab starts blinking, at most every `chat-tabs.refresh-min-seconds`. `/vchat tabs` shows it any time.
- Chat lines get the channel icon (click: switch to that channel), clicking the text copies it, clicking a name opens the private tab of that player. Icons per channel under `chat-tabs.icons`; switch the extras off with `line-icons` / `line-actions`.
- New network chat, switched off until you set `network-chat.enabled: true`: channels with the new `scope: network` reach every server of a Vystorm Core network (Core on the Velocity, BungeeCord or Waterfall proxy). Without such a channel a built-in Network channel is added. Lines from other servers show the server name (`network-chat.format`) and pass the receiving server's word filter, ignore lists and channel choices.
- Both switches have readable names in `/vadmin features`; existing configs keep everything as it was. All seven languages.

## 1.24.0 (unreleased)

- New chat HUD, switched off until you set `chat-hud.enabled: true`. Vystorm Core's HUD corner window (top right, drawn by Core's resource pack) shows the channel tabs with unread counts and the newest one or two chat lines, with a mention marker and a gold glow when you are mentioned. It redraws in place without flicker and fades a few seconds after the last message (`chat-hud.fade-seconds`, `chat-hud.lines`, `chat-hud.tabs`). Each player can switch it off in `/vsettings`. The normal chat is unchanged: a server cannot hide its lines, and the T key still opens the vanilla chat. Without the pack nothing extra is shown.
- New chat history screen, switched off until you set `chat-history.enabled: true`: `/vchat ui` or the History button in the chat menu. It lists the last lines of every channel you can read (page by page), a private messages tab, unread counts per channel, and a Write here button that opens the text input for the chosen channel. History is kept in memory only (`chat-history.size`).
- Both parts have their own switch with a readable name in `/vadmin features`; existing configs gain the new keys switched off. All seven languages.

## 1.23.0 (unreleased)

- New tab list module, switched off until you set `tablist.enabled: true`. It draws a header and footer with `<server>`, `<online>`, `<network_online>`, `<world>`, `<tps>`, `<ping>` and PlaceholderAPI tokens (translated defaults in all seven languages), names with prefix, suffix and a colour per group, and an order by rank. Players can be grouped into sections per server and per world; section rows and the rank order need Minecraft 1.21.2 or newer.
- With `tablist.network.enabled` and a Vystorm Core network hub (Velocity or BungeeCord), players on the other servers appear in the list, marked with their server, updated within a second and removed when they leave, when their server stops or goes silent. Server ids get readable names under `tablist.network.server-names`. Where the server cannot add list entries, the other servers are listed in the footer instead. Vanished players are never shared.
- Every part has its own switch with a readable name in `/vadmin features`: tab list, header and footer, names, other servers, sections. Existing configs gain the new keys with the module off.

## 1.22.1 (unreleased)

- Chat now holds messages when a selected channel disappears, is hidden or loses write access. One-off sends keep your subscriptions. On new installations, Trade uses a dollar sign followed by a space. Put a backslash before a shortcut to type it literally.
- Relay notifications use the accepted audience. Paid sends refund failed deliveries, and staff can suspend paid channels if the economy is unavailable. Duplicate checks remember successful messages separately for each channel.
- Private-message logging is a separate setup choice, off by default. Players can adjust mention and keyword notifications independently, and private conversations ping again after a minute of silence.
- Moderator cases accept follow-up evidence, show action outcomes and expire after inactivity. Completed cases and full histories can be archived. A mute requires a duration or an explicit permanent choice.
- Chat can recover its last working configuration, and staff can reload repaired report and mute files. Players with damaged profiles receive a private notice.
- Slow mode survives restarts. Announcement timers retain their schedule and the planner checks for conflicting edits before saving or broadcasting.
- Discord routes discard stale queued posts and report stopped destinations. Bridged channels disclose outgoing posts. Discord authors can be ignored individually and incoming messages can trigger keyword alerts.
- Shared inventory links show their expiry. Channel prices, private-message shortcuts, translated labels and slow-mode guidance now reflect what the viewer can use.

## 1.22.0 (2026-12-03)

- Use `/vchat msg PLAYER MESSAGE` for private messages. Chat shortcuts use this command even when another plugin owns `/msg`. Reply addresses the player shown on the button, and you can lock that conversation from Chat.
- Send one message to another channel without switching focus. Channel menus show working shortcuts, link back to the hub and let staff open the announcement planner. Deleting a broadcast asks for confirmation with its text.
- The chest menus page through every channel, ignored player and active mute. Opening Active Mutes directly offers Close, while opening it from Moderation offers Back.
- Repeating `/ignore` or `/unignore` keeps the requested state. Channel join and leave completion shows eligible channels, and unmute completion includes active offline mutes.
- Clearing chat asks players to confirm. From the console, use `/clearchat confirm`.

- If Vystorm Core is missing, disabled or older than 0.65.0, players can still use global chat and prefix a message with `#` for staff chat. Staff chat keeps its usual permission. Lite mode uses fixed settings. Install or update Core and restart to restore your configured channels, moderation, menus and other features.

## 1.21.0 (2026-11-29)

- With Vystorm Core 0.74.0 or newer and Vystorm Protect, open the Plugins section of an area's flags and deny Speech bubbles to hide bubbles for messages written there. Players still receive the messages. Without this integration, bubbles work as before.

## 1.20.0 — 2026-11-27

- New: a Keywords page in the chat menu. Players open `/vchat menu` (or the chat menu from `/vmenu`) and press "Keywords". The page lists their saved phrases with a Remove button each, has a text field to add a phrase, a switch to pause or resume the alerts and a test field that shows privately whether a text would match. Until now this was only possible with `/vchat keywords add|remove|pause|resume|test`.
- Every button does exactly what the command does and answers with the same message: the same length rule (2 to 48 characters), the same phrase limit (`keyword-alerts.max-keywords`), no duplicates, and the test never sends anything to chat.
- On a Vystorm Screen the page has the text fields inline. Players without screens (Spigot, Paper 1.20.6, or screens switched off) get the same page as a chest menu; adding and testing ask for the text in a dialog. The chest chat menu has the new Keywords button as well.
- The page follows the permission `vystormchat.keywords` and the switch `keyword-alerts.enabled`: without either the button is not shown. The commands stay and work as before. Texts in all seven languages.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.19.0 — 2026-11-22

- New ranking `chat:messages`: the players who wrote the most messages in public channels. Vystorm Boards shows it on a board with `{type: top, source: "chat:messages", rows: 10}`, and the same values are placeholders, for example `%vystorm_chat_top_messages_1_name%` and `%vystorm_chat_rank_messages%`.
- Only channels everyone can read count: no read permission, no party, city or faction scope, and not forwarded to another plugin. In the shipped config these are `global`, `local` and `world`. Private messages, `staff`, `trade` (it has a read permission) and the party, city and faction channels never count.
- Counting starts with this update. The plugin keeps only a number per player, with the last known name, in the new file `message-counts.yml`, never a message or a channel. It is written at most once a minute and when the server stops. Older versions do not read the file.
- Showing the ranking on a board needs Vystorm Core 0.67.0 or newer and Vystorm Boards 1.21.0 or newer. The plugin itself still runs with Vystorm Core 0.65.0 or newer; with an older Core it offers no ranking and everything else works as before.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` as "Rankings" in seven languages. Off, or with `chat.enabled` off, nothing is counted and the ranking is not offered; `/vchat reload` applies it without a restart.

## 1.18.0 — 2026-11-20

- Discord bridge, built in. It needs no extra plugin and no Discord library, and everything is off until you switch it on. Setup steps are in the README under "Discord bridge".
  - Webhooks (`discord.enabled`): give a chat channel a webhook URL under `discord.channels.<channel>.webhook` and its messages appear in that Discord channel with the player's name and head. Only channels you list there take part, and only channels with scope `global`. Private messages, the staff channel, local, party, city, faction and region chats never leave the server. A channel that only some players may read needs `allow-restricted: true` before it can be bridged.
  - Messages reach Discord after mutes, the word filter, the link filter and anti-spam, exactly as the players read them. Nothing a player writes can ping @everyone, @here or a role; pinging Discord users is a separate switch, `discord.user-mentions.enabled`. Discord markdown in player text is shown as typed, and long messages are cut to Discord's 2000 characters.
  - Server events, each with its own switch: join, leave, first join, death, advancement, server start and server stop. The texts are in the language files (`discord.events.*`) and go to `discord.events.webhook`, or to the default channel's webhook when that is empty.
  - Bot (`discord.bot.enabled`): with a bot token and a Discord channel id per chat channel (`discord.channels.<channel>.discord-id`), messages written in Discord show in that chat channel as `[Discord] Name: text` (format in `discord.bot.format`). They pass the same word filter, link filter and anti-spam as players without bypass rights, and only players who may read the channel and have not hidden it see them. Files show as "[file]", with the link only when links to that site are allowed. Replies, mentions and Discord emoji become plain text. Messages from bots and webhooks, including the bridge's own posts, are ignored. `discord.blocked-users` keeps single Discord users out.
  - The bot token belongs into `plugins/VystormChat/discord-token.txt` or the environment variable `VYSTORM_CHAT_DISCORD_TOKEN`; `discord.bot-token` in `config.yml` is read only when neither exists. The token and the webhook URLs never appear in the log, in `/vadmin config` or in the status command.
  - Extras with their own switches: the bot's status shows the player count (`discord.bot.player-count.enabled`), `/discord` shows players an invite link (`discord.invite.enabled`, left out when another plugin such as DiscordSRV owns `/discord`), and new player reports are also posted to a staff webhook (`discord.reports.enabled`, needs `reports.enabled`).
  - `/vchat discord status` (permission `vystormchat.admin`) shows which channels are bridged, the bot's connection, where the token was read from, the queue and the last error. `/vchat discord test CHANNEL` sends a test line.
  - Discord's rate limits are kept: when Discord asks to wait, messages wait in a queue (200 by default, `discord.queue-size`); when the queue is full, new messages are dropped and the console says how many. A deleted webhook or a wrong token stops that channel until `/vchat reload`, so the server never keeps sending refused requests.
  - DiscordSRV and `relay.only-channels` work as before. When DiscordSRV is installed and the bridge is on, the console warns once: a channel bridged by both would be posted twice.
  - Every new switch has a name and a description in `/vadmin features` in all seven languages. A switch that needs another one (the bot features need `discord.bot.enabled`, everything needs `discord.enabled`) does nothing while that one is off, and the console and the commands name the switch that is missing.
  - Account linking is not part of this version.

## 1.17.1 — 2026-11-20

- A `config.yml` with a YAML syntax error is no longer overwritten. Before, the plugin replaced such a file on start and on `/vchat reload` with only the three keyword-alert keys, and every other setting was lost. Now the file stays exactly as it is, the console names the line and column of the error, and `/vchat reload` answers with the same position and keeps the last working settings until the file is fixed.
- A broken `announcements.yml` is no longer replaced by an empty file: the plugin leaves it as it is and, before the next announcement change has to write it, copies it to `announcements.yml.broken-<date>` (named in the console).
- `/vadmin features` shows every switch of the plugin with a readable name in the admin's language, for example "Mentions without @" and "Staff notes on blocked messages", instead of a name built from the config key such as "Moderation › Notify staff". The names exist in all seven languages.
- A player who writes into a party, city, faction or region chat, or into a channel forwarded to another plugin's command, while `family-links.enabled` is off now reads "This needs “Vystorm family links” (family-links.enabled), which is switched off on this server." instead of "This feature is switched off on this server.", so the admin knows which switch to turn on.
- README: names the platforms the plugin was tested on (Paper and Purpur 26.2, Paper 1.20.6, Spigot 26.2) and lists all seven language files.

## 1.17.0 — 2026-11-18

- Requires Vystorm Core 0.65.0 or newer. Update Core before you update this plugin.
- Every feature can now be switched on and off in `config.yml`. All switches are on by default, so a server that updates keeps working as before; the new keys are added to your existing `config.yml` with their comments. Each switch is listed in Core's `/vadmin features` with a one-line description in seven languages and applies at once, without a restart (only `tutorial.enabled` needs one).
  - The whole plugin: `chat.enabled`. Off: Vystorm Chat leaves the server chat alone (no channels, formats, filters or mutes) and every command of it except `/vchat reload` is switched off. `/msg` and its aliases then go to the vanilla `/msg` at once, without a restart; `/reply` has no vanilla counterpart and answers the off message.
  - Channels: `quick-prefixes.enabled`, `paid-channels.enabled` (off: every channel is free), `channel-choice.enabled` (off: everybody hears the auto-join channels; the players' choices are kept), `family-links.enabled` (party, city, faction and region chats, forwarded channels and `/vtrade` through the trade channel).
  - Looks: `name-formats.enabled`, `hover-cards.enabled`, `timestamps.enabled`, `player-formatting.enabled`.
  - Links: `links.enabled`. Off: links are plain text, neither clickable nor censored or blocked. Before this version the link filter could not be turned off.
  - Moderation: `social-spy.enabled`, `clear-chat.enabled`, `slow-mode.enabled`.
  - Other: `chat-menu.enabled` (chat menu, moderation menu and the page in `/vsettings`), `relay.enabled` (off: no message stays in the server chat, so plugins like DiscordSRV see no chat), `tutorial.enabled` (needs a restart).
  - Keys that already existed keep their names and are now listed as switches too: `notify-nobody-heard`, `client-tabs`, `placeholderapi`, `console-log`, `mentions.plain-names`, `mentions.action-bar`, `moderation.notify-staff`.
- A switched-off feature answers one shared message, "This feature is switched off on this server.", its commands are hidden from help and tab completion, and its buttons leave the chat menu, the moderation menu and `/vsettings`.
- Tab completion and help follow a switch at once, without registering the command again.
- Placeholders: the plugin registers its values with Vystorm Core under the namespace `chat`: the channel the player writes in and its name, the mute and its time left, party, city and faction, the Vault prefix, suffix and group, the number of ignored players, social spy and the last private message partner. Every value also answers off the server thread, so scoreboards, tab lists and chat formats can show it. Examples: `%vystorm_chat_channel_name%` (the channel the player writes in) and `{chat:muted}`. `/vadmin placeholders chat` lists them. A value of a switched-off feature is empty.
- The off messages of keyword alerts, emoji codes and announcements are now the shared message.
- README: the compatibility line now says what the build checks, and the stale release note was removed.

## 1.16.0 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.15.0 — 2026-11-16

- Four more features can be switched off on their own in `config.yml` (and in Core's feature switches): private messages (`private-messages.enabled`), ignore lists (`ignore.enabled`), mutes (`mutes.enabled`) and player reports with the case history (`reports.enabled`). All four stay on by default.
- A feature that is off answers its commands and menu buttons with "This feature is turned off on this server." and its buttons leave the menus. Nothing is deleted: saved cases, mutes and ignore lists stay on disk and apply again when the switch is turned back on. While mutes are off nobody is muted; while ignore lists are off they have no effect.

## 1.14.0 — 2026-11-15

- Rebuild the chat overview, ignored players, moderation, active mutes, player reports, case history and read-only inventory showcase as Core Panels with paged selection, details and localized controls.
- Keep every original chest view as the fallback for older Core or unavailable panels. No item-moving menus exist in this plugin; no view remains chest-only.

## 1.13.0 — 2026-11-12

- Announcement planner: `/vchat announcements` (permission `vystormchat.announce`) opens a dialog listing every timed broadcast. Add one with a text (MiniMessage or & codes), an interval in minutes and optionally one world; edit, pause, resume, send now or delete it with a click. Stored in `announcements.yml`; setting `announcements.enabled`, also in the first-run setup.

## 1.12.0 — 2026-11-11

- Speech bubbles: messages in the global, local and world channels float above the writer's head for five seconds, seen by recipients within 24 blocks. Players switch them off in `/vsettings` → Chat; servers set channels, time, radius and width under `bubbles.*`. The bubbles are never saved with the world.

## 1.11.0 — 2026-11-11

- Short tutorial in the main menu (/vmenu → Tutorials) in all seven languages.

## 1.10.0 — 2026-11-10

- First-run setup: when the plugin is installed for the first time, admins answer a few questions or take the recommended settings, with a preview before anything is saved (needs Vystorm Core 0.54.0 or newer).
- All settings, including extra configuration files, appear in Core's new `/vadmin config` menu.

## 1.9.0 - Player reports and moderation cases

Players can use `/vchat report PLAYER REASON` or the chat menu to submit a report. Reports are explicitly unverified allegations and never trigger automatic punishment. Staff with `vystormchat.moderate` can open `/vchat reports` to inspect the reason, add timestamped notes, resolve or reopen cases and browse their history. This feature stores the submitted description; it does not secretly copy private conversations.

Staff who also have `vystormchat.mute` can confirm a timed mute (up to seven days) or unmute through the existing moderation engine. Exemption permissions still apply. History records the request before attempting moderation; the current restriction shows the outcome, so a crash does not falsely imply a completed punishment. Mute changes reach disk before successful moderation feedback is sent.

Reports and notes are stored atomically in `reports.yml`. A player can have 10 open reports, must wait one minute between submissions and cannot duplicate an open report about the same player. Cases expire after 30 days; cases older than 60 days are pruned on the next submission. Storage is bounded to 1000 cases with 100 history entries each. No new change is applied after a failed save, and corrupt report files are retained read-only. All new messages are available in all seven bundled languages.

## 1.8.0 - Spigot and CraftBukkit compatibility

- Requires Core 0.51.0 or newer.
- Bukkit async chat preserves recipient filters, cancellation and private-channel visibility; component delivery avoids duplicate native string messages. Paper events stay isolated. Inventory showcase callbacks use Core and console rendering omits client-only channel tags.
- 101 automated checks passed (97 regular and 4 Paper 1.20.6 checks). Two actual protocol clients on official Spigot 26.3 and CraftBukkit 26.3 verified exactly-once public delivery, staff-channel privacy from a non-operator, switching back to global, and readable console logs. These are targeted checks, not exhaustive third-party chat relay acceptance.

## 1.7.0 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.6.0 (2026-11-05)

- Add `/vchat keywords test TEXT` for a private, read-only preview of the first literal match within the configured limit. Testing preserves pause state, saved phrases and cooldown; it does not broadcast, apply chat filters, expand emojis or play sounds. English, German and Simplified Chinese commands and feedback.

# Changelog

## 1.5.0 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x. Plugin and tests now target Java 21; the server may require a newer Java version.
- Requires Vystorm Core 0.48.0: portable dialogs select native forms where available and chat prompts on older servers. Message, ignore and moderation actions remain available; no chat feature is disabled.
- Inventory menus and read-only inventory showcases use Core's compatibility adapter for the InventoryView class/interface change.
- Unknown configured channel icons retain their oak-sign fallback; sounds absent on older servers cannot play.
- Offline verification: `compat1206` compiles all main sources against the local 1.20.6 libraries; `test1206` exercises feature detection, chat fallback loading and inventory access against the old API. Both run as part of `check`.

## 1.4.0 (2026-11-03)

- New: persistent personal keyword alerts. `/vchat keywords` lists phrases; `add PHRASE`, `remove PHRASE`, `pause` and `resume` manage them through Core commands in English, German and Simplified Chinese. Literal case-insensitive substring matches in received channel messages trigger an action-bar hint and the existing optional mention sound. Normal mentions take priority; self messages, spy copies, private messages and externally forwarded channels do not trigger alerts.
- Config: `keyword-alerts.enabled`, `max-keywords` (default 10, maximum 20) and `cooldown-seconds` (default 10, per recipient). Missing keys are added to existing configs without replacing owner values. Permission: `vystormchat.keywords` (everyone). Phrases and pause state use the existing atomic player-profile storage.

## 1.3.0 (2026-11-02)

- New: `/vchat replylock` keeps `/r` aimed at the current private-message partner, even when someone else messages you or you message another player. Repeat to unlock; logout clears the lock. Works with the console too, keeps existing privacy and moderation checks, and includes English, German and Simplified Chinese texts. Uses existing permissions; no new config keys.
- Fixed: private-message aliases (tell, w, whisper, m, pm, dm) are omitted from Core command registration when already occupied, including aliases of vanilla commands. Core still handles localized alias collisions.

## 1.2.0 (unreleased)

- New: emoji codes. `:heart:`, `:star:`, `:smile:`, `:check:`, `:skull:`, `:coffee:` and more turn into ❤ ★ ☺ ✔ ☠ ☕ in channel messages and private messages (any letter case; unknown codes and normal colons stay as written). `/vchat emojis` (`/vchat 表情`) lists every code. Codes and symbols are set in `config.yml` under `emojis.codes`, `emojis.enabled` switches them off; permission `vystormchat.emoji` (default: everyone). Filters and anti-spam see the message as typed.

## 1.1.0 (unreleased)

Needs Vystorm Core 0.45.0.

- Simplified Chinese (zh_cn) translation.
- All ten commands (`/vchat`, `/channel`, `/msg`, `/reply`, `/ignore`, `/socialspy`, `/mute`, `/unmute`, `/clearchat`, `/slowmode`) now run through Vystorm Core's command system: subcommands, usage, help and tab completion in the player's language (`/channel liste`, `/频道 列表`, `/slowmode aus`), generated `help` per command and entries in `/vhelp`. New localized root commands from the language files, e.g. `/kanal`, `/nachricht`, `/flüstern`, `/antworten`, `/ignorieren`, `/stumm`, `/langsam` (German) and `/频道`, `/私聊`, `/回复`, `/禁言` (Chinese); Core skips any that another plugin already uses. All previous names and aliases stay. Muted players are also blocked from the localized names of muted commands (`/nachricht` like `/msg`). The commands are no longer declared in plugin.yml; `/vchat help` is now Core's generated help.

## 1.0.0 (2026-10-30)

- First release.
- Channels from `config.yml`: global, local (radius), world, trade, staff, party, city, faction and any number of own channels. Each has a format, tag, colour, read and write permission, world list, radius, cooldown, optional Vault cost, show/hide, opt-in join, a quick prefix (`!hello` goes to global) and own commands (`/g`, `/l`, `/sc` ...). Scope `region` chats with everyone in the same Vystorm Core region (city, estate, arena ...).
- Core integration instead of competition: Core's `/vtrade` runs through the trade channel (`core-trade: true`) with the same format, filters, mutes and hidden-channel setting; the party channel hands messages to Vystorm Parties' `/partychat`, so `/pc` and the channel are one chat; city and faction channels find members through VystormCityClaim and Vystorm-Factions (guarded, optional). Messages are tagged for the chat tabs of the Vystorm client mod.
- Private messages: `/msg`, `/r`, `/ignore` (with menu), `/socialspy`, "allow private messages" setting, hidden players count as offline, sound for the receiver.
- Formats in MiniMessage with placeholders, permission-based name formats, Vault prefix/suffix/group, PlaceholderAPI (results inserted safely). Hover card on every name (rank, world, play time, party, city, faction) with click to message; timestamp hover on request.
- `[item]`, `[inv]` and `[pos]` showcase: item tooltip, read-only inventory view, clickable coordinates (Core chat actions).
- Mentions: `@Name` and plain names, highlighted for the mentioned player, sound and action bar (each player can switch the sound off), `@everyone`/`@here` with permission, ping cooldown.
- Player formatting only with permissions (colour, hex, decorations, magic, gradient, `&` codes); never clicks, hovers or other tags.
- Moderation: anti-spam (repeat, flood, caps, repeated letters), word filter (whole words, look-alikes, spaced letters, regex; censor or block), link filter with allowed domains (also bare domains and IPs), mutes with time and reason (also for offline players, blocks configured commands, checked before party chat), `/clearchat`, `/slowmode` per channel or for all, staff notes, rotating chat log with daily files, size limit and clean-up.
- Menus: chat menu in `/vmenu` (Community) and `/channel` with channels, private message dialog, reply, ignore list, settings, social spy, moderation page with clear chat, slow mode and mutes; entries in Core's player menu (message, ignore, mute).
- Personal settings in `/vsettings` → Chat: mention sound, private message sound, timestamps, allow private messages, social spy and one show/hide toggle per channel.
- Built on Vystorm Core: language files (`lang/en.yml`, `lang/de.yml`), menus, dialogs, settings, config editor (`/vadmin config`), task groups, atomic files, regions, party register and chat actions.
- Never blocks the server thread: chat runs on Paper's async chat thread with snapshots of player positions and groups; file writes run on background threads; payments and item copies hop to the server thread with a time limit.

### Fixed
- `moderation.notify-staff: false` is respected: staff no longer get filter notes when it is switched off.
- "Reply" in the chat menu after the console wrote to you now answers the console instead of "Console is not online".
- Chat menu shows the private message, reply and ignore buttons only to players with `vystormchat.msg` / `vystormchat.ignore`.
- A chat error no longer sends the message as normal global chat: staff, party, faction and other channel messages stay private; the sender gets an error note.
- Channel messages no longer reach DiscordSRV and other chat plugins: new `relay.only-channels` (default `[global]`) decides which channels stay in the server chat, all others are delivered by Vystorm Chat itself.
- PlaceholderAPI results are inserted as plain text, so player-chosen text (nicknames ...) cannot add clicks, hovers or colours; admins list trusted placeholders in `placeholderapi-trusted`.
- `/mute PLAYER 30min` (a mistyped time) is rejected with a usage note instead of muting permanently; only no time or `perm` mutes until unmuted. The mute dialog accepts `perm` too.
- An unreadable `mutes.yml` was moved aside, but all mute changes afterwards were saved into a new `mutes.yml` (and over the broken file itself when moving it failed). Mutes are now not saved until the next restart, and the console says how to restore the file. A broken player profile that cannot be moved aside is no longer overwritten with defaults.
