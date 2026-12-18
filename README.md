# Moonbase

Moonbase adds chat and server utilities to a Velocity network, or to a single server. It has a Velocity plugin and a server-side jar for each backend.

| Platform | Supported versions |
| --- | --- |
| Velocity | 4.3.2 or a compatible newer build |
| Paper and Purpur | 26.1.2 and later 26.x releases, using one jar |
| Fabric | One jar per minor version (26.1, 26.2, 26.3, 26.4), with matching Fabric API |
| Forge | One jar per minor version (26.1, 26.2, 26.3, 26.4) |
| NeoForge | One jar per minor version (26.1, 26.2, 26.3, 26.4) |

Each Fabric, Forge, and NeoForge jar also runs on its minor version's patch releases. Use the 26.4 jars for both 26.4 and **26.4.1**. The Forge jar accepts Forge 67 and 68. For 26.4.1 clients, use a compatible proxy such as Velocity 4.4.1. Upgrade Velocity and its backend jars together.

**Compatibility notes**

- Paper 26.1.1 (build 29) fails to create a world even without plugins, so use 26.1.2 or later.
- Forge 65.1.7 fails to start a dedicated server even without mods, so use 65.1.6 on 26.2.
- Proxy Compatible Forge 1.3.1 crashes on Forge 68.0.0 at startup. Remove it and configure Moonbase's built-in forwarding on 26.4.1.
- NeoForge 26.4.1.0-beta can disconnect vanilla clients during login with a network protocol error involving `vanilla_filter`. This also occurs without Moonbase.

### Latest release links

Each GitHub release also carries every jar without the version in its name. These links always download the newest jar from the latest release:

- `https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Velocity.jar`
- `https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Paper.jar`
- `https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Fabric-26.4.jar`, and likewise `Moonbase-Forge-26.N.jar` and `Moonbase-NeoForge-26.N.jar` for each minor version

## Velocity network

1. Put Moonbase, LuckPerms, and LibertyBans in Velocity's `plugins` directory. Put the matching Moonbase jar in each backend's `plugins` or `mods` directory.
2. Enable Velocity modern player forwarding, keep the backend listeners private, and set backend `online-mode=false`. Paper and Purpur use their native modern forwarding. Moonbase provides forwarding on Fabric, Forge and NeoForge. On Forge, Moonbase leaves forwarding to Proxy Compatible Forge if that mod is installed.
3. In Velocity's `plugins/moonbase/config.yml`, enable `backend-link.enabled`. Bind it to an address your backends can reach. The default loopback address works when everything runs on one host.
4. Set these environment variables:
   - `MOONBASE_LINK_SECRET`: the same random value, at least 32 bytes, on Velocity and every backend.
   - On each backend, `MOONBASE_PROXY_URL`: the link address, for example `http://127.0.0.1:25765`.
   - On each backend, `MOONBASE_BACKEND_ID`: that server's name in Velocity's `[servers]`.
   - On Fabric, Forge and NeoForge using Moonbase forwarding, `VELOCITY_FORWARDING_SECRET`: Velocity's modern forwarding secret.
5. Restart everything. Grant chat permissions in LuckPerms, such as `moonbase.channel.local.send`, `moonbase.channel.local.receive`, `moonbase.channel.global.send`, and `moonbase.channel.global.receive`.

Upgrade Velocity and all linked backends together. The configuration link now requires timestamped requests. Keep the system clocks within 10 seconds of one another.

Velocity sends settings and messages to the backends over the link, so configure Moonbase only on Velocity. Keep the link on a private network or put an HTTPS reverse proxy in front of it.

Permission rules can use any LuckPerms context. The `server` context is the backend the player is on, so `moonbase.channel.global.send false server=survival` applies on `survival`.

`/moonbase reload` applies changes to `config.yml` and `messages.yml` and sends them to the backends. Updates insert missing settings and messages beside their neighbours in the bundled templates. Existing keys keep their relative order, comments and custom values. `response-prefix`, at the top of `messages.yml`, goes before every command reply. Set it to an empty string to drop it. Chat and notification formats are in `config.yml`, under `formats` and each channel, and accept `<moonbase_prefix>`, plus LuckPerms' `<prefix>` and `<suffix>`. Earlier versions kept the prefix in `config.yml` as `formats.response-prefix`; Moonbase moves your value to `messages.yml` on the next start or reload.

Groups, invites, channel preferences, ignores, playtime, last-seen records, teleport preferences, and mail are stored in local files. Set `mariadb.enabled` to store them in MariaDB instead, which lets several proxies share them. RabbitMQ can carry chat between proxies. Give each proxy a unique `instance-id`. If another proxy already consumes its queue, Moonbase refuses to start even with `fallback-to-local` enabled.

### Optional integrations

