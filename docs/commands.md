# Moonbase commands

[Installation](../README.md) · [Permissions](permissions.md) · [Configuration](configuration.md)

Start with `/moonbase` for clickable controls, `/help` for the server's quick reference or `/moonbase help` for available commands. Try `/sethome camp`, then `/home camp` to return. To teleport to a friend, send `/tpa Alex` and wait for Alex to run `/tpaccept`.

[Menu and settings](#menu-and-settings) · [Chat and mail](#chat-and-mail) · [Friends](#friends-by-command) · [Groups](#groups) · [Teleport requests](#teleport-requests) · [Direct teleports](#direct-teleports) · [Homes and warps](#homes-and-warps) · [Activity](#activity) · [Player controls](#player-controls) · [World](#world) · [Signs](#sign-formatting) · [Inventory](#inventory) · [Staff](#staff) · [Discord](#discord)

## Reading the syntax

- Replace `<required>` and omit or replace `[optional]`. Do not type brackets. A vertical bar separates alternatives. Words outside brackets are literal. A command with no arguments shown takes none. Aliases accept the same arguments unless they already supply a value.
- `<message>`, `<action>`, `<text>` and `<command>` take the rest of the line, including spaces. Other arguments are single words. Pages are positive integers starting at 1. Use `on` or `off` for a state. Omit an optional state to toggle it.
- Use a visible online Minecraft name for `<player>` unless the entry allows an offline player. Use full names for stored records. Group, home and warp names take 1–32 letters (A–Z), digits, underscores or hyphens and ignore case.
- **Target** means a visible player on this backend, a unique name prefix, `@s` or `@p` for yourself, or `*` for all visible online players including you. An omitted target means yourself except for lightning. `*` is literal. It requires special permission. Only commands marked `target` and the separate `/channel` wildcard support it. Ordinary single-player utility lookups also accept unique prefixes and the self selectors.
- **Network** describes linked servers on Velocity. Standalone commands operate on one server. Network chat, activity and player-to-player teleports can span backends. World, inventory, homes, warps, spawn and player effects operate on the current backend.
- If a name conflicts, use `/moonbase:<command>`, for example `/moonbase:tp Alex`. `/minecraft:<command>` selects vanilla where available. Server settings and permissions decide which handles a bare name. On mod loaders, vanilla owns `/item` and `/return`. Use `/i` or `/moonbase:item` to get an item, and `/back` or `/moonbase:return` to go back. Paper also has `/bukkit:help`. Server-defined [aliases](configuration.md#command-aliases) have their own usage.

### Tab completion

Press **Tab** after a command or the start of a word. For example, try `/moonbase settings visits `, `/group join ` or `/mail send Al`. Aliases and `/moonbase:` names use the same argument hints as the full command. Use `/moonbase help` to find commands and the [permission guide](permissions.md) to check each grant. Standalone servers also require `moonbase.command.moonbase` for every `/moonbase` subcommand.

Suggestions depend on the argument. An online lookup respects visibility. Saved lists such as shares, ignored players and pending friend requests can include offline names. Settings suggest channels you can receive and groups you belong to. Type free text, new names, passwords and confirmation codes yourself.

For `/group home` and `/group delhome`, Tab lists homes of your selected group on the current server. Only members who can manage those homes get deletion suggestions. In a chat message, start a word with `:` for emoji or `[` for `[ping]`. For example, try `/msg Alex Hello :sku`. In `/alert countdown 30 green bar,c`, Tab completes the output list to `bar,chat`.

## Menu and settings

Open `/moonbase` for three rows of shortcuts grouped under **Chat & Social**, **Travel** and **Player**. Open **Profile** for statistics and AFK controls. On Velocity, **Discord** appears when the bot is enabled and you have linking permission. Players with staff controls or diagnostics also see **Staff**. On Velocity, the current linked backend decides which homes, warps and spawn shortcuts you can use. Velocity also shows its version and a help prompt in the console.

The Groups and Mail buttons count pending invitations and unread letters. Hover over Groups, Channels or Homes to see your selection, current channel or up to four saved homes. Opening the menu leaves mail unread. Navigation and travel buttons run immediately. Actions such as deleting a home, removing a member or changing privacy fill in the chat box for review. Check your selected group before sending a management command from an older panel.

| Syntax | Result |
| --- | --- |
| `/moonbase help [command]` | Velocity lists accessible subcommands or explains one name or alias, e.g. `/moonbase help msg`. Standalone lists namespaced commands without a detail lookup. |
| `/help` | Show the administrator's short clickable help text. |
| `/motd`, `/rules` | Read the configured welcome message or rules. |
| `/moonbase <chat command> [arguments…]` | Use the full name from the chat tables, e.g. `/moonbase message Alex Hello`, `/moonbase group list` or `/moonbase mail read 2`. Channel IDs also work. On Velocity use the full name even when a shortcut exists. Utility commands such as `/home` use the colon form instead. |

### Full command names under /moonbase

The forms below use the same arguments and permissions as the [chat commands](#chat-and-mail). Standalone also accepts chat aliases after `/moonbase`, such as `/moonbase msg Alex Hi`. Use the full name on Velocity.

| Purpose | Syntax |
| --- | --- |
| Choose a route | `/moonbase channel [channel] [player\|*]` |
| Switch or send once | `/moonbase local [message]`, `/moonbase global [message]` or `/moonbase <channel-id> [message]` for a configured channel |
| Send privately | `/moonbase message <player> <message>`, `/moonbase reply <message>` |
| Send an action | `/moonbase me <action>` |
| [Friends](#friends-by-command) | `/moonbase friends [subcommand…]` |
| Groups | `/moonbase group [subcommand…]`, `/moonbase groupchat [message]` |
| Privacy | `/moonbase ignore <player>`, `/moonbase dmtoggle` |
| Mail | `/moonbase mail [subcommand…]` |
| Staff chat tools | `/moonbase broadcast <message>`, `/moonbase clearchat <channel>`, `/moonbase socialspy [on\|off]` |
| Live alerts | `/moonbase alert [menu]`, `/moonbase alert [server <servers>] <show\|countdown> <duration> <colour> <outputs> <message>`, `/moonbase alert list`, `/moonbase alert stop [id\|all]` |
| Targeted announcement on Velocity | `/moonbase serverbroadcast <server[,server...]> <message>` |

### Settings panels

Press **Esc** and select **Moonbase**, or look under **Custom Options** when several menus are installed. The server can [rename and organize the menu](configuration.md#player-settings-menu) and [restrict access to individual sections](permissions.md#settings-menu). Type `/moonbase settings` to open the same menu with only the sections you can use. Choose **Friends** or type `/friends` to manage friendships. Hover over a button for a short explanation. Each click on a toggle saves that row immediately. Green shows the current choice and red means **OFF**. Use **Back** to return to the previous page or **Esc** to dismiss the menu. Personal forms expire after five minutes or when you open a new page. Reopen the menu if a button has expired.

| Section | What you can do |
| --- | --- |
| Homes | Save, rename, delete or teleport to a home. **Teleport to Bed** uses your bed or respawn point on this server, even if you have no saved homes or have a home named `Bed`. |
| Player Stats | View your profile or type another player's name. Profiles show kills, deaths, mobs killed, distance on foot and jumps when available. Offline profiles use the last saved counters from the player’s last visible server. Playtime follows your existing permissions. |
| Leaderboards | Compare playtime for today, this week, this month or all time. Select a period and choose **View Rankings**. Each page shows up to 10 players. Calendar periods use UTC. |
| Teleport | Pick an online player, then choose **Ask to Teleport to Them** or **Ask Them to Teleport to You**. Only available directions appear. The list excludes vanished players and anyone who cannot receive either request from you. Choose **Refresh** to update it. |
| Friends | Manage friend requests and see who is online. Select a friend to send a message, request a teleport, invite them to a group or view their stats. |
| Groups | Create a public, invite-only or password-protected group, browse listed groups, respond to invitations and manage your groups. |
| Change Channel | Choose where to send chat directly from the main menu. You can also find this shortcut in Chat Settings. |
| Settings → Teleport Settings | Choose who can ask in each direction and configure global auto-accept and travel confirmation. |
| Settings → Friends Settings | New friend requests, request alerts and acceptance alerts start on. **Friend Join Alerts** and **Friend Leave Alerts** start off. Each switch saves separately. Existing friends and pending requests stay in place. |
| Settings → Chat Settings | Choose where you send messages, mute or restore each channel and group in **Subscribed Channels**, manage private messages, invitations, group voice auto-join and ignored players, and adjust mentions, join, leave, death and advancement notices. Muting incoming messages leaves your sending channel unchanged. |
| Settings → Gameplay Settings | Adjust automatic AFK detection and its timeout, durability warnings, combat timer, HUD fields, hotbar refill, click to sit, personal time and weather. Toggle Night Vision (Fullbright), private death coordinates and power tools. |

**Choose who can contact you.** Private messages (including mail), group invitations, **Teleport Requests** (they come to you) and **Teleport-Here Requests** (you go to them) each have five choices.

| Choice | Who can reach you |
| --- | --- |
| Anyone | All otherwise eligible players |
| Friends | Players who have accepted a friendship with you |
| Group | Anyone who shares at least one group with you, including groups outside your active chat channel |
| Friends or Group | Any confirmed friend or member of a shared group |
| OFF | Nobody |

**Friends.** Each friend’s button shows their head, name and online status. Online friends appear first, just below the online and total counts. Choose **Send Friend Request…** below the list, then select an online player to send the request. The picker shows only eligible players. It skips vanished players, existing friends and pending requests in either direction. Choose **Refresh** to update the list. Open **Friend Requests** to accept or decline, or **Sent Requests** to cancel. Requests survive logout. Either player can remove a friendship by choosing the other player and confirming **Remove Friend**, even while the other player is offline. Vanished players appear offline to anyone who cannot see them.

**Friend alerts.** Open **Settings → Friends Settings** to turn on **Friend Join Alerts** or **Friend Leave Alerts**. To hear only about friends, turn off the general **Join Messages** and **Leave Messages** under **Chat Settings → Notifications**. If both types are on, you see one message for each friend. Ignored players and pending requests do not trigger friend alerts. On a network, friends can be on any backend. Switching servers does not trigger a friend alert. Vanishing counts as leaving and reappearing counts as joining.

Choose an online friend to **Send Message**, **Ask to Teleport to Them**, **Ask Them to Teleport to You**, **Invite to Group** or **View Stats**. You can type a private message directly in the menu. The invitation picker lists your groups that the friend hasn’t joined. Sending an invitation leaves your active group and chat channel unchanged. **Back** on a profile, invitation or message draft returns to that friend. The usual privacy, teleport confirmation and cooldown settings apply.

Open any online or offline friend and toggle **Auto-Accept Teleport Requests** to let that friend teleport to you automatically. They still need your approval to move you. Removing the friendship clears both players’ individual auto-accept settings for each other.

Choose an offline friend to see **Last online** in the server’s configured time zone. **View Stats** shows saved activity, including the last available counters. Counters start recording after the update and are specific to a backend. **Send Mail** opens a message field. Letters follow the same privacy settings, cooldown and mailbox limits as `/mail send`. The recipient can read them with `/mail read` when they return.

Each player can have 100 friends, 100 incoming requests and 100 outgoing requests. Only accepted friends count for the four audience settings above. Ignoring a player blocks new friend requests and acceptance. Friendship alone never grants automatic teleport approval. Turning a feature off and back on in chat restores its last audience.

**Gameplay.** Turn on **Private Death Coordinates** to receive your own location in chat when you die. This starts OFF and works independently of public death messages and `/back`. Turning **Power Tools** OFF pauses your bindings so you can mine normally. It shares the saved setting with `/powertooltoggle`.

- **AFK Timeout** opens a slider from 1 to 60 minutes. Choose **Set Timeout** to save or **Use Server Default** to follow the server again. The **Automatic AFK Detection** switch takes precedence. Manual `/afk` still works with detection OFF. While AFK, you’re left out of the sleep percentage.
- **Durability Warnings** start OFF. Turn them ON for a private warning when gear in either hand or worn armour reaches the selected percentage remaining. **Durability Threshold** lets you pick 1–50% or reset to 10%. A low item in the same slot won't repeat the warning every tick.
- **Combat Timer** starts ON. PvP damage starts a countdown above the hotbar for both players. Each hit resets it. Teleports and linked server switches are blocked until it ends. A refusal shows the remaining seconds. Leaving early causes a normal death, even with the display OFF. If you enable coordinates, both appear together. Servers can disable combat logging or exempt individual players.
- **HUD** settings start OFF. Choose coordinates, compass direction, biome and 24-hour world time independently. They share one line above the hotbar with the combat countdown. Personal Time leaves this clock unchanged.
- **Hotbar Refill** starts OFF. It moves one matching stack from your main inventory when you use the last stackable item in your main hand. It preserves item data and skips creative mode.
- **Click to Sit** starts OFF. Enable it with `/moonbase settings sitting on`. Stand within two blocks of a seat with both hands empty. Right-click it on Java or use the block interaction control on Bedrock through Geyser. The [default seats](configuration.md#utility-settings) are stairs, slabs and carpets. Sneak to bypass sitting. Sneak or use the dismount control to stand up. You can still use `/sit` on a clear, solid surface with Click to Sit off.
- **Personal Time** cycles through Server, Dawn, Noon, Sunset and Midnight. **Personal Weather** cycles through Server, Clear and Rain. Both start on Server. These change how the world looks to you. The actual day cycle, weather and other players' views stay unchanged. The visible effect depends on your dimension and biome.

**Managing groups.** Open **Groups** and choose a group. The star marks the selected group. Browsing a different group leaves the selection alone. Use **Select Group** to change it. Members can invite players and leave. Under **Members**, choose a player to see the actions your role allows. Managers can remove regular members and revoke invitations. Owners can also ban or unban players, promote or demote managers, transfer ownership, rename the group or disband it.

**Inviting players.** Choose **Invite Player…** and select an eligible online player to send an invitation immediately. **Refresh** updates the list. Players who already belong to the group, have a pending invitation, are banned, are vanished or cannot accept an invitation from you are hidden. Use `/group invite <player>` to invite a known offline player to your selected group.

**Group passwords.** In **Groups → Create Group**, enter the name, cycle **Access** to **Password**, then choose **Create Group** to enter the password. The group starts hidden. To protect an existing group or change its password, open the group and choose **Access & Password** as its owner. Turn **Listed in Browse Groups** on to make it discoverable while keeping the password. Confirm a switch to public or invite only to remove the password. Players can use **Join with Password** and the exact name, or select a listed group under **Browse Groups**. Invitations still work without a password.

**Group messages.** Open **Settings → Chat Settings → Subscribed Channels** to switch incoming messages **ON** or **OFF** separately for each group. This keeps your membership and sending channel unchanged.

**Allow Requests** is the master switch for both teleport directions. Your audience applies before global and per-friend auto-accept. **Confirm before Teleporting** starts off disabled. It asks before using a personal, shared or group home, warp, bed, spawn, `/back`, sending `/tpa` or accepting `/tpahere`. It prevents automatic acceptance of requests that move you. Staff teleports keep their existing rules.

### Playing without dialogs

Use `/moonbase settings text` to see your settings in chat. To keep using chat, run **`/moonbase settings textmode on`**. This saves your choice across sessions. Both `/moonbase settings` and travel confirmations then use chat. Type the command shown beside **Confirm** or click it to proceed. Use `/moonbase settings textmode off` to restore dialogs on supported clients. The pause menu remains available on clients that support it.

In chat, use [`/friend`](#friends-by-command) to manage friends and `/moonbase settings friends-settings` to change request and alert preferences. The **Friends** button stays available in the pause menu and Quick Actions even with text mode on.

A travel prompt repeats your command with a confirmation marker, for example `/moonbase:home !confirm camp` or `/moonbase:tpa !confirm Alex`. For a group home it adds `!confirm-<group-uuid>` after the name to keep the destination tied to that group. Use the exact command in the prompt. This preference is separate from the single-use [unsafe landing code](#homes-and-warps).

All of the following work by typing commands, even when the server has disabled the native menu. Each player needs the relevant [permissions](permissions.md#settings-menu). Use full player names. Where a name is ambiguous, the chat buttons use the stored identifier.

| Task | Commands |
| --- | --- |
| View one page of settings | `/moonbase settings chat`, `/moonbase settings friends-settings`, `/moonbase settings teleport-settings`, `/moonbase settings gameplay` |
| See eligible teleport destinations and directions | `/moonbase settings teleport [page]`, then `/tpa Alex` to visit or `/tpahere Alex` to ask Alex to visit |
| Invite someone without changing your selected group | `/moonbase settings invite` lists your groups. Use `/moonbase settings invite Crew [page]` to see eligible players and `/moonbase settings invite Crew send Alex` to invite Alex. |
| Create, browse and manage groups | Use [`/group`](#groups), including `/group mine`, `/group switch Crew`, `/group members`, `/group settings` and `/group invites`. Passwords typed directly into commands may appear in history and server logs. |
| Save, rename, visit or delete a home | [`/homes`](#homes-and-warps), `/sethome camp`, `/renamehome camp base`, `/home base`, `/delhome base`, `/bed` |
| Check stats and rankings | [`/profile [player]`](#activity), `/playtimetop [page]` or `/playtimetop <-today\|-week\|-month> [page]` |
| Choose where to chat | [`/channel [channel]`](#chat-and-mail) |

#### Other chat panels

| Panel | Controls |
| --- | --- |
| `/moonbase settings text` | Open personal preferences in chat. |
| `/moonbase settings channels` | Subscribe or unsubscribe from incoming channel messages. |
| `/moonbase settings notifications` | Separately control mention highlights, mention sounds, joins, leaves, deaths and advancements. |
| `/moonbase settings trusted` | Manage individual auto-accept settings in chat. |
| `/moonbase settings groups` | Turn incoming chat off for one group. You stay a member and can still send messages. Renaming the group keeps the setting. |
| `/moonbase settings ignored` | Browse the players you ignore and unblock them even while they are offline. |
| `/moonbase staff` | Toggle social spy with `moonbase.command.socialspy` or vanish with `moonbase.command.vanish`. Access to alerts or any of the three diagnostic commands also opens this panel. Each control requires its own permission. |

Personal settings survive restarts and backend switches. Social spy and vanish keep their existing session and join rules. Standalone chat recognizes `@player` mentions. Velocity uses its configured mention prefix and formatting. Player choices cannot enable a feature the operator has disabled.

#### Direct preference commands

Use lower-case options. For example, `/moonbase settings visits friends` allows teleport requests from friends. Use `off` to stop requests and `on` to restore your last audience. The chat buttons use UUIDs for stored players and groups. You can also type their exact names.

| Syntax | Accepted values and effect |
| --- | --- |
| `/moonbase settings <dmtoggle\|invites\|visits\|summons> <anyone\|friends\|group\|both\|off\|on>` | Choose who may send private messages and mail, group invitations, visit requests or summons. `both` allows friends **or** anyone in a shared group. |
| `/moonbase settings voiceautojoin <on\|off>` | Join voice at login, when you unvanish and when you change your default group. On by default. Requires access to `/group` and the [Plasmo Voice integration](configuration.md#optional-integrations). |
| `/moonbase settings timeout <minutes\|reset>` | Set the automatic AFK timeout to 1–60 minutes or restore the server default. |
| `/moonbase settings threshold <percent\|reset>` | Set the durability warning to 1–50 percent remaining or restore 10 percent. |
| `/moonbase settings personaltime <server\|dawn\|noon\|sunset\|midnight>` | Choose the time you see. |
| `/moonbase settings personalweather <server\|clear\|rain>` | Choose the weather you see. |
| `/moonbase settings <tptoggle\|tpauto\|fullbright> <on\|off>` | `tptoggle` permits teleport requests, `tpauto` accepts requests automatically and `fullbright` gives client-side Night Vision. |
| `/moonbase settings <friendrequests\|friendrequestalerts\|friendacceptalerts> <on\|off>` | Allow new friend requests, notify you of incoming requests or notify you when a request is accepted. |
| `/moonbase settings <friendjoinalerts\|friendleavealerts> <on\|off>` | Get a chat alert when a friend joins or leaves the game. Both start off and work independently of general join and leave messages. |
| `/moonbase settings combattimer <on\|off>` | Show or hide the PvP countdown above the hotbar. |
| `/moonbase settings <direction\|biome\|clock> <on\|off>` | Toggle each additional HUD field. |
| `/moonbase settings <refill\|sitting> <on\|off>` | Toggle Hotbar Refill or Click to Sit. |
| `/moonbase settings <coordinates\|durability> <on\|off>` | Toggle the coordinates HUD or low durability warnings. |
| `/moonbase settings <deathcoords\|powertooltoggle> <on\|off>` | Enable or disable private death coordinates or power tools. |
| `/moonbase settings <tpconfirm\|autoafk> <on\|off>` | Set travel confirmation or automatic AFK detection. |
| `/moonbase settings channels <channel-id> <on\|off>` | Change incoming messages for a channel you can receive. |
| `/moonbase settings <notice> <on\|off>` | Set one of `highlights`, `sounds`, `joins`, `leaves`, `deaths` or `advancements` directly, e.g. `/moonbase settings sounds off`. |
| `/moonbase settings groups <group> <on\|off>` | Enable or mute delivery from a group you belong to. |
| `/moonbase settings ignored [page]`, `/moonbase settings ignored remove <player>` | List or unblock an ignored player. |
| `/moonbase settings trusted [page]`, `/moonbase settings trusted add <player>`, `/moonbase settings trusted remove <player>` | List individual auto-accept settings, add a visible player by exact name or remove an existing entry, including offline players. |
| `/moonbase staff <vanish\|socialspy> <on\|off>` | Set the corresponding staff control explicitly. |

## Friends by command

Use `/friends` or choose **Friends** under **Chat & Social** in `/moonbase`. For example, run `/friend add Alex`. Alex can click **View requests** or type `/friends accept Sam` if your name is Sam. Once accepted, the friendship appears in both players’ lists and the pause menu. Manage requests and contacts here. To change request and alert preferences, use `/moonbase settings friends-settings`.

Use `/friend` or `/moonbase friends` for the same actions as `/friends`. Use `/moonbase:friends` or `/moonbase:friend` if another plugin uses the short name. Type a full player name or click a button. Tab completion suggests eligible players for new requests and names from the relevant list for other actions.

| Command | Result |
| --- | --- |
| `/friends`, `/friends list [page]` | Show online friends first, followed by offline friends. Click a name for actions. The buttons show incoming and outgoing request counts. |
| `/friends online [page]` | Show only friends you can see online. |
| `/friends available [page]` | Choose an eligible online player to add. |
| `/friend add [player]`, `/friend request [player]` | Send a request or open the player picker if you omit the name. |
| `/friends requests [page]`, `/friends received [page]` | Review incoming requests. |
| `/friends sent [page]` | Review requests you sent. |
| `/friend <accept\|decline> <player>`, `/friend cancel <player>` | Answer a request or cancel one you sent. Pending requests survive logout. |
| `/friend view <player>` | Check status and available actions, including messaging, mail, stats, teleports, group invitations and last seen. |
| `/friend <trust\|untrust> <player>` | Allow or stop automatic visits from an accepted friend, even while they’re offline. This applies to `/tpa` only. |
| `/friend remove <player> [confirm]` | Review the removal. Add `confirm` to remove the friendship and revoke both individual auto-accept grants. |
| `/friends previous [page]`, `/friend forget <player>` | Review or forget one-way contacts imported from older versions. Use `add` to send a new request. |
| `/friends help` | Show the command options in chat. |

## Chat and mail

| Command | Aliases | What it does |
| --- | --- | --- |
| `/channel [channel] [player\|*]` | `/ch` | Browse routes or select a channel ID, alias, `group` (selected group) or one of your groups by name. Staff can switch another player or everyone visible. A forced switch grants no send or receive permissions. |
| `/local [message]` | `/l` | Switch ordinary chat to this backend, or send one local message without switching. |
| `/global [message]` | `/g` | Switch to network chat, or send one message there. Standalone has one audience for both public channels. |
| `/message <player> <message>` | `/msg`, `/tell`, `/w`, `/m`, `/t`, `/pm`, `/whisper` | Send a private message to an online player. `/msg Alex Meet at spawn?` uses the same permission. |
| `/reply <message>` | `/r` | Reply to your last private conversation. |
| `/me <action>` | `/action`, `/describe` | Describe an action in your active channel, e.g. `/me waves`. |
| `/ignore <player>` | `/block` | Toggle ignoring a player. Use the Ignored panel to unblock offline. |
| `/dmtoggle` | `/msgtoggle` | Toggle incoming private messages and mail. |
| `/groupchat [message]` | `/gc`, `/pc` | Route ordinary chat to your selected group, or send just one message to it. |
| `/alert [menu]` | — | Open the clickable alerts menu in chat. |
| `/alert <show\|countdown> <duration> <colour> <outputs> <message>` | — | Add a notice or countdown on the standalone server or across the network. |
| `/alert server <server[,server...]> <show\|countdown> <duration> <colour> <outputs> <message>` | — | Velocity only. Limit the alert to the named backends. |
| `/alert list`, `/alert stop [id\|all]` | — | List live bars with their IDs and targets. Stop one by ID. Both `/alert stop` and `/alert stop all` clear every bar. |
| `/broadcast <message>` | `/bc`, `/bcast`, `/shout` | Announce to the entire network or standalone server. |
| `/serverbroadcast <server[,server...]> <message>` | `/sbc`, `/sbcast` | Velocity only. Comma-separated backend names, without spaces. Example `/sbc lobby,survival Restart in 5 minutes`. |
| `/clearchat <channel>` | — | Push earlier chat out of view with blank lines. Use a public channel ID or alias. Global reaches everyone, server scope stays local. Exempt viewers keep history. |
| `/socialspy [on\|off]` | `/spy` | Monitor eligible messages you would otherwise miss, including private and group chat. Requires staff access. |

**Alerts.** Open `/alert` or choose **Staff → Alerts** in `/moonbase`. The menu shows live bars and their targets. Hover over a preview for the full message and ID. **Refresh** updates the list. **Stop** and **Stop all** fill in a command for you to confirm with Enter.

1. Choose **New notice** or **Countdown**. Both start at one minute with a yellow bar and a chat message.
2. Pick a duration or click **Custom**, enter a value like `3m10s` and press Enter. Select the colour and toggle the outputs you want.
3. On Velocity, click **All servers** to select specific backends, then **Done**. Leave the default to reach the whole network.
4. Click **Write message**, add your text to the command and press Enter to send it.

Several bars can run at once. Start a persistent welcome bar with `/alert show 0 blue bar Welcome!` and add a countdown with `/alert countdown 3m10s red bar,chat Dragon fight`. The countdown starts at `3:10`. When it finishes, the welcome bar stays up.

- Use minutes (`3m`), seconds (`10s` or `10`) or both (`3m10s`), up to 24 hours. Only `show` accepts zero for an indefinite bar.
- Colours are `blue`, `green`, `pink`, `purple`, `red`, `white` and `yellow`. Outputs are `bar`, `chat`, `discord`, `bar,chat`, `bar,discord`, `chat,discord` and `all`. Standalone supports `bar`, `chat`, `bar,chat` and `all` (both).
- On Velocity, try `/alert server lobby,survival countdown 5m yellow all Restarting`. Separate backend names with commas and no spaces. Tab completes names. An unknown backend cancels the entire command.
- Players see live bars when they join or enter a matching backend and lose them when they leave. Chat and [Discord](configuration.md#live-alerts) receive the initial notice once. Only bars appear in `/alert list`. Press Tab after `/alert stop ` to pick an ID. Alerts never execute commands.

Velocity also handles `/minecraft:msg <player> <message>`, `/minecraft:tell <player> <message>`, `/minecraft:w <player> <message>` and `/minecraft:me <action>` through Moonbase. Use the exact player name. These follow the same private message and action checks. Standalone chat accepts up to 256 characters without control characters.

Velocity registers `/<channel-id> [message]` and each configured alias like `/g`. The two defaults above can change. `/channel group *` uses each player's own selection. `/channel Crew *` only works for members of Crew. Standalone has fixed channels.

Type `[ping]` to share your latency in milliseconds. It shows `N/A` before the first measurement. Emoji codes include `:rofl:`, `:sob:`, `:skull:`, `:heart:`, `:fire:`, `:joy:`, `:wave:` and `:+1:`. Unknown codes remain unchanged. Emoji appearance depends on your client font.

<details>
<summary>All emoji codes</summary>

- Faces include `:rofl:`, `:joy:`, `:sob:`, `:smile:`, `:grin:`, `:laughing:`, `:cry:`, `:wink:`, `:thinking:`, `:sweat_smile:`, `:pleading_face:`, `:sunglasses:`, `:heart_eyes:`, `:rage:`, `:scream:`, `:clown:` and `:saluting_face:`.
- Gestures include `:wave:`, `:clap:`, `:pray:`, `:ok_hand:`, `:thumbsup:`, `:+1:`, `:thumbsdown:`, `:-1:`, `:muscle:` and `:shrug:`.
- Other reactions include `:skull:`, `:heart:`, `:broken_heart:`, `:fire:`, `:eyes:`, `:tada:`, `:sparkles:`, `:star:`, `:100:`, `:rocket:`, `:poop:`, `:check:` and `:x:`.

</details>

On Velocity, use `@Alex` to mention someone, `[item]` or `<item>` to show your held item and `[coords]` or `<coords>` to share your location with everyone reading the message. Tokens and limits depend on [chat settings](configuration.md#chat). Tab suggests visible names after the mention prefix. Clients older than 1.19.1 only get command suggestions. LibertyBans mutes, link permissions, ignores and player preferences can affect delivery.

| Mail command | Result |
| --- | --- |
| `/mail`, `/mail read [page]` | Open the inbox or a page of letters. Reading marks displayed mail as read. |
| `/mail send <player> <message>` | Leave a letter for a known player, even offline. Example `/mail send Alex Your order is ready`. Private message rules, expiry, capacity and cooldowns apply. |
| `/mail clear`, `/mail clear all` | **Delete every letter**, including unread mail. |
| `/mail clear read` | Delete read letters only. |
| `/mail clear <number>`, `/mail clear <letter-uuid>` | Delete the current letter at a positive list number or use the stable ID supplied by the Delete button. Numbers can change. |

## Groups

Avoid `group` and existing channel IDs and aliases when choosing a group name. Use full player names for management. Members, invitees and banned players can also be identified from saved records while offline.

Use `/party` anywhere you see `/group`. For example, `/group create Crew --invite-only`, then `/group invite Alex`. Alex joins with `/group accept Crew`. Use `/group switch Crew` before managing it and `/gc Hello` to send one line.

Players can belong to 10 groups and own up to 3 of those. They receive chat from every group they belong to. The first group becomes selected. Joining or creating another group keeps the current selection.

| Command | Behavior |
| --- | --- |
| `/group` | Open the group overview with shortcuts to memberships, browsing, invitations and creation. |
| `/group voice` | Join the selected group's voice channel. This replaces your current Plasmo voice group. Use the Groups key binding to speak. |
| `/group voice list` | See who is speaking and who is listening in your selected group without joining voice. |
| `/group voice leave` | Leave your current Moonbase voice channel, even if you changed your selected group. |
| `/group homes [page]` | List the selected group's homes on the current server. Click a name to travel. |
| `/group home [name]` | Travel to a group home. The default name is `home`. |
| `/group sethome [name]`, `/group delhome [name]` | Owners and managers can save, replace or remove homes for their selected group. The default limit is two per group on each server. |
| `/group tag <tag\|off>` | Owners can set a public tag of 1–6 letters, digits or underscores. The selected group's tag appears beside the sender's name in public chat, including tags of private groups. |
| `/group colour <colour\|off>` | Owners can colour the public tag and group chat label. Use `red`, `gold`, `yellow`, `green`, `aqua`, `blue`, `light_purple`, `white`, `gray`, `dark_green`, `dark_aqua` or `dark_purple`. `/group color` also works. |
| `/group members [page]` | Browse members and pending invitations. Managers and owners see controls for eligible players. |
| `/group settings` | Review your role and group access, manage new invitations, or leave. Owners can change access, rename, transfer, review bans or prepare to disband. |
| `/group mine` | Lists your groups and roles. A star marks the selected group. |
| `/group switch <name>` | Selects the group for management commands and `/gc`. Ordinary chat follows if you were chatting in a group. Local and global chat stay as they were. Voice follows if **Auto-Join Group Voice** is on. |
| `/channel <name>` | Selects a group by name and routes ordinary chat to it. Use `/gc` without a message to chat in the selected group. |
| `/gc <message>` or `/group chat <message>` | Sends to the selected group. |
| `/group send <name> <message>` | Sends one message to another group without switching. |
| `/group create <name> [password]` | Creates a public group without a password or a hidden password group with one. Use `/group create <name> --invite-only` to require invitations. |
| `/group list [page]`, `/group join <name> [password]` | Browse public and listed password groups. You can join a hidden password group by name. |
| `/group privacy public`, `/group privacy invite-only` | The owner opens the group to everyone or hides it and requires an invitation. Either change clears the password. |
| `/group privacy password <password>`, `/group password <password>` | The owner sets or changes the password. Changing an existing password preserves the listing setting. |
| `/group listing on`, `/group listing off` | The owner shows or hides a password group in the list. Listing it keeps the password requirement. |
| `/group invite <player>` | Any member can invite someone who has played before, even while they're offline. |
| `/group invites` | Shows pending invitations with actions to accept or decline. You also get a reminder at login. |
| `/group accept <name>`, `/group decline <name>` | Join by invitation without a password or dismiss the invitation. |
| `/group invites off`, `/group invites on` | Block or allow new invitations. Pending invitations stay available. Ignoring a player blocks new invitations from them. |
| `/group revoke <player>` | The owner or a manager cancels a pending invitation. |
| `/group ban <player>`, `/group bans [page]`, `/group unban <player>` | The owner can ban a player, list bans or lift one. A ban removes membership, cancels invitations and blocks rejoining that group only. |
| `/group kick <player>` | Managers can remove ordinary members. The owner can also remove managers. |
| `/group promote <player>`, `/group demote <player>` | The owner grants or removes the manager role. |
| `/group rename <name>` | The owner changes the group's name. Memberships and invitations stay with the group. |
| `/group transfer <player>` | The owner hands the group to another member and becomes an ordinary member. |
| `/group leave` | Leaves the selected group. Owners must transfer ownership or disband first. |
| `/group disband` | Prompts the owner to confirm with `/group disband <name>`. This removes the group for everyone. |

On standalone servers, `/group status` also opens the overview and `/group chat` with no message selects group chat. On Velocity use `/group` and `/gc` respectively.

In **Groups**, **Join Group Voice** connects you immediately to the starred group. Open a different group's details to join its voice channel without switching text groups. The button appears when the voice integration is available. You can also use the voice buttons in `/group` or the commands above. Leaving the group, being kicked or banned, disbanding or disconnecting ends voice access. With MariaDB, each proxy rechecks occupied channels every five seconds for membership changes made elsewhere.

**Auto-Join Group Voice** is on by default. Turn it off under **Settings → Chat Settings** or with `/moonbase settings voiceautojoin off`. Moonbase joins your starred group’s voice channel at login or when you unvanish. When you change your default group with **Select Group** or `/group switch <name>`, Moonbase moves you to its voice channel as soon as Plasmo Voice is connected.

Vanishing disconnects you from Moonbase group voice. You can rejoin while vanished with `/group voice` or **Join Group Voice**. Group members can hear you if you do. If you log in vanished, auto-join waits until you unvanish.

Use `/group voice leave` to stay out until you change your default group, unvanish or log in again. Turn auto-join off to keep voice independent of chat. Switching between global, local and group chat leaves voice alone, even when you use `/channel <group>` to chat in a different group. Joining a group, sending a one-off message and switching servers also leave voice alone. Moonbase skips automatic joins while you are vanished and leaves unrelated Plasmo rooms alone.

Passwords must be 4–64 characters with no whitespace or control characters. `--invite-only` is a literal creation flag in place of a password. A password check is limited to five attempts per player per minute across groups on each proxy or standalone server. An invitation still works. Use the exact group name for disband confirmation. Group home names follow the same rules as personal homes. Omitting a name selects `home` for saving and deletion too.

Invitations last 24 hours by default. Set `utilities.group-invite-minutes` in `config.yml` to 1–525600 minutes. Changes apply to new invitations.

**Password entry.** The **Groups** menu works across platforms. The password is visible as you type. Moonbase sends it separately from command text and saves only a hash. Use a unique password for each group. On standalone Paper and Purpur, you can also use `/group create <name> ?`, `/group join <name> ?` or `/group password` to enter the password in a dialog. The dialog displays the characters while you type. It closes on Escape and expires after two minutes. Typing a password directly in a command still exposes it to command history and potentially server logs.

Losing the selected group clears the selection. Use `/group switch <name>` to choose another. If ordinary chat was going to the removed group, it returns to the default channel.

[Group voice setup](configuration.md#optional-integrations) requires Plasmo Voice on the client. Only the Groups activation counts as speaking in the voice list.

## Teleport requests

| Command | Aliases | What it does |
| --- | --- | --- |
| `/tpa <player>` | `/call`, `/tpask` | Ask to teleport to that player. |
| `/tpahere <player>` | — | Ask that player to teleport to you. |
| `/tpaall [player]` | — | Ask eligible players to come to you, or to the named destination player on their behalf. One request cooldown covers the batch. |
| `/tpaccept [player]` | `/tpyes` | Accept the newest pending request, or the one from that sender. |
| `/tpunsafe <code>` | — | Confirm your own unsafe landing once. Use the four-digit code in the warning within 30 seconds, e.g. `/tpunsafe 4821`. |
| `/tpdeny [player]` | `/tpno` | Decline the newest pending request, or the one from that sender. |
| `/tpacancel [player]` | `/tpcancel` | Withdraw all your outgoing requests or only the one to that recipient. |
| `/tptoggle [player] [on\|off]` | — | Allow (`on`) or block (`off`) incoming requests and ordinary direct teleports. Staff may change another player's setting. |
| `/tpauto [player] [on\|off]` | — | Automatically accept requests that pass your audience settings. Staff may set it for someone else. Both settings persist. |

By default requests expire after 60 seconds and sending has a 5-second cooldown. Players must remain mutually visible. During a warmup, avoid pressing movement keys. Looking around, jumping in place on land and drifting with a current are fine.

**Per-friend auto-accept.** Keep `/tpauto off` to auto-accept only the players you select under **Friends**. This applies to `/tpa` only. The global `/tpauto on` setting applies to everyone who passes your audience filters, even if their individual switch is OFF. The `/moonbase settings trusted` chat command still manages the same saved list of up to 100 players, including existing entries for people outside your friends list. Both controls use `moonbase.command.tpauto`.

## Direct teleports

These move players without a request. `/tp`, `/tphere` and `/tpall` respect other players' opt-outs. The override variants still check visibility. Cross-server moves also follow [travel rules](configuration.md#teleports-between-servers).

| Command | Aliases | What it does |
| --- | --- | --- |
| `/tp <destination>` | `/teleport`, `/tele`, `/tp2p` | Go to a visible player. With offline access a known offline name can use its saved position. |
| `/tpo <destination>` | — | Like `/tp` to an online player, overriding opt-out. |
| `/tphere <player>` | `/s` | Bring that player to you. |
| `/tpohere <player>` | — | Bring the player even if they opted out. |
| `/tpall [destination]` | — | Move other eligible players to you or a named online player. The destination stays put. |
| `/tpoffline <player>` | `/otp`, `/offlinetp`, `/tpoff` | Go to a known offline player's saved logout position. Hidden players expose at most their last public position. |
| `/tppos <x> <y> <z> [yaw pitch] [world]` | — | Move yourself to coordinates on this backend. `/tp <x> <y> <z> [yaw pitch] [world]` also needs coordinate access. |
| `/back` | `/return` | Return to the previous location, including a cross-server move in this proxy session. Death return needs permission and the server setting. |

`/tp <player> <destination>` and `/tpo <player> <destination>` move the first player to the second. Both names are required in these forms. The matching [`.others` permission](permissions.md#travel) is required.

Coordinates are numbers within ±30,000,000. Use `~` for the current value or `~5` and `~-2.5` for offsets, including angles. Supply both angles in degrees or neither. Pitch is limited to −90 through 90. With four arguments the fourth is a world. Without a world or facing, yours are retained. Examples include `/tppos ~ ~5 ~` and `/tppos 100 80 -25 90 0 minecraft:overworld`. Check the landing first.

## Homes and warps

| Command | Aliases | What it does |
| --- | --- | --- |
| `/home [name]` | — | Visit `home` by default. Without that name, visit your only home, list several, or fall back to your bed then spawn when enabled. `/home bed` prefers a saved home called `bed`. |
| `/homes [page]` | — | List your saved locations and actions. |
| `/sethome [name]` | `/createhome` | Save or replace a home at your position. Defaults to `home`. |
| `/delhome [name]` | `/remhome`, `/rmhome` | Delete a home and its shares. Defaults to `home`. |
| `/renamehome <old> <new>` | — | Rename a saved home to an unused name and retain shares. |
| `/sharehome [page]` | — | List outgoing shares. Use `/sharehome <home> <player>` to grant access by full online name on this backend. |
| `/unsharehome <home> <player>` | — | Revoke by saved guest name or UUID, even offline. Tab suggests guests for the selected home. Use the Revoke button after a name change. |
| `/sharedhomes [page]` | — | List homes other players have shared with you. |
| `/sharedhome <owner> <home>` | — | Visit a shared home by saved owner name or UUID and home name. Tab suggests owners and then the homes each shared with you. The owner can be offline. |
| `/warp [name] [player]` | — | Without a name, browse warps. With a name, go there or send the second player there, subject to opt-out. |
| `/warps [page]` | — | List warps you can access. |
| `/warpinfo <name>` | — | Show the warp's world, coordinates and facing. |
| `/setwarp <name>` | `/createwarp` | Create or replace a warp at your position. |
| `/delwarp <name>` | `/remwarp`, `/rmwarp` | Delete that warp for everyone. |
| `/spawn [player]` | — | Go to this server's spawn or send another player there, subject to opt-out. |
| `/setspawn` | — | Save your position as this server's spawn. |
| `/bed` | — | Return to your bed or respawn location. |

Staff may use `/homes <player>: [page]`, `/home <player>:<name>`, `/sethome <player>:<name>`, `/delhome <player>:<name>` or `/renamehome <player>:<old> <new>` for a visible online owner on this backend. Keep the colon attached, e.g. `/homes Alex: 2`. Type the start of a player’s name and press Tab to complete the owner. After the colon, Tab lists saved homes for travel, deletion and renaming. `/sethome Alex:camp` saves **your** position for Alex. Each command has a separate grant.

Shares follow player IDs through renames and home updates. A replacement after deletion needs a new grant.

**Landing safety.** Accepted requests, personal, shared and group homes, and `/warp` check where the player will land. If the spot is in blocks, lava, fire, or a portal, outside the world border, or over a fall of more than three blocks, Moonbase looks for the nearest safe spot. Creative and spectator players skip the check. Direct staff teleports go exactly where they are told.

When there is nowhere safe to land, only the player who would move can click **Teleport anyway** or type `/tpunsafe <code>` within 30 seconds. For `/tpa` this is the sender. For `/tpahere` this is the recipient, even with auto-accept. Ignoring the warning leaves you where you are. Confirming risks injury or death. The code works once for the original spot. If the destination moves, start a new trip. Warmups and cooldowns still apply.

## Activity

| Command | Aliases | What it does |
| --- | --- | --- |
| `/afk [on\|off]` | — | Set or toggle away status. The server default is five minutes. Change your timeout under **Settings → Gameplay Settings**. Move, send a chat message or run a command to return. Getting pushed or drifting in water leaves you AFK. Manual and automatic AFK both exclude you from the sleep percentage. AFK time still counts toward playtime. |
| `/profile [player]` | — | Open your card or a known player's. Online cards show AFK status and available counters from the current backend, refreshed about every three seconds. Offline cards use the most recent saved public counters. |
| `/playtime [player] [server]` | — | Show lifetime and per-server time plus UTC day, week and month totals. A server filter requires the player first, even for yourself. Example `/playtime Alex survival`. Use `local` on standalone servers. |
| `/playtimetop [server] [page]` | `/ptop` | Rank everyone and see your own rank. One number means a page. Substitute `-today`, `-week` or `-month` for the server to rank across the network, e.g. `/ptop -week 2`. |
| `/seen <player>` | — | Look up a known player's current server or last public logout, with relative and local time. |
| `/whois <player>` | — | Show presence or last logout plus lifetime playtime. |
| `/list` | `/online`, `/playerlist`, `/plist`, `/who` | List visible players. On Velocity includes counts by backend and a network total. |
| `/ping [player]` | `/pong` | Show your latency or a visible online player's in milliseconds. |
| `/near` | `/nearby` | List visible players in your world within the configured radius (default 200 blocks). |
| `/getpos [player]` | `/coords`, `/position`, `/whereami`, `/getlocation`, `/getloc` | Show world, coordinates, yaw and pitch for yourself or one player here. |
| `/depth` | `/height` | Show height relative to sea level. |
| `/nethercoords [x z [overworld\|nether]]` | — | Convert your current X/Z or a pair of coordinates to the other dimension. The last argument overrides the **source** dimension. Overworld to Nether divides by eight, the reverse multiplies by eight. Results round down, including negatives. Y is unchanged. |
| `/sit` | — | Sit where you stand. Sneak to stand up. |
| `/compass` | `/direction` | Show your facing direction and bearing. |
| `/serverinfo` | `/mem`, `/memory` | Show used and maximum JVM memory on this backend. |

Weeks start on Monday. Moonbase retains 31 UTC days of daily counters. Lifetime totals survive daily pruning. Time before tracking began is unavailable. Hidden sessions freeze the public view at vanish or the preceding public logout. A record with no public session may be unavailable.

## Player controls

| Command | Aliases | What it does |
| --- | --- | --- |
| `/gamemode <mode> [target]` | `/gm` | Change game mode. Use a name, letter code or number from the table below. |
| `/fly [target]` | — | Toggle flight permission in game. |
| `/invuln [target]` | `/god`, `/godmode`, `/tgm` | Toggle invulnerability. |
| `/speed [walk\|fly] <speed> [target]` | — | Set walking speed unless `fly` is specified. Speed is an integer from 0 to 10 up to the server cap. |
| `/walkspeed <speed> [target]` | `/wspeed` | Set walking speed (0–10). |
| `/flyspeed <speed> [target]` | `/fspeed` | Set flying speed (0–10). |
| `/heal [target]` | — | Restore health. |
| `/feed [target]` | `/eat` | Restore hunger. |
| `/rest [target]` | — | Reset the time since rest used by phantom spawning. |
| `/extinguish [target]` | `/ext` | Put out a burning player. |
| `/fullbright [on\|off]` | — | Toggle client-only Night Vision with no icon or particles. Your choice persists but only applies where permitted. Real potions keep counting down. |
| `/suicide` | — | Kill your own character. Normal death consequences apply. |
| `/lightning [target]` | `/smite`, `/shock`, `/strike`, `/thor` | Without a target, strike the block in sight up to 128 blocks away. **Can start fires.** With a target only selected players take lightning damage and no fire starts. |
| `/kittycannon` | — | Launch a kitten in the direction you face. It disappears after a second in a harmless flash and boom. |

| Mode values | Shortcuts accepting `[target]` |
| --- | --- |
| `survival`, `s`, `0` | `/gms`, `/survival`, `/survivalmode` |
| `creative`, `c`, `1` | `/gmc`, `/creative`, `/creativemode` |
| `adventure`, `a`, `2` | `/gma`, `/adventure`, `/adventuremode` |
| `spectator`, `sp`, `3` | `/gmsp`, `/sp`, `/spec`, `/spectator` |

`/gmt [target]` chooses survival if **you** are creative and creative otherwise. Examples include `/gm sp`, `/speed fly 4 Alex` and `/feed *`.

## World

| Command | Aliases | What it does |
| --- | --- | --- |
| `/world [world]` | — | Move between loaded worlds at scaled coordinates, looking for a safe landing. Without a name go to the Nether, or back to the Overworld from the Nether. |
| `/top` | — | Land at the highest suitable block above you. |
| `/bottom` | — | Move to the lowest safe place below you. |
| `/jump` | `/j`, `/jumpto` | Jump to the block in your line of sight. |
| `/time` | — | Read the time in ticks. Use `/time [set] <value>` to change it. Use nonnegative ticks, `day` or `sunrise` (1000), `noon` (6000), `night` or `sunset` (13000), or `midnight` (18000). |
| `/day` | — | Set day (1000 ticks). |
| `/night` | — | Set night (13000 ticks). |
| `/weather <type> [seconds]` | See below | Use `clear`, `sun` or `sunny` for clear skies, `rain` or `storm` for rain, or `thunder` for a thunderstorm. Duration is 1–1,000,000 seconds, default 300. |

`/sun [seconds]` selects clear skies. `/rain [seconds]` and `/storm [seconds]` both select rain. Time and weather affect the current world.

Use a loaded dimension ID such as `minecraft:the_nether`, or a Paper world name. Shortcuts include `world`, `overworld` and `normal` for the Overworld, `nether`, `the_nether` and `world_nether` for the Nether, and `end`, `the_end` and `world_the_end` for the End.

## Sign formatting

Type formatting directly into a normal or hanging sign, on either side. Mix Minecraft `&` codes and MiniMessage on the same line. For example, `&a<b>Shop` makes **Shop** green and bold. Formatting appears when you finish editing. Each line starts fresh.

For more room, look at an editable sign within reach and run `/sign` to open the side facing you. If you aren’t looking at a sign, you have 30 seconds to right-click one. Choose one line, enter the text and select a color or style. Choose both **Color** and **Gradient end** for a two-color gradient.

The top of the editor shows the current line. Press **Preview** after each edit to refresh the formatted text and keep your draft and selections. The preview shows text styles only. Sign width, dye and glow can affect how it looks in the world. **Save** updates just that line. Clear the field and save to erase it. **Back** discards the draft. The dialog expires after two minutes.

| Effect | Minecraft code | MiniMessage |
| --- | --- | --- |
| Named colors | `&0`–`&9`, `&a`–`&f` | `<gold>Town`, `<color:gold>Town` |
| Hex color | `&#ff8800Sale` | `<#ff8800>Sale` |
| Bold, italic, underline | `&l`, `&o`, `&n` | `<bold>`, `<italic>`, `<underlined>` |
| Strikethrough, obfuscated | `&m`, `&k` | `<strikethrough>`, `<obfuscated>` |
| Reset | `&r` | `<reset>` |
| Gradient or rainbow | — | `<gradient:red:gold>Market`, `<rainbow>Open` |

When you choose a line in `/sign`, the text field shows the formatting codes you have permission to use. For example, `&a<b>Shop` can reopen as `&a&lShop`. Change just `Shop` to `Store` to keep the green, bold text. Minecraft saves the styles, so the spelling can change. The editor restores matching two-color gradients and rainbows as tags. Other color patterns may appear as individual color codes.

The vanilla editor still opens with plain text. Both editors preserve unchanged lines. The dialog accepts 256 characters including codes and warns you if the formatting is too long to show. Keep visible text short, especially on hanging signs. Waxed signs cannot be edited. See [sign permissions](permissions.md#sign-formatting).

## Inventory

See [inventory permissions](permissions.md#inventory) and [target permissions](permissions.md#target-permissions) for grants. Use a registry ID such as `diamond` or `minecraft:diamond`. The item blacklist applies to spawning. Held items are in your main hand.

`/give` and `/item` accept whole amounts from 1 to `utilities.max-item-amount` (2304 by default). Omit the amount for one item. Each recipient gets normal stacks. Any items that do not fit drop at their feet.

| Command | Aliases | What it does |
| --- | --- | --- |
| `/item <item> [amount]` | `/i` | Give yourself the specified item. |
| `/give <target> <item> [amount]` | — | Give each selected player that amount. `/give Alex stone 128` gives Alex two stacks of stone. |
| `/itemdb [item]` | — | Resolve an item ID or inspect the held item's ID. |
| `/more` | — | Fill your held stack to its normal maximum. |
| `/hat` | `/head` | Swap your held item with your headgear. |
| `/repair` | `/fix` | Repair the held item. The server can disallow enchanted repairs. |
| `/itemname [name]` | `/iname`, `/itemrename`, `/irename` | Set a literal custom name using the remaining words. Omit it to clear the name. |
| `/itemlore add <text>` | `/lore`, `/ilore` | Append one literal line (maximum 32 lines). `/itemlore set <line> <text>` replaces an existing line numbered from 1. `/itemlore clear` removes all lines. |
| `/enchant <enchantment> [level]` | `/enchantment` | Apply a compatible enchantment by ID, e.g. `/enchant minecraft:sharpness 3`. Defaults to 1, up to its normal maximum. Use 0 to remove it. |
| `/exp` | `/xp` | Show your level. See the additional forms below. |
| `/clearinventory [target]` | `/ci`, `/clean`, `/clear`, `/clearinvent` | **Empty the inventory** of each selected player. |
| `/invsee <player>` | — | Open a read-only view of a visible player’s inventory on this backend. |
| `/unlimited [item]` | `/ul`, `/unl` | Toggle unlimited placement for an eligible block ID or your held block. Use plain blocks. `/unlimited list` shows active items and `/unlimited clear` removes them all. Selections clear on disconnect. |
| `/enderchest` | `/ec`, `/echest` | Open your ender chest. |
| `/workbench` | `/wb`, `/craft`, `/wbench` | Open a crafting table. |
| `/anvil` | — | Open an anvil for repair or renaming. |
| `/grindstone` | — | Open a grindstone for repair or disenchanting. |
| `/stonecutter` | — | Open a stonecutter. |
| `/cartographytable` | `/carttable` | Open a cartography table for maps. |
| `/smithingtable` | `/smithtable` | Open a smithing table. |
| `/loom` | — | Open a loom for banners. |
| `/wastebin` | `/disposal`, `/trash`, `/bin` | Open a disposal inventory. Items left inside are discarded. |

### Experience

`/xp` accepts the same forms. Use whole **levels**, from 0 to 10,000. Specify a target before the amount. Omit the target to affect yourself.

| Syntax | Effect |
| --- | --- |
| `/exp show [target]`, `/exp query [target]` | Inspect experience levels. |
| `/exp reset [target]` | Reset to zero. |
| `/exp set [target] <levels>` | Replace the current level, e.g. `/exp set Alex 30`. |
| `/exp give [target] <levels>`, `/exp add [target] <levels>` | Add levels, e.g. `/xp add 2`. |

### Power tools

- `/powertool [command]` or `/pt [command]` (`moonbase.command.powertool`) binds one command to the item type in your main hand. Hold a stick and run `/pt kittycannon` to fire a kitten whenever you left-click air or a block with any stick. The click replaces mining. The command runs as you with your current permissions and supports arguments, for example `/pt home base`.
  - Use `/pt l:` to see the binding, `/pt` to remove it or `/pt d:` to clear all your bindings. Binding another command replaces the previous one.
  - `/powertooltoggle` or `/ptt` (`moonbase.command.powertooltoggle`) pauses all your power tools so you can mine normally. Run it again to resume. Your choice survives reconnects and restarts. You can still view and edit bindings while paused.
  - Bindings are private to your player UUID and survive restarts. Moonbase stores them in `powertools.properties` on the standalone server or on Velocity, so they follow you between backends on that proxy. Install matching Moonbase builds on the proxy and backends.

The leading slash is optional. The command and its arguments can total up to 255 characters excluding that slash. A power tool cannot bind `/powertool` itself.

## Staff

Open **Staff** in the main menu, or use the commands below. Grant each permission separately. On a network, use the Velocity console or grant permissions on the proxy.

| Command | Permission | Effect |
| --- | --- | --- |
| `/moonbase doctor` | `moonbase.command.doctor` | Loaded configuration, data directory or MariaDB connectivity, integrations and backend links. The last line counts warnings. |
| `/moonbase network [page]` | `moonbase.command.network` | Each registered backend's platform, Minecraft and Moonbase versions, mod namespace count, settings and time since last contact. |
| `/moonbase debug <player>` | `moonbase.command.debug` | A visible online player's server, channel, private messages, vanish, AFK, teleport preferences and selected command permissions. Use their exact name. |
| `/moonbase reload` | `moonbase.command.reload` | Validate and apply configuration and message changes. Check the [restart requirements](configuration.md#applying-changes) before deploying. |
| `/sudo <player> <command>` | `moonbase.command.sudo` | Run a command with arguments as a visible player, e.g. `/sudo Alex rules`. Uses their permissions. Exempt players, nested sudo and `c:` chat are excluded. |
| `/vanish [on\|off]`, `/v [on\|off]` | `moonbase.command.vanish` | Hide yourself or reappear. See the limits below. |

**Settings pending** means the proxy has yet to see the backend acknowledge the current settings. Allow a few seconds after a reload. **No recent contact** means the last authenticated request was over 15 seconds ago. For a missing report, check the backend ID, proxy URL and shared secret, then compare the jars on both sides. Unlinked servers registered in Velocity appear as missing unless configured as **Limbo**. Standalone players with permission can check local storage and settings, inspect online players and confirm standalone mode.

Use a player for gameplay commands. The Velocity console can also run diagnostics, reload, broadcasts, forced channel changes with a target and global chat clearing. A server-scoped clear needs a connected player.

### Vanish and visibility

Other players see a leave when you vanish and a join when you reappear. With `moonbase.vanish.join` you start hidden without a join message. Staff with `moonbase.vanish.see` can still see you. On linked servers, arrivals stay hidden pending the proxy's decision. Ordinary players appear after five seconds if there is no answer. For an already vanished player Velocity retries once, then disconnects them if the same connection still cannot confirm vanish.

On [configured limbo servers](configuration.md#velocity-network) without Moonbase, vanish applies on the proxy only. The limbo server must isolate players itself. Velocity resumes confirmation when you leave limbo for a regular backend.

| Surface | What players without visibility can see |
| --- | --- |
| Lists and activity | You disappear from tab, locator bar, vanilla player lists and server count and sample. Mail and group management can still use offline records. Offline travel uses at most your last public position. |
| Chat and voice | Deliberate Minecraft messages still reach their usual audiences. Mutes and ignores apply. Discord excludes vanished senders. Vanishing leaves group voice. You can rejoin manually while hidden. |
| Deaths and advancements | A hidden victim produces no death announcement or death-screen reason. A hidden attacker's name and weapon are omitted even for staff and on death screens. Environmental causes are preserved where possible. Advancements go only to you, staff who can see you and the console. |
| Mobs and sleep | Mobs drop you as a target. On mod loaders they also stop watching, and hidden sleepers are excluded unless alone. On Paper and Purpur mobs can still look at you. You never hold up the night but can appear in the sleeping count. |
| World activity | Mining cracks and many sounds are hidden. Mod loaders also hide attack and level-up sounds and silent container openings, including lids, trapped chest activation and sculk vibrations from opening. Paper and Purpur can expose these cues. Block changes, redstone and spawned entities such as arrows or dropped items remain visible. |

## Discord

These commands require the [Velocity Discord bot](configuration.md#discord). Linking associates accounts only. Keep codes private.

| In Minecraft | Result |
| --- | --- |
| `/discord` | Check your link. Use the top-level command even if you found it through `/moonbase help discord`. |
| `/discord link` | Hover over **Link code** to read your code or click to copy it. It works once within five minutes. Stay online and visible on a backend linked to that Discord server. A new code replaces the old one. |
| `/discord notifications <on\|off>` | Opt into private Discord copies of whispers, friend presence alerts you receive in game and new mail notices. Off by default. Unlinking clears consent. |
| `/discord unlink` | Disconnect your account and cancel pending codes. |

In Discord, select the slash command and fill its named options. Replies are private. The Discord server's routes limit the backends shown. Administrators can restrict each command by Discord role.

| In Discord | Result |
| --- | --- |
| `/link code:<code>` | Enter the eight characters from Minecraft. For example, `K7MP-9XRT`, `k7mp9xrt` and `K7MP 9XRT` all work. After five failed attempts in a minute, wait up to a minute before retrying. Each account can have one link. |
| `/unlink` | Remove your own link. |
| `/list [server:<name>]` | Show visible player names and counts on all linked backends or one, e.g. `/list server:survival`. |
| `/seen [player:<name>]` | Show the current server or last public logout within this Discord server's routes. Omit the name for yourself. |
| `/whisper player:<name> message:<text>` | Send a private message as your linked Minecraft player to an online player. |
| `/mail player:<name> message:<text>` | Leave Minecraft mail as your linked player, including for offline recipients. |
| `/status` | Check reachability and visible counts by backend. |
| `/profile [player:<name>]` | Show a Minecraft player's public profile, availability and reported statistics. Omit the name to use your linked account. |
| `/playtime [player:<name>]` | Show total and per-server playtime for the given name or your linked account. |