- **TAB**: install [TAB](https://modrinth.com/plugin/tab-was-taken) on Velocity and enable `global-playerlist`. Vanished players stay hidden without TAB-Bridge. On Paper and Purpur, Moonbase also sets the standard `vanished` metadata for other plugins.
- **Plasmo Voice**: vanished players drop out of the voice player list and proximity voice of players who cannot see them, on Paper, Purpur, Fabric, and NeoForge backends. Vanishing disconnects you from Moonbase group voice. Unrelated Plasmo groups keep working while vanished. On Velocity, the groups addon's commands no longer accept vanished players as targets, but its invite search in the voice menu still lists them, because the proxy addon does not check visibility there.
- **PacketEvents**: install [PacketEvents](https://modrinth.com/plugin/packetevents/version/ilvasJzS) 2.15.0 or later on Velocity and set `chat.suppress-unsecured-chat-warning: true` to hide Minecraft's unsecured chat warning.

**Group voice.** Install [Plasmo Voice](https://modrinth.com/plugin/plasmo-voice) and [pv-addon-groups 2.0.0-beta.2](https://modrinth.com/plugin/pv-addon-groups/version/2LpCfVDd) together on a supported standalone server. For cross-server voice, install both on Velocity and only Plasmo Voice on each linked backend. Follow the [Plasmo Voice proxy setup](https://plasmovoice.com/docs/server/proxy/) for UDP ports and its separate forwarding secret. Players need the Plasmo Voice client mod and access to `/group` (`moonbase.command.group`). The older 1.x Groups add-on lacks the required API.

Each Moonbase group gets a voice channel automatically. Plasmo can remove an empty channel, and Moonbase recreates it on demand. The Plasmo browser shows generic room labels and participant counts. Use Moonbase's group commands to invite members and join voice. Native Plasmo invitations can still display a notification, but they grant no access. Voice spans the backends of one Velocity proxy. Separate proxies do not share audio, even with shared storage.

**AFK prefixes in TAB.** Install TAB on Velocity for a linked network, or on the standalone server. In TAB's `groups.yml`, add `%moonbase_afk%` before the existing prefix in each group that sets one. For example, this keeps LuckPerms ranks and adds a grey `[AFK]` only while away.

```yaml
_DEFAULT_:
  tabprefix: "%moonbase_afk%%luckperms-prefix%"
  tagprefix: "%moonbase_afk%%luckperms-prefix%"
```

Enable TAB's tablist name formatting and scoreboard teams. On Velocity, install [VelocityScoreboardAPI](https://github.com/NEZNAMY/VelocityScoreboardAPI/releases) for nametags and run `/btab reload`. On a standalone server, run `/tab reload`. Moonbase leaves LuckPerms groups and player metadata unchanged.

### Discord

Moonbase runs the Discord bridge on Velocity. In `config.yml`, group backend names from `velocity.toml` under `discord.routes`. Here, survival and lobby share the SMP webhook while creative uses its own. Two Discord channels can talk back to the SMP group, one in global chat and one in local chat.

```yaml
discord:
  webhook-enabled: true
  bot-enabled: true
  bot-token: 'REPLACE_ME'
  routes:
    smp:
      servers: [survival, lobby]
      webhook-url: 'https://discord.com/api/webhooks/523456789012345678/REPLACE_ME'
      channels: [global, local]
      joins: true
      leaves: true
      deaths: true
      advancements: true
      lifecycle: true
      status-channel: '723456789012345678'
      broadcasts: true
      server-broadcasts: true
      talkback:
        '223456789012345678': global
        '323456789012345678': local
    creative:
      servers: [creative]
      command-channels: ['523456789012345679']
      webhook-url: 'https://discord.com/api/webhooks/623456789012345678/REPLACE_ME'
      channels: [global]
      server-broadcasts: true
      talkback:
        '423456789012345678': global
```

**Minecraft to Discord.** Create a webhook in each destination Discord channel. Paste its URL into the route's `webhook-url`. Keep the file private and redact webhook URLs before sharing it. To store a URL outside YAML, replace that line with `webhook-env: MOONBASE_DISCORD_WEBHOOK_SMP` and set the named environment variable on Velocity. Omit both keys for an inbound-only route. Disable `webhook-enabled` if no routes send to Discord.

Only list public Moonbase channels in `channels` (defaults to `[global, local]`). Moonbase checks the sender's backend and chat channel and posts once to each matching webhook. Use a different webhook for each route. Anyone in the Discord channel can read forwarded local chat. Vanished senders, private messages, groups and mail are excluded from chat forwarding.

The webhook uses the Minecraft username and a head from [MCHeads](https://mc-heads.net/). By default global chat adds `[G]` before the name, as in `[G] thaddeuskkr`. Local chat uses the name alone. Discord fetches the image using the player's UUID. Offline-mode connections and UUIDs other than version 4 use the fallback image. Set `discord.avatar-url` (with `{uuid}`) and `discord.fallback-avatar-url` to use your own HTTPS image service. Delivery is best effort and long messages are shortened to 2,000 characters.

**Discord mentions.** By default, `discord.chat-allowed-mentions: [users]` allows individual Discord mentions such as `<@123456789012345678>` in Minecraft chat. Plain `@name` text is not resolved to a Discord account. Use `[]` to block all pings. Adding `everyone` enables both `@everyone` and `@here`. Adding `roles` enables role mentions. Broadcasts and join and leave notices always suppress pings.

To customize outgoing posts, edit these two lines under the Minecraft channel in `channels`, just below `discord-format`. Both templates accept `<name>`, `<server>`, `<channel>` (display name) and `<message>`. Use plain text for the username and Discord Markdown for the message. Moonbase shortens formatted usernames to 80 characters.

```yaml
  discord-username-format: '[<channel>] <name>'
  discord-message-format: '**<server>** <message>'
```

**Join and leave notifications.** Set `joins: true` and `leaves: true` independently on each webhook route. Both default to false. For join and leave notices alone, set `channels: []` and `deaths: false`, omit `talkback`, and leave broadcasts disabled.

A route announces a player entering or leaving its group of backends. Moving between lobby and survival in the SMP example stays quiet. Vanishing appears as leaving, and reappearing as joining. Actual joins, switches and disconnects while vanished stay hidden.

The webhook uses its own avatar. Customize these defaults under `discord` using `<name>` and `<server>` for the player's name and the backend they entered or left.

```yaml
  presence-username-format: 'Moonbase'
  join-message-format: '🟢 **<name>** joined <server>'
  leave-message-format: '🔴 **<name>** left <server>'
```

**Advancements and server availability.** Set `advancements: true` on a webhook route to forward public announcements from linked backends. Private, suppressed and vanished-player advancements stay off Discord. Update the proxy and backends together. The `discord.advancement-message-format` template accepts `<name>`, `<server>` and `<message>`.

Set `lifecycle: true` to announce when a backend becomes unreachable or comes back online. Velocity pings each configured backend about every 30 seconds. The first check establishes a baseline silently. Two consecutive failures mark a server unreachable. A successful ping marks it online. These notices report reachability from Velocity, so a brief restart can pass between checks and a network outage can look like a shutdown. Under `discord`, customize `online-message-format` and `offline-message-format` with `<server>`. Both features default to off, use `presence-username-format` and suppress pings.

**Death messages.** Webhook routes forward public player deaths from their backends by default, including existing routes that omit `deaths`. Set `deaths: false` to opt out on a route. For a death-only webhook, set `channels: []` and leave the other notifications disabled. Update Velocity and the linked backend jars together. The Discord bot is optional.

The webhook uses its own avatar and suppresses pings. Team-restricted and disabled death messages stay in Minecraft. Vanished victims produce no death notice. When a vanished attacker is involved, the message keeps the environmental cause where possible. For example, “Alex was doomed to fall by Steve” becomes “Alex fell from a high place”. A direct kill becomes “Alex died”. Under `discord`, customize the username and text with `<name>` (victim), `<server>` (backend) and `<message>` (the backend's death text).

```yaml
  death-username-format: 'Moonbase'
  death-message-format: '💀 <message>'
```

**Broadcasts.** Each webhook route has two independent switches, both off by default. For a broadcast-only webhook, set `channels: []` and `deaths: false`, and leave joins and leaves disabled.

- `broadcasts: true` forwards `/broadcast` from the console or a visible player, regardless of the sender's backend.
- `server-broadcasts: true` forwards `/serverbroadcast` and `/sbc` when at least one target belongs to the route. Each webhook gets one post listing only its own targets. With the example above, `/sbc survival,lobby,creative Restarting` posts **[survival, lobby]** Restarting to SMP and **[creative]** Restarting to creative.

Broadcasts use the webhook's avatar. Under `discord`, set `broadcast-username-format` for `/broadcast` and `server-broadcast-username-format` for `/serverbroadcast`. Both default to `Broadcast`. Use `News from <target_server>` to include the matching servers in the webhook name. The message templates are `broadcast-message-format` (default `<message>`) and `server-broadcast-message-format` (default `**[<target_server>]** <message>`). The templates also accept `<name>` and `<server>` for the sender and origin. For network-wide broadcasts, `<target_server>` is empty.

**Discord bot.** Create an application in the [Discord Developer Portal](https://discord.com/developers/applications), install it on each Discord server with the `bot` and `applications.commands` scopes, and paste its token into `discord.bot-token` in Velocity's `config.yml`. Enable Developer Mode in Discord to copy channel IDs. Grant the bot View Channel on the channels you configure. Keep the file private and redact the token before sharing it. Reload Moonbase after changing the token in YAML. If `bot-token` is blank or omitted, Moonbase uses `MOONBASE_DISCORD_BOT_TOKEN` instead. Restart Velocity after changing environment variables.

**Multiple Discord servers.** Use one bot token. Moonbase links each Discord server to the routes that name one of its channels in `talkback` or `command-channels`. Webhook URLs can point to any Discord server and do not grant command access. When upgrading, Moonbase removes `guild-id`. If you used `/list` without talkback, add a channel ID to `command-channels` on each route you want to list.

In the example above, a Discord server with the SMP talkback channels sees survival and lobby. If the creative command channel belongs to another Discord server, that server sees only creative. A command channel links the whole Discord server without forwarding its messages. Use Discord's integration settings to restrict where members can run commands.

Discord's `/list` replies privately with an embed showing the online total, player names and counts for the invoking Discord server's linked backends. It includes empty servers and excludes vanished players. Use `/list server:survival` to show one backend. Large lists show an overflow count or a hint to filter by server. On a multi-proxy network run the bot on one proxy per bot token.

**Persistent status.** Set `status-channel` on a route to the quoted ID of a Discord text channel. The bot posts one embed and edits it about every 30 seconds with availability and visible player counts for that route's servers. In the example, the embed covers survival and lobby only. To combine servers across webhook routes, add a separate route containing just `servers` and `status-channel`. Give each board a unique channel and grant the bot View Channel, Send Messages and Embed Links. A status channel alone grants no slash command or chat access.

The bot remembers its message ID across restarts and replaces a deleted message. Moving or removing a route stops updates to the old message. Delete it manually if desired. Check the timestamp if the proxy itself is offline.

**Private Discord commands** use the same linked backends as `/list`. Members can use a Minecraft name or omit it to use their linked account.

| Command | Result |
| --- | --- |
| `/status` | Backend availability and visible player counts |
| `/profile [player]` | Playtime across linked servers, current server and AFK status there, or last public logout there when available. Online profiles include current-backend statistics when reported. |
| `/playtime [player]` | Total and per-server playtime across linked servers |
| `/link code`, `/unlink` | Connect or disconnect your own Minecraft account |

**Linking accounts.** On the proxy running the bot, grant `moonbase.command.discord`. Run `/discord link` in Minecraft, click **Copy code** and paste the code into `/link` in Discord within five minutes. Stay online and visible on a backend linked to that Discord server. Keep the code private. A new code invalidates the previous one. Each account can have only one link. In Minecraft, use `/discord` to check your link or `/discord unlink` to disconnect and cancel pending codes. Linking does not change roles or permissions.

Back up the bot proxy's private `discord.properties` alongside player data. It stores completed Minecraft UUID to Discord ID links and status message IDs locally, including on networks using MariaDB. Codes are held only in memory. Ability to link depends on control of the in-game identity. Use authenticated Minecraft accounts.

**Slash command roles.** To restrict `/list`, set `command-roles` inside the existing `discord` section of `config.yml`. Copy role IDs with Discord Developer Mode enabled. Use the command name without the slash. The rule applies across Discord servers, so include allowed role IDs from each server.

```yaml
discord:
  command-roles:
    list: ['723456789012345678', '823456789012345678']
```

All members, including administrators, need at least one listed role. Moonbase checks roles when someone runs the command. The command can still appear in Discord, and denied users get a private reply. Commands omitted from the map have no Moonbase role restriction. Use `command-roles: {}` to remove all restrictions. Unknown command names, empty lists and malformed role IDs fail validation. Apply changes with `/moonbase reload`. These rules affect Discord slash commands only.

**Discord to Minecraft.** Enable **Message Content Intent** on the application's Bot page and grant the bot View Channel. Under `talkback`, map each Discord text channel ID to a Moonbase channel ID or alias. Each Discord channel can appear once, and can also host a webhook. Omit `talkback` to disable replies for that route.

Everyone who can post there can speak to the route's backends. Even a global destination stays within the route. Local chat reaches each listed backend separately. Players need the mapped channel's receive permission or the channel bypass. Bot, webhook and system messages are ignored. Each entry in `channels` has a `discord-format` directly below `format`. The channel selected by `talkback` controls the template. Use `<channel>` for its display name, `<name>` for the Discord username and `<message>` for the text. Custom channels default to showing their display name after the Discord tag. The defaults look like this in game.

```text
[Discord] G thaddeuskkr » Anyone online?
[Discord] alex » I'm at spawn
```

Use `/moonbase reload` after changing routes.

## Fabric settings

Moonbase reads FabricProxy-Lite's `config/FabricProxy-Lite.toml` and its `FABRIC_PROXY_*` environment variables, so you can switch from it without changes. Use only one forwarding mod on each server. The forwarding secret comes from the first of `VELOCITY_FORWARDING_SECRET`, `FABRIC_PROXY_SECRET`, `FABRIC_PROXY_SECRET_FILE`, or the TOML file.

| TOML setting | Environment override | Default | Behavior |
| --- | --- | --- | --- |
| `hackOnlineMode` | `FABRIC_PROXY_HACK_ONLINE_MODE` | `true` | Let Velocity authenticate players even if the backend has `online-mode=true` |
| `hackEarlySend` | `FABRIC_PROXY_HACK_EARLY_SEND` | `false` | Resolve the forwarded profile before other mods' login callbacks |
| `hackMessageChain` | `FABRIC_PROXY_HACK_MESSAGE_CHAIN` | `false` | Unsigned chat compatibility mode. Leave it off to keep chat signatures |
| `disconnectMessage` | `FABRIC_PROXY_DISCONNECT_MESSAGE` | `This server requires you to connect with Velocity.` | Shown to players who connect directly |

The Fabric jar includes [Vanilla Permissions](https://modrinth.com/mod/vanilla-permissions). Install a Fabric Permissions API provider such as LuckPerms on the backend to grant `minecraft.*` permissions for vanilla commands, selectors, and operator features.

## Commands

Open `/moonbase` for three rows of shortcuts grouped under **Chat & Social**, **Travel** and **Player**. Open **Profile** for statistics and AFK controls. On Velocity, **Discord** appears when the bot is enabled and you have linking permission. Players with staff controls or diagnostics also see **Staff**. On Velocity, the current linked backend decides which homes, warps and spawn shortcuts you can use. Use `/moonbase help` for the full command list.

The Groups and Mail buttons count pending invitations and unread letters. Hover over Groups, Channels or Homes to see your selection, current channel or up to four saved homes. Opening the menu leaves mail unread. Navigation and travel buttons run immediately. Actions such as deleting a home, removing a member or changing privacy fill in the chat box for review. Check your selected group before sending a management command from an older panel.

| Open | What you can do |
| --- | --- |
| `/channel` | Click an available channel or group to route ordinary chat there. |
| `/mail` | Page through letters, write mail, reply to the sender or prepare a deletion by unique letter ID. |
| `/homes [page]` | Travel to a home, set a new home, rename or delete a saved home. |
| `/warps [page]` | Browse permitted warps, teleport, inspect a warp or set a new one with permission. |
| `/playtimetop [server] [page]` | Page through rankings while keeping the server filter. |

Operators can customize the shared controls under `backend.dashboard-*` in `messages.yml`.

**Diagnostics**

Open **Staff** in the main menu, or use the commands below. Grant each permission separately. On a network, use the Velocity console or grant permissions on the proxy.

| Command | Permission | What it checks |
| --- | --- | --- |
| `/moonbase doctor` | `moonbase.command.doctor` | Loaded configuration, data directory or MariaDB connectivity, integrations and backend links. The last line counts warnings. |
| `/moonbase network [page]` | `moonbase.command.network` | Each registered backend's platform, Minecraft and Moonbase versions, mod namespace count, settings and time since last contact. |
| `/moonbase debug <player>` | `moonbase.command.debug` | A visible online player's server, channel, private messages, vanish, AFK, teleport preferences and selected command permissions. Use their exact name. |

**Settings pending** means the proxy has yet to see the backend acknowledge the current settings. Allow a few seconds after a reload. **No recent contact** means the last authenticated request was over 15 seconds ago. For a missing report, check the backend ID, proxy URL and shared secret, then compare the jars on both sides. Unlinked servers registered in Velocity also appear as missing. Standalone players with permission can check local storage and settings, inspect online players and confirm standalone mode.

**Settings and staff**

Open `/moonbase settings` from any linked backend or standalone server. A green **ON** or red **OFF** shows the current setting. Click it to change the setting and refresh the panel.

| Panel | Controls |
| --- | --- |
| `/moonbase settings` | Private messages, group invitations, teleport requests, automatic teleport acceptance, fullbright and a shortcut to change channels. |
| `/moonbase settings notifications` | Separately control mention highlights, mention sounds, joins, leaves, deaths and advancements. |
| `/moonbase settings trusted` | Manage players whose `/tpa` requests to visit you are accepted automatically. |
| `/moonbase settings groups` | Turn incoming chat off for one group. You stay a member and can still send messages. Renaming the group keeps the setting. |
| `/moonbase settings ignored` | Browse the players you ignore and unblock them even while they are offline. |
| `/moonbase staff` | Toggle social spy with `moonbase.command.socialspy` or vanish with `moonbase.command.vanish`. Access to any of the three diagnostic commands also opens this panel. Each control requires its own permission. |

Personal settings survive restarts and backend switches. Social spy and vanish keep their existing session and join rules. Standalone chat recognizes `@player` mentions. Velocity uses its configured mention prefix and formatting. Player choices cannot enable a feature the operator has disabled.

To start with some notifications off, set `utilities.preferences-off: [sounds, leaves]` in `config.yml`. Choices are `highlights`, `sounds`, `joins`, `leaves`, `deaths` and `advancements`. The default list is empty. Explicit player choices take priority over those defaults.

Upgrade Velocity and linked backends together for the menu and notification controls. MariaDB installations need permission to create the preferences table and add the trusted visitors column to the teleport preferences table. Menu and settings templates use `backend.menu-*` and `backend.settings-*` in `messages.yml`. Keep `<buttons>` in `menu-section` to display the available actions.

**Chat**
- Local and global channels, `/msg` and replies, groups (`/gc` for group chat), invites, `/ignore`, `/dmtoggle`, broadcasts, mentions, and item and coordinate links.
- Commands show their arguments and suggest values as you type. `/group`, `/mail`, `/itemlore`, and `/moonbase` show each subcommand with its own arguments, such as `/group invite <player>` and `/moonbase mail send <player> <message>`. `/group join` suggests the groups you can see, `/channel` and `/clearchat` suggest channels, and player arguments suggest only the players you can see.
- `/channel global *` switches every online player you can see, including yourself, to global chat. On Velocity this covers the whole network. Targeting a player requires `moonbase.command.channel.others` and a wildcard also requires `moonbase.command.channel.all`. You get one summary of updated and skipped players. `/channel group *` uses each player's selected group. A named group applies only to its members.
- On Velocity, typing the mention prefix (`@` by default) and pressing Tab in chat suggests the players you can see, such as `@Alex`. The message of `/msg`, `/r`, `/gc`, `/me`, a channel command, or a broadcast suggests them as you type. Clients older than 1.19.1 get the command suggestions only. Turning off `mentions.enabled` removes them.
- `/group join <name> <password>` allows five password checks per player per minute across private groups on each proxy or standalone server. Players with an invitation can still join.
- `/serverbroadcast <server[,server...]> <message>` (or `/sbc`) broadcasts only to the players on the listed servers, in the same format as `/broadcast`. It needs `moonbase.command.serverbroadcast` and works on a Velocity network only. The `formats.broadcast` template can show `<target_server>`, the server each player received it on; it is empty for `/broadcast`.
- `/socialspy` (or `/spy`) toggles social spy. Add `on` or `off` to set it. Private messages use the `formats.social-spy-direct` format, which shows sender and recipient without a server.
- `/clearchat <channel>` clears a channel on your server, or everywhere for a global channel. Players with `moonbase.bypass.chat_clear` keep their history, and `chat.clear-lines` sets how many lines it sends.
- `/mail send <player> <message>` leaves a letter for anyone who has played before. `/mail` or `/mail read [page]` shows your letters. `/mail clear` deletes them all, `/mail clear read` deletes the ones you've read, and `/mail clear <number>` deletes the current letter at that number. The **Delete** button fills in the letter's unique ID so an old button cannot delete a different letter after the list changes. In custom mail entry templates use `/mail clear <reference>` for the button and `<number>` for the label. Mail follows the private message rules, including mutes, `/ignore`, and `/dmtoggle`.

**Chat groups**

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
| `/group switch <name>` | Selects the group for management commands and `/gc`. Ordinary chat follows if you were chatting in a group. Local and global chat stay as they were. |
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

Joining or selecting a chat group never connects you to voice. Use the voice buttons in `/group` or the commands above. Leaving the group, being kicked or banned, disbanding, vanishing or disconnecting ends voice access. After reconnecting or leaving vanish, join voice again explicitly. With MariaDB, each proxy rechecks occupied channels every five seconds for membership changes made elsewhere.

Invitations last 24 hours by default. Set `utilities.group-invite-minutes` in `config.yml` to 1–525600 minutes. Changes apply to new invitations.

**Password safety** — On standalone Paper and Purpur, use `/group create <name> ?`, `/group join <name> ?` or `/group password` to enter the password in a dialog. The dialog displays the characters while you type. It closes on Escape and expires after two minutes. The group list and settings use this dialog automatically. Moonbase saves only a hash. Typing a password directly in a command still exposes it to command history and potentially server logs. Use unique group passwords or invite-only groups on other platforms.

Losing the selected group clears the selection. Use `/group switch <name>` to choose another. If ordinary chat was going to the removed group, it returns to the default channel.

When upgrading, back up your social data and stop all proxies sharing the same database before starting the new version. Moonbase upgrades existing memberships automatically. The first MariaDB startup needs permission to create the group bans and daily playtime tables and alter the groups, group members and player settings tables. Upgrade all proxies and linked backends together for group homes.

**Teleports**
- `/tpa`, `/tpahere`, `/tpaall`, `/tpaccept`, `/tpdeny`, and `/tpacancel` send and answer requests. `/tpauto` toggles auto-accept and `/tptoggle` blocks requests. Add `on` or `off` to set either. Both are remembered.
  Both players must be able to see each other when sending, accepting and completing a teleport request. With no name, `/tpaccept` and `/tpdeny` answer the newest pending request.
- Leave `/tpauto off` and use `/moonbase settings trusted add <player>` to automatically accept visits from up to 100 people. Use a visible online player's full name. Manage the list in **Settings → Trusted visitors** and remove players even while they're offline. Trust follows their UUID. They still need your consent for `/tpahere` and `/tpaall`. Turning on `/tpauto` accepts all requests from everyone. Turning off `/tptoggle` blocks even trusted visitors. Managing automatic visits uses `moonbase.command.tpauto`.
- Staff commands: `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere` (which ignore `/tptoggle`), `/tpoffline`, and `/tppos <x> <y> <z> [yaw] [pitch] [world]`. These work across servers.
- `/back` returns to where you were before a teleport, including one to another server.
- `/home`, `/sethome`, `/delhome`, `/renamehome`, `/warp`, `/warpinfo`, `/spawn`, `/bed`, `/world`, `/top`, `/bottom`, and `/jump`. Homes, warps, and spawn belong to each server. A saved home named `bed` takes priority over the `/home bed` shortcut. Use `/bed` to go to your actual bed.
- `/sharehome <home> <player>` grants access to one home. Specify a visible online player on the same backend by their full name. Access follows the player's UUID and the home through renames and location changes. Deleting the home clears its grants.
- `/sharehome` lists outgoing grants. `/unsharehome <home> <player>` revokes one even when the guest is offline. Use the list's Revoke action after a name change.
- `/sharedhomes` lists incoming shares. Click one or use `/sharedhome <owner> <home>` to visit even when the owner is offline. Both lists are also available from `/homes`.
- Accepted requests, personal, shared and group homes, and `/warp` check where the player will land. If the spot is in blocks, lava, fire, or a portal, outside the world border, or over a fall of more than three blocks, the player lands at the nearest safe spot or the teleport is refused. Creative and spectator players skip the check. Staff teleports go exactly where they are told.

**Activity**
- `/afk [on|off]` toggles your away status or sets it explicitly. You can also use the button on your own profile. After five minutes of inactivity, Moonbase marks you AFK automatically. Moving, interacting, chatting, running another command, switching servers or reconnecting clears it. AFK time still counts toward playtime. Players who can see you see the AFK indicator in `/list` and `/profile`.
- `/profile [player]` opens a player card. Click names in chat, group rosters, `/list` or playtime rankings to open it. Actions include messages, teleport requests, mail and ignoring. Online profiles show the current server's vanilla counters for player kills, mob kills, deaths, distance on foot and jumps. Linked servers update these every three seconds. Offline cards show the last public session. Viewing another player's time requires `moonbase.command.playtime.others`.
- `/playtime [player] [server]` shows lifetime and per-server totals, plus today, this week and this month. Calendar periods use UTC and weeks begin on Monday. Period tracking begins on upgrade. Existing lifetime totals are preserved.
- `/playtimetop [server] [page]` (or `/ptop`) ranks players and shows your own rank. Use `-today`, `-week` or `-month` in place of the server for network-wide rankings, for example `/ptop -week 2`. Public rankings freeze at a vanished player's last public session. Moonbase keeps the most recent 31 UTC days for these windows and lifetime totals for each server.
- `/list` groups visible players by server on Velocity, with a network total and a count for each server. Standalone servers show one list.
- `/seen <player>` shows whether a player is online, or their last server and logout time. Offline replies show both a relative time such as “3 days ago” and the exact time in the configured zone. Custom activity and profile replies can use `<relative>`, `<time>`, `<timezone>` and `<date>` (ISO 8601 with offset). Mail entries support `<date>` and `<timezone>`. Replace any hardcoded `UTC` in custom replies with `<timezone>`. For players who cannot see a vanished player, `/seen` and `/whois` show the time they vanished as their last logout. Joining already vanished preserves the previous public logout.

**Utilities**
- `/help` lists the commands most players need, such as `/msg`, `/r`, `/tpa`, `/home`, and `/spawn`. Click a command to run it or fill it in. Edit the list with `backend.help` in `messages.yml`, one chat line per line. The first line gets the response prefix.
- `/ping`, `/whois`, `/getpos`, `/near`, `/compass`, `/depth`, `/serverinfo`, `/motd`, `/rules`, `/fly`, `/god`, `/speed`, `/walkspeed`, `/flyspeed`, `/heal`, `/feed`, `/rest`, `/repair`, `/extinguish`, `/lightning`, `/kittycannon`, `/gamemode`, `/time`, `/weather`, `/item`, `/give`, `/itemdb`, `/itemname`, `/itemlore`, `/exp`, `/enchant`, `/more`, `/hat`, `/clearinventory`, workstations, `/invsee` (read-only), `/unlimited`, and `/suicide`.
- `/fullbright [on|off]` toggles Night Vision for you. You can also click **Fullbright** in `/moonbase settings`. It starts off and stays set across reconnects, restarts and linked server switches. Grant `moonbase.command.fullbright` where players may use it. On servers where you lack permission, Moonbase keeps your choice but leaves the effect off. Fullbright adds no particles or status icon. Any Night Vision potion keeps counting down normally.
- `/vanish [on|off]` hides you across the network; without an argument it toggles, and asking for the state you are already in changes nothing. Other players see your leave message when you vanish and your join message when you reappear. `moonbase.vanish.see` lets staff see vanished players. Advancements you earn while vanished go only to you, to staff who can see you, and to the console. Your death is never announced while vanished, and your death screen shows no reason. If you kill another player while vanished, their death message omits your name and weapon, including on their death screen and for staff. Environmental causes such as falls and drowning are preserved. Players with `moonbase.vanish.join` join vanished, without a join message; grant it without a server context on Velocity, because it is checked before the player reaches a server. On Fabric, Forge, and NeoForge, both permissions need LuckPerms. Operators don't get either one by default.
- Messages you deliberately send to Minecraft chat while vanished still reach the usual channel or group. Ignores and mutes still apply. Vanished players stay out of Discord chat relays.
- If you cannot see a vanished player, you can still use commands that work for offline players, including mail, group invitations and group management. With offline teleport permission, `/tp` and `/tpoffline` use their last public position. A hidden login keeps the previous public logout. If Moonbase has no public position, the teleport is unavailable.
- A vanished player is also left out of other players' locator bar, vanilla `/list` and `/minecraft:list`, and the server list's player count and sample, on every backend and on Velocity. Mobs don't target vanished players, and drop them as a target when they vanish. On Fabric, Forge, and NeoForge, mobs also stop watching them, and the sleeping-player count leaves them out; a vanished player sleeping alone still counts, so they can skip the night. Paper has no API for those two: there, mobs may still look at a vanished player, and a vanished player never holds up the night but is included in the "players sleeping" count while someone sleeps. Players who can't see you also don't hear the sounds you make or see the cracks while you mine, on every backend. On Fabric, Forge, and NeoForge this also covers attacks, the level-up sound, and anything else that happens on your tick or in reply to your actions, and chests, barrels, ender chests, and shulker boxes open without a sound or moving lid, which also keeps trapped chests and sculk sensors quiet. On Paper, attack and level-up sounds and container lids can still give you away. Blocks you change, redstone you trigger, and entities you create, such as arrows and dropped items, stay visible.
- On a linked network, a player who arrives on a server stays hidden from the players there until Velocity confirms whether they are vanished, which normally takes a few milliseconds. If the link fails, ordinary players stay connected and appear after five seconds. Velocity retries once for an **already vanished** player, then disconnects them if the same backend still cannot confirm vanish. Having permission to vanish alone never triggers this disconnect. Upgrade Velocity and linked backends together.
- `/lightning [player]` (or `/smite`, `/shock`, `/strike`, `/thor`) without arguments strikes the block you are looking at up to 128 blocks away and can start fires. With a target, only the selected players take lightning damage. The strike starts no fires.
- `/kittycannon` (`moonbase.command.kittycannon`) launches a kitten in the direction you face. After one second it disappears with a flash and a boom. The burst deals no damage, starts no fires and breaks no blocks.
- `/powertool [command]` or `/pt [command]` (`moonbase.command.powertool`) binds one command to the item type in your main hand. Hold a stick and run `/pt kittycannon` to fire a kitten whenever you left-click air or a block with any stick. The click replaces mining. The command runs as you with your current permissions and supports arguments, for example `/pt home base`.
  - Use `/pt l:` to see the binding, `/pt` to remove it or `/pt d:` to clear all your bindings. Binding another command replaces the previous one.
  - `/powertooltoggle` or `/ptt` (`moonbase.command.powertooltoggle`) pauses all your power tools so you can mine normally. Run it again to resume. Your choice survives reconnects and restarts. You can still view and edit bindings while paused.
  - Bindings are private to your player UUID and survive restarts. Moonbase stores them in `powertools.properties` on the standalone server or on Velocity, so they follow you between backends on that proxy. Install matching Moonbase builds on the proxy and backends.
- `/sudo` runs a command as another player, as if they typed it. On a linked network, Velocity's commands (such as `/msg` and `/socialspy`) run on the proxy and the rest run on the player's server. Players with `moonbase.sudo.exempt` can't be targeted.
- Short aliases include `/gm`, `/gmc`, `/gms`, `/gma`, `/gmsp`, `/gmt` (toggle survival and creative), `/v`, `/xp`, `/i`, `/ci`, `/fix`, `/trash` and `/bin` (the wastebin), `/s`, `/otp`, `/m`, `/sun`, and `/rain`.

LibertyBans handles bans and mutes. Moonbase applies its mutes to chat.

### Targets

Many commands take a target after their own arguments, such as `/heal Steve`, `/gamemode creative St`, `/fly *`, or `/give * diamond 5`. A target is a name, a name prefix that matches one visible player, `@s` or `@p` for yourself, or `*` for everyone online. When you target several players, you get one summary reply, such as "Healed 3 players." The `target-count` key in `messages.yml` words the count. These commands take targets: `gamemode`, `heal`, `feed`, `rest`, `extinguish`, `lightning`, `fly`, `god`, `clearinventory`, `speed`, `walkspeed`, `flyspeed`, `exp`, and `give`.

### Permissions

- Commands use `moonbase.command.<command>`. Targeting another player also needs `moonbase.command.<command>.others`, and `*` also needs `moonbase.command.<command>.all`.
- `moonbase.command.playtime.others` lets a player check someone else's playtime. `moonbase.command.ping.others` lets `/ping <player>` show another player's latency. `moonbase.command.tp.others` lets them move one player to another. `moonbase.command.back.death` lets `/back` return to where they died.
- Every command also has a `/moonbase:<command>` name, such as `/moonbase:tp`, for when another plugin uses the short name.

### Vanilla commands

Moonbase replaces `gamemode`, `give`, `time`, `weather`, `clear`, `xp`, `enchant`, `tp`, `teleport`, `list`, and `help` for players. Each server still has vanilla's version at `/minecraft:<command>`, and Paper keeps its own help at `/bukkit:help`. The console, command blocks, data packs, and players without the Moonbase permission get vanilla's version too. Choose which commands to replace with `utilities.vanilla-overrides` in `config.yml`. On Velocity, use `utilities.server-vanilla-overrides` for individual servers, such as `creative: [gamemode]` or `minigames: []`. An unchanged earlier default list gains `help` on upgrade; a list you edited keeps its names. `/moonbase:<command>` always runs Moonbase's version.

### Disabling and hiding any command

The `command-restrictions` section of `config.yml` applies to every command, whether it comes from a plugin, a mod, vanilla, or Moonbase. `utilities.disabled-commands` only switches off Moonbase's own commands.

| Setting | Behavior | Allow it for a player with |
| --- | --- | --- |
| `disabled` | Commands players cannot use or see, such as `[help, "?", "//br"]` | `moonbase.allow.command.<name>`, such as `moonbase.allow.command.help` or `moonbase.allow.command./br` |
| `disabled-plugins` | Every command of a plugin or mod, such as `[worldedit]` | `moonbase.allow.plugin.<id>`, such as `moonbase.allow.plugin.worldedit` |
| `hidden` | Commands left out of the command list and suggestions. Players can still run them | `moonbase.bypass.hidden_commands` shows them |

- Write commands as players type them; the slash is optional, so WorldEdit's `//br` is `"//br"` and `/br` is `br`. `help` also covers `minecraft:help` and `bukkit:help`, while `minecraft:help` covers only itself.
- A disabled command gets vanilla's unknown-command reply and disappears from tab completion. When a command is both disabled and in a disabled plugin, the player needs both permissions.
- `disabled-plugins` takes the mod ID on Fabric, Forge, and NeoForge, the plugin name on Paper, the plugin ID for commands Velocity registers, and `minecraft` for vanilla. A command's namespace, such as `worldedit` in `/worldedit://br`, also counts.
- Each server applies the rules to its own commands, and Velocity to the commands it registers. Permissions are checked where the command runs: operators on a server hold the allow permissions unless a permissions plugin denies them, and Velocity's own commands check LuckPerms on Velocity. So `disabled-plugins: [worldedit]` stops every non-op player from using WorldEdit without any permission setup.
- Servers without Moonbase are not covered. The console, command blocks, and data-pack functions are never restricted.

### Command aliases

`command-aliases` in `config.yml` adds your own commands that run another command as the player who uses them:

```yaml
command-aliases:
  devmail:
    usage: '<message...>'
    run: 'mail send tkkr <message>'
  visit:
    usage: '<player> [home=home]'
    run: 'home <player>:<home>'
    permission: group.staff
  hub: 'server lobby'
```

- `run` is the command. It runs as if the player typed it, with their permissions, so it can be a Moonbase command, another Velocity plugin's, or one on the player's server. `command-restrictions` still apply to it.
- `usage` declares the arguments: `<name>` is required, `[name]` is optional, `[name=value]` is optional with a default, and `...` reads the rest of the line, as in `<message...>`. Optional arguments come after required ones, and only the last argument can use `...`. `run` names each argument as `<name>`; other text in angle brackets, such as MiniMessage tags, stays as written. A missing optional argument without a default is left out.
- Without `usage`, whatever the player types after the alias goes on the end of `run`, so `/hub` runs `/server lobby`. The short form `name: 'command'` is the same as a mapping with only `run`.
- `permission` is needed to see and use the alias. Without it, everyone can.
- An alias can't use the name of a Moonbase command or chat channel, or run another alias. It also has a `/moonbase:<name>` name. A player who leaves out a required argument sees the usage line from the `alias-usage` key in the `backend` section of `messages.yml`.
- A command run on a backend arrives unsigned, so an alias can't run a vanilla command that needs signed chat, such as `/say`, on a server that enforces secure profiles.

On standalone servers, `/moonbase reload` updates existing aliases. Restart the server to add or remove an alias. On Fabric, Forge, and NeoForge, an alias whose name another command already has is only available as `/moonbase:<name>`.

### Messages

Command replies come from the `backend` section of `messages.yml`, which has success and failure keys for each command. A reply to a player someone else targeted uses the `-received` key, such as `gamemode-complete-received`. Templates use MiniMessage. Placeholders include `<coords>` and `<world>` in teleport arrivals, `<new>` in setting changes, and `<old>` in `itemname-cleared`.

Commands in replies are clickable. A complete command, such as `/tpaccept Alice` or the next page, runs when clicked. A command that needs more input, such as `/msg` in a usage line, fills the chat box instead. Your own templates can use `<click:run_command:"/tpaccept <player>">` and `<click:suggest_command:"/msg ">`. Placeholders inside the quotes are filled in. When Moonbase changes a default message, it updates your `messages.yml` unless you edited that message.

## Utility settings

Edit the `utilities` section of `config.yml` on Velocity for a linked network or on the server itself for standalone use. Dots below indicate nested keys.

| Setting | Default | Behavior |
| --- | --- | --- |
| `disabled-commands` | none | Moonbase utility commands players cannot use or see. Naming a command also disables its aliases and its `/moonbase:` name. To disable any other command, see [Disabling and hiding any command](#disabling-and-hiding-any-command) |
| `teleport.request-timeout-seconds` | `60` | How long a teleport request waits for an answer |
| `teleport.request-cooldown-seconds` | `5` | Wait between `/tpa`, `/tpahere`, and `/tpaall` requests. `/tpaall` counts once. Set to `0` to disable or grant `moonbase.bypass.tpa_cooldown` to bypass it |
| `teleport.delay-seconds` | `0` | Warmup before `/home`, `/warp`, `/spawn`, `/bed`, `/back`, and accepted teleport requests move a player |
| `teleport.cancel-on-move` | `true` | Cancel the warmup when the player walks away. Jumping in place and looking around are allowed |
| `teleport.cooldown-seconds` | `0` | Wait between those teleports |
| `teleport.back-on-death` | `true` | Let `/back` return to a death location for players with `moonbase.command.back.death` |
| `teleport.safe-landing` | `true` | Check where accepted teleport requests, `/home`, and `/warp` land, and move players away from unsafe spots |
| `teleport.safe-landing-radius` | `3` | How far, in blocks from 0 to 16, to look for a safe spot. `0` only accepts the destination itself |
| `group-home-limit` | `2` | Homes per group on each backend, from 0 to 100. Zero disables group homes. Lowering the limit keeps existing locations. |
| `homes.default-limit` | `3` | Homes each player can set |
| `homes.limits` | none | Named tiers, such as `vip: 5`. Grant `moonbase.homes.<tier>` for a tier's limit. |
| `homes.bed-or-spawn-fallback` | `true` | With no homes, `/home` goes to the player's bed, then spawn. Set `false` to report that they have no homes |
| `warps.per-warp-permissions` | `false` | Require `moonbase.warps.<name>` to use, list, or inspect each warp |
| `near-radius` | `200` | How far `/near` looks for players, in blocks |
| `max-walk-speed`, `max-fly-speed` | `10` | Highest speed, from 1 to 10, that `/speed`, `/walkspeed`, and `/flyspeed` accept |
| `max-item-amount` | `64` | Most items `/item` and `/give` hand out at once, up to 2304 |
| `item-blacklist` | none | Item IDs, such as `bedrock`, that `/item` and `/give` refuse |
| `repair-enchanted` | `true` | Let `/repair` fix enchanted items |
| `motd`, `rules` | a welcome line, none | MiniMessage lines for `/motd` and `/rules`. `<name>` is the player's name |
| `motd-on-join` | `false` | Show the motd when a player joins the network or a standalone server |
| `timezone` | `UTC` | Display zone for activity and mail. Use a zone ID such as `Asia/Singapore` or `America/New_York`. Daylight saving changes apply automatically. Playtime periods stay on UTC. |
| `afk-seconds` | `300` | Seconds of inactivity before automatic AFK, from 0 to 86400. Zero keeps manual `/afk` only. Add `afk` to `disabled-commands` to disable both. |
| `playtime-top-page-size` | `10` | Players on each `/playtimetop` page, from 1 to 50 |
| `mail.max-messages` | `50` | Letters one mailbox holds, from 1 to 500 |
| `mail.max-per-sender` | `10` | Letters one mailbox holds from a single sender |
| `mail.expiry-days` | `30` | Delete letters this many days after they were sent. `0` keeps them until they are cleared |
| `mail.send-cooldown-seconds` | `5` | Wait between letters from one player |

A player gets the highest home limit they qualify for, and `moonbase.homes.unlimited` removes the limit. Staff who set another player's home with `/sethome <player>:<name>` are not limited. `moonbase.bypass.teleport_delay`, `moonbase.bypass.teleport_cooldown`, `moonbase.bypass.item_blacklist`, and `moonbase.bypass.mail_cooldown` skip the warmup, the cooldown, the item blacklist, and the mail cooldown. The warmup and cooldown apply only when players move themselves, not when staff move them with `/tp`, `/spawn <player>`, or `/warp <warp> <player>`. The player's current server runs the warmup and keeps the cooldown, so it carries over a cross-server `/tpa` or `/back` but not a manual server switch.

## Teleports between servers

These rules cover every teleport that moves a player to another server: `/tpa`, `/tpahere`, `/tpaall`, `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere`, `/tpoffline`, and `/back` across servers. Teleports within one server are not affected. Configure them in `utilities.teleport.cross-server` in Velocity's `config.yml`. Standalone servers have no other servers to reach, so they have no such settings.

| Setting | Default | Behavior |
| --- | --- | --- |
| `enabled` | `true` | Allow teleports between servers at all |
| `no-outgoing` | none | Servers players cannot teleport out of |
| `no-incoming` | none | Servers that refuse players teleporting in from another server |
| `groups` | none | Named groups of servers, such as `survival: [survival, survival-nether]`. A grouped server only exchanges players with its own group, and servers in no group only with each other |
| `check-compatibility` | `true` | Refuse teleports to servers the player's client may not be able to join |

Players with `moonbase.bypass.cross_server` skip `enabled`, `no-outgoing`, `no-incoming`, and `groups` for teleports they start. For `/tpa`, that's the player who sent the request. Nobody skips the compatibility check.

The compatibility check stops a teleport that would drop the player to the title screen. That happens when the destination needs mods the player's current server doesn't have, or runs a game version their client can't join (ViaVersion counts). Both servers need a compatibility report and an authenticated configuration contact within the last 15 seconds.

Every check happens before the player moves. A `/tpa` that can't complete isn't sent, and an accepted request is checked again. If the destination still rejects the player, they stay on, or return to, the server they came from and see the reason. The `cross-server-*`, `teleport-connect-failed`, and `teleport-kicked` keys in the `backend` section of `messages.yml` set these messages.

## Standalone servers

Leave out the link environment variables to run Moonbase on one server. Paper and Purpur use `plugins/Moonbase/`. Fabric, Forge and NeoForge use `config/moonbase/`.

- `config.yml` contains `utilities`, `command-restrictions`, `command-aliases` and `announcements`. The keys match Velocity's, with network-only settings omitted.
- `messages.yml` contains `response-prefix` and the `backend` replies. Edit `backend.standalone-chat` for the public chat format.
- Run `/moonbase reload` to apply edits. Invalid settings leave the running configuration in place.

On upgrade, Moonbase imports the old `config.properties` into missing YAML files and keeps the original as `config.properties.bak`, adding a number if needed. An existing YAML file takes precedence for its contents. Old `message.<key>` overrides become `backend.<key>` in `messages.yml`. Player data stays in place. Linked servers continue to receive configuration from Velocity.

## Source reuse

Moonbase is GPL-3.0-or-later. See [LICENSE](LICENSE).

- tkChat supplies the shared chat model, delivery, formatting, and storage. [tkChat](https://github.com/thaddeuskkr/tkChat)
- FabricProxy-Lite supplies the modern forwarding implementation pattern. [FabricProxy-Lite](https://github.com/OKTW-Network/FabricProxy-Lite)
- Vanilla Permissions supplies the Fabric permissions implementation. [Vanilla Permissions](https://github.com/DrexHD/VanillaPermissions)
- [SignedVelocity](https://github.com/4drian3d/SignedVelocity) supplies the approach for forwarding signed-input decisions while processing the original packet on the backend.
- Some default utility replies adapt wording from the GPL-3.0 `messages.properties` of [EssentialsX](https://github.com/EssentialsX/Essentials).

### Third-party MIT notices

```text
MIT License

tkChat
Copyright (c) 2026 tkkr

FabricProxy-Lite
Copyright (c) 2021 OKTW Network

Vanilla Permissions
Copyright (c) 2022 Drex

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
