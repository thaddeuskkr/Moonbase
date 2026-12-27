# Configuring Moonbase

[Installation](../README.md) · [Commands](commands.md) · [Permissions](permissions.md)

Use the generated files as your starting point. The bundled [config.yml](../velocity/src/main/resources/config.yml) contains the full Velocity defaults. [messages.yml](../velocity/src/main/resources/messages.yml) supplies command replies and the shared prefix. This guide uses dotted paths for nested keys. In YAML, indent with spaces and edit the existing section instead of creating a duplicate key. Examples show individual sections to merge.

[Standalone](#standalone-servers) · [Velocity](#velocity-network) · [Reload](#applying-changes) · [Utilities](#utility-settings) · [Player menu](#player-settings-menu) · [Travel](#teleports-between-servers) · [Command controls](#vanilla-commands) · [Live alerts](#live-alerts) · [Announcements](#announcements) · [Chat](#chat) · [Messages](#messages) · [Storage](#storage-and-multiple-proxies) · [Integrations](#optional-integrations) · [Discord](#discord) · [Troubleshooting](#troubleshooting)

| Deployment | Where to edit | Required changes |
| --- | --- | --- |
| Standalone Paper or Purpur | `plugins/Moonbase/` | None for defaults. Leave link variables unset. |
| Standalone Fabric, Forge or NeoForge | `config/moonbase/` | None for defaults. Leave link and forwarding secrets unset. |
| Velocity network | `plugins/moonbase/` on Velocity | Configure forwarding, enable the link, supply environment variables and grant chat permissions. |
| Linked backend | Its launch environment and platform forwarding settings | Set its own ID and proxy address plus shared secrets. Velocity distributes Moonbase settings and messages. |

## Standalone servers

Leave out the link environment variables to run Moonbase on one server. Paper and Purpur use `plugins/Moonbase/`. Fabric, Forge and NeoForge use `config/moonbase/`.

- `config.yml` contains `utilities`, `command-restrictions`, `command-aliases` and `announcements`. The keys match Velocity's, with network-only settings omitted.
- `messages.yml` contains `response-prefix` and the `backend` replies. Edit `backend.standalone-chat` for the public chat format.
- Run `/moonbase reload` to apply edits. Invalid settings leave the running configuration in place.

On upgrade, Moonbase imports the old `config.properties` into missing YAML files and keeps the original as `config.properties.bak`, adding a number if needed. An existing YAML file takes precedence for its contents. Old `message.<key>` overrides become `backend.<key>` in `messages.yml`. Player data stays in place. Linked servers continue to receive configuration from Velocity.

Only the four sections above are local. `utilities.server-vanilla-overrides`, `utilities.teleport.cross-server` and per-announcement `servers` are network settings. Standalone has fixed local, global and group chat. Use the `backend.standalone-*` templates and the [standalone permission defaults](permissions.md#defaults).

## Velocity network

1. Put Moonbase, LuckPerms, and LibertyBans in Velocity's `plugins` directory. Put the matching Moonbase jar in each backend's `plugins` or `mods` directory.
2. Enable Velocity modern player forwarding, keep the backend listeners private, and set backend `online-mode=false`. Paper and Purpur use their native modern forwarding. Moonbase provides forwarding on Fabric, Forge and NeoForge. On Forge, Moonbase leaves forwarding to Proxy Compatible Forge if that mod is installed.
3. In Velocity's `plugins/moonbase/config.yml`, enable `backend-link.enabled`. Bind it to an address your backends can reach. Use loopback only when the proxy and backends share a network namespace.
4. Set the environment for each process as shown below. Use different values for the link secret and the forwarding secret. Restart the proxy and servers.
5. Apply the [starter grants](permissions.md#starter-roles) on Velocity. Check `/moonbase doctor` and `/moonbase network` there. Test local and global chat as an ordinary player and check a home on each backend.

```yaml
instance-id: velocity-1
default-channel: local
backend-link:
  enabled: true
  bind-host: 127.0.0.1
  port: 25765
```

| Key | What to set |
| --- | --- |
| `instance-id` | Nonblank identifier, default `velocity-1`. Make it unique for each proxy sharing RabbitMQ. |
| `default-channel` | Existing channel ID or alias for new players and fallback routing. Defaults to `local`. Grant its send and receive permissions. |
| `backend-link.enabled` | Defaults to `false`. Set `true` for linked operation, including network teleports and vanish. |
| `backend-link.bind-host` | Address on the proxy host. Default `127.0.0.1` works in the same network namespace. For separate hosts or containers use a reachable private address and limit access to the backends. |
| `backend-link.port` | TCP port 1–65535, default 25765. This is the configuration service, separate from the Minecraft listener. |
| `backend-link.limbo-servers` | Defaults to `[]`. List isolated servers without Moonbase by their names in `velocity.toml`, for example `[limbo, queue]`. Matching ignores case. Changes apply with `/moonbase reload`. |

**Limbo and queues.** Only list servers that isolate players themselves. Velocity preserves vanish there without waiting for confirmation. Moonbase cannot hide players from one another inside an unlinked server. The next regular backend must confirm vanish. If a listed server authenticates with the backend link, Velocity treats it as a regular backend for the rest of the proxy run, even if it stops polling.

| Environment variable | Process | Value |
| --- | --- | --- |
| `MOONBASE_LINK_SECRET` | Proxy and every linked backend | Same private random value, at least 32 bytes. |
| `MOONBASE_PROXY_URL` | Each backend | HTTP or HTTPS origin, e.g. `http://127.0.0.1:25765`. No credentials, path, query or fragment. Setting this selects linked mode. |
| `MOONBASE_BACKEND_ID` | Each backend | That backend's exact name in Velocity's `[servers]`, 1–64 letters, digits, dots, underscores or hyphens. |
| `VELOCITY_FORWARDING_SECRET` | Modded backends using Moonbase forwarding | Match Velocity's modern forwarding secret. Paper and Purpur use their own forwarding configuration. |

Upgrade Velocity and all linked backends together. The configuration link now requires timestamped requests. Keep the system clocks within 10 seconds of one another.

Velocity sends settings and messages to the backends over the link, so configure Moonbase only on Velocity. Keep the link on a private network or put an HTTPS reverse proxy in front of it.

Backends poll about every three seconds even when empty. They wait for the first valid response before enabling linked utilities. If contact is lost they use the last settings for up to 60 seconds. Travel compatibility uses a shorter 15-second window.

### Fabric settings

Moonbase reads FabricProxy-Lite's `config/FabricProxy-Lite.toml` and its `FABRIC_PROXY_*` environment variables, so you can switch from it without changes. Use only one forwarding mod on each server. The forwarding secret comes from the first of `VELOCITY_FORWARDING_SECRET`, `FABRIC_PROXY_SECRET`, `FABRIC_PROXY_SECRET_FILE`, or the TOML file.

| TOML setting | Environment override | Default | Behavior |
| --- | --- | --- | --- |
| `hackOnlineMode` | `FABRIC_PROXY_HACK_ONLINE_MODE` | `true` | Let Velocity authenticate players even if the backend has `online-mode=true` |
| `hackEarlySend` | `FABRIC_PROXY_HACK_EARLY_SEND` | `false` | Resolve the forwarded profile before other mods' login callbacks |
| `hackMessageChain` | `FABRIC_PROXY_HACK_MESSAGE_CHAIN` | `false` | Unsigned chat compatibility mode. Leave it off to keep chat signatures |
| `disconnectMessage` | `FABRIC_PROXY_DISCONNECT_MESSAGE` | `This server requires you to connect with Velocity.` | Shown to players who connect directly |

You can keep Floodgate installed on Fabric with either `hackEarlySend` setting. When Floodgate handles the login packet itself, Moonbase requests and verifies the player's profile during Fabric's normal login query phase.

The Fabric jar includes [Vanilla Permissions](https://modrinth.com/mod/vanilla-permissions). Install a Fabric Permissions API provider such as LuckPerms on the backend to grant `minecraft.*` permissions for vanilla commands, selectors, and operator features.

## Applying changes

1. Back up both YAML files and player data. Use `[]` for an empty list, `{}` for an empty mapping, `''` for empty text and `true` or `false` for switches. Quote Discord IDs, color codes, MiniMessage and text that begins with YAML punctuation.
2. Run `/moonbase reload` on the authority after editing. It refreshes command and message settings, channels, announcements, Discord and utilities. A validation failure leaves the active settings in place. Correct the reported field and retry.
3. Restart Velocity after changes to `instance-id`, the backend link listener (enabled, bind host or port), `mariadb` or `rabbitmq`. Restart the affected process for environment, forwarding or jar changes. Standalone alias additions and removals also need a restart.
4. Allow a few seconds for linked backends to fetch the update. Confirm the settings revision with `/moonbase network`. Test with a non-operator as well as staff.

On startup and reload Moonbase inserts missing keys near their bundled neighbors. It preserves custom values, comments and relative key order. Unedited older defaults can upgrade to newer wording. Deleting a bundled key normally restores its default. To disable a feature use the corresponding switch or empty collection. Keep private tokens, webhooks and credentials out of shared copies and screenshots.

## Utility settings

Edit the `utilities` section of `config.yml` on Velocity for a linked network or on the server itself for standalone use. Dots below indicate nested keys.

| Setting | Default | Behavior |
| --- | --- | --- |
| `enabled` | `true` | Enable utilities. Standalone chat commands also depend on this switch. Keep access to the root for reload. |
| `vanilla-overrides` | [Default names](#vanilla-commands) | Bare vanilla labels to handle for players. Use `[]` to keep vanilla. |
| `server-vanilla-overrides` | `{}` | Velocity only. Each backend's list replaces the general list. |
| `preferences-off` | `[]` | Death messages and advancements start ON in Minecraft chat. List notices here to start them OFF. Accepts `highlights`, `sounds`, `joins`, `leaves`, `deaths` and `advancements`. Explicit player choices take priority. |
| `group-invite-minutes` | `1440` | Lifetime for new invitations in minutes, 1–525600. |
| `disabled-commands` | none | Moonbase utility commands players cannot use or see. Naming a command also disables its aliases and its `/moonbase:` name. To disable any other command, see [Disabling and hiding any command](#disabling-and-hiding-any-command) |
| `teleport.request-timeout-seconds` | `60` | How long a teleport request waits for an answer |
| `teleport.request-cooldown-seconds` | `5` | Wait between `/tpa`, `/tpahere`, and `/tpaall` requests. `/tpaall` counts once. Set to `0` to disable or grant `moonbase.bypass.tpa_cooldown` to bypass it |
| `teleport.delay-seconds` | `0` | Warmup before `/home`, `/warp`, `/spawn`, `/bed`, `/back`, and accepted teleport requests move a player |
| `teleport.cancel-on-move` | `true` | Cancel on directional input or vertical movement controls while flying or in liquid. Currents, knockback, looking around and ordinary jumps in place do not cancel the warmup. |
| `teleport.cooldown-seconds` | `0` | Wait between those teleports |
| `teleport.back-on-death` | `true` | Let `/back` return to a death location for players with `moonbase.command.back.death` |
| `teleport.safe-landing` | `true` | Look for safe landings for accepted requests, homes and warps. If none exists, the traveler can confirm once. Deny `moonbase.command.tpunsafe` to prevent overrides |
| `teleport.safe-landing-radius` | `3` | How far, in blocks from 0 to 16, to look for a safe spot. `0` only accepts the destination itself |
| `group-home-limit` | `2` | Homes per group on each backend, from 0 to 100. Zero disables group homes. Lowering the limit keeps existing locations. |
| `homes.default-limit` | `3` | Homes each player can set |
| `homes.limits` | none | Named tiers, such as `vip: 5`. Grant `moonbase.homes.<tier>` for a tier's limit. |
| `homes.bed-or-spawn-fallback` | `true` | With no homes, `/home` goes to the player's bed, then spawn. Set `false` to report that they have no homes |
| `warps.per-warp-permissions` | `false` | Require `moonbase.warps.<name>` to use, list, or inspect each warp |
| `near-radius` | `200` | How far `/near` looks for players, in blocks |
| `max-walk-speed`, `max-fly-speed` | `10` | Highest speed, from 1 to 10, that `/speed`, `/walkspeed`, and `/flyspeed` accept |
| `max-item-amount` | `2304` | Maximum items per recipient for `/item` and `/give`, from 1 to 2304. Requests above the limit fail. Items that do not fit in the inventory drop at the recipient’s feet. |
| `item-blacklist` | none | Item IDs, such as `bedrock`, that `/item` and `/give` refuse |
| `repair-enchanted` | `true` | Let `/repair` fix enchanted items |
| `motd`, `rules` | a welcome line, none | MiniMessage lines for `/motd` and `/rules`. `<name>` is the player's name |
| `motd-on-join` | `false` | Show the motd when a player joins the network or a standalone server |
| `timezone` | `UTC` | Display zone for activity and mail. Use a zone ID such as `Asia/Singapore` or `America/New_York`. Daylight saving changes apply automatically. Playtime periods stay on UTC. |
| `afk-seconds` | `300` | Default seconds of inactivity before automatic AFK, from 0 to 86400. Players can pick 1–60 minutes in Gameplay settings. Zero disables automatic detection and personal overrides, keeping manual `/afk` only. Add `afk` to `disabled-commands` to disable both. The `players_sleeping_percentage` rule excludes manual and automatic AFK players. With four players, one AFK and a 50% rule, two of the three active players must sleep. |
| `combat-log-seconds` | `15` | Each PvP hit that deals health damage resets both players’ timers. Set 1–3600 seconds, or 0 to disable. Leaving the backend during the countdown causes a normal death under that world's inventory and drop rules. Teleports and linked server switches are refused with the time remaining. Kicks and lost connections still count as leaving. Stopping the backend clears timers. |
| `sit-blocks` | `[stairs, slabs, carpets]` | Blocks for Click to Sit. Mix families and individual block IDs, such as `[stairs, oak_slab, minecraft:gold_block]`. Use `[]` to disable click seating. This setting leaves `/sit` unchanged. |
| `playtime-top-page-size` | `10` | Players on each `/playtimetop` page, from 1 to 50 |
| `mail.max-messages` | `50` | Letters one mailbox holds, from 1 to 500 |
| `mail.max-per-sender` | `10` | Letters one mailbox holds from a single sender |
| `mail.expiry-days` | `30` | Delete letters this many days after they were sent. `0` keeps them until they are cleared |
| `mail.send-cooldown-seconds` | `5` | Wait between letters from one player |

**Click to Sit** requires both hands empty, a dry seat and two clear blocks above it. Bottom stairs use the open tread. Upside-down stairs, top slabs and double slabs use their upper surface. Sneak to interact normally with a block you have configured as a seat.

Both Click to Sit and `/sit` check the space above the seat for hazards and fluids. They reject harmful surfaces such as magma blocks, lit campfires and lava cauldrons. An unlit campfire can serve as a seat. Lighting it makes the player stand up. Harmless changes such as a redstone lamp switching on leave the rider seated.

For custom seats, Moonbase checks the surface at the centre of the block. Closed trapdoors, beds and chests use their own heights. Snow layers, mud, soul sand, honey blocks, fences and walls use their visible tops. Clicking a composter, empty cauldron or hopper seats you on the rim. Using `/sit` inside one keeps you at your footing. Blocks without a supporting surface, such as open trapdoors, are skipped. Decorative parts such as an enchanting table’s moving book can overlap the player.

A player gets the highest home limit they qualify for, and `moonbase.homes.unlimited` removes the limit. Staff who set another player's home with `/sethome <player>:<name>` are not limited. `moonbase.bypass.teleport_delay`, `moonbase.bypass.teleport_cooldown`, `moonbase.bypass.item_blacklist`, and `moonbase.bypass.mail_cooldown` skip the warmup, the cooldown, the item blacklist, and the mail cooldown. The warmup and cooldown apply only when players move themselves, not when staff move them with `/tp`, `/spawn <player>`, or `/warp <warp> <player>`. The player's current server runs the warmup and keeps the cooldown, so it carries over a cross-server `/tpa` or `/back` but not a manual server switch.

**Validation limits** apply even when a field is rarely used. Durations in this table are whole seconds unless the key gives another unit.

| Keys within `utilities` | Accepted values |
| --- | --- |
| `teleport.request-timeout-seconds` | 5–600 |
| `teleport.request-cooldown-seconds`, `teleport.cooldown-seconds`, `mail.send-cooldown-seconds` | 0–3600, with 0 disabling that wait |
| `teleport.delay-seconds` | 0–60 |
| `homes.default-limit`, each `homes.limits` value | 0–1000. Tier names use 1–32 lower-case letters, digits, underscores or hyphens. |
| `near-radius` | 1–1000 blocks |
| `mail.max-per-sender` | 1–500, still subject to mailbox capacity |
| `mail.expiry-days` | 0–3650 |

For example, merge these fields into `utilities` to cap ordinary players at three homes, give VIPs five, and require access to each warp. Grant `moonbase.homes.vip` and, for a warp called shop, `moonbase.warps.shop` locally alongside the command nodes.

```yaml
utilities:
  homes:
    default-limit: 3
    limits:
      vip: 5
  warps:
    per-warp-permissions: true
  teleport:
    delay-seconds: 3
    cancel-on-move: true
  preferences-off: [sounds, leaves]
```

Add `sign` to `utilities.disabled-commands` to disable both the `/sign` dialog and direct sign formatting. If only `utilities.settings-menu.enabled` is false, players can still type formatting in the normal sign editor. Grant [sign formatting permissions](permissions.md#sign-formatting) on the backend.

## Player settings menu

The native menu is on by default. Its buttons send native Minecraft clicks, so using the menu does not require command execution prompts. Moonbase still checks command permissions and restrictions. Chat links continue to use commands. Set `utilities.settings-menu` on Velocity for a network, or in the standalone server's `config.yml`. This example names the pause button and main screen **tkMC Settings** and enables Quick Actions.

```yaml
utilities:
  settings-menu:
    enabled: true
    title: "tkMC Settings"
    columns: 2
    quick-actions: true
    server-links: false
    buttons:
      - "homes=Homes"
      - "stats=Player Stats"
      - "leaders=Leaderboards"
      - "teleport=Teleport"
      - "friends=Friends"
      - "groups=Groups"
      - "chat=Chat Settings"
      - "gameplay=Gameplay Settings"
```

- Choose one or two columns. Reorder the list, change the text after `=`, or remove a section. Keep at least one button and use each ID once. Titles and labels are plain text up to 48 characters without commas. Short names fit best in two columns. Icons follow section IDs when you rename or reorder buttons. Player heads use the player’s UUID and can show a default skin if a skin is unavailable. No resource pack is needed. Upgrading updates the original bundled lists and title. Custom lists and titles are preserved. If your custom list still says `teleport=Teleport Settings`, change it to `teleport=Teleport`.
- Moonbase adds **Settings** automatically, followed by **Change Channel** when the Chat section is configured. It groups preferences in the order of the configured sections. `chat` and `gameplay` appear only inside Settings. `teleport` and `friends` each provide a main button and a preferences submenu in both the pause menu and `/moonbase settings`. **Friends** opens friend management. **Settings → Friends Settings** controls requests and alerts. Removing either section removes its two menu entries. Restart the backends after changing the pause menu.
- Set `quick-actions: true` to add the same menu to Quick Actions (default key **G**). **If your server publishes Server Links, set `server-links: true`** to keep them accessible. Minecraft stops adding them automatically once the pause menu has a custom entry. Both switches default to false.
- Minecraft shows the configured title directly when there is one pause entry. With several entries it lists the menu under **Custom Options**. The pause screen is shared, so players may see a section they cannot use. The server checks access again when a player opens a section or submits a change. Removing a button leaves the underlying commands and permissions intact.
- Use [settings menu permissions](permissions.md#settings-menu) to restrict access by player or group. These permissions apply to both the native menu and chat panel.
- Set `enabled: false` for the clickable chat panel. Players can use `/moonbase settings text` for one visit or `/moonbase settings textmode on` to keep settings and travel confirmations in chat. See [commands without dialogs](commands.md#playing-without-dialogs).

**Friend alerts.** Players can opt into join and leave alerts separately under **Settings → Friends Settings**. These personal alerts work across backends independently of the general `notifications` switches and `preferences-off`. Customize `backend.friend-join` and `backend.friend-leave` in `messages.yml` using `<player>` for the friend’s name. An alert replaces the ordinary message for that viewer. Backend transfers never trigger friend alerts.

**Upgrading Friends.** Players who previously added each other remain friends. One-way entries appear privately under **Previous Contacts**. Players can request a friendship or forget the entry. The upgrade sends no requests and these entries grant no Friends-only access.

**Applying changes.** Edit the YAML on Velocity or on the standalone server. Run `/moonbase reload` to update the command and live forms. Restart each backend to update the pause and Quick Actions entries. Moonbase regenerates the data pack in `generated-menu`.

**When Velocity starts later.** Each linked backend saves the last menu it received from Velocity in `pause-menu-cache.properties` in its Moonbase data directory. Startup prefers live settings. If Velocity is unavailable, the backend uses the saved layout for its backend ID, including the title, buttons, Server Links and Quick Actions. Disabling the menu or utilities on Velocity also updates the cache. Permissions and live actions still require the link.

On the first start after installing or upgrading, start Velocity first if possible. Without a usable cache or a connection during data pack discovery, the pause button stays absent for that session. Once the backend connects it saves the menu automatically. Restart that backend once to register the button.

## Teleports between servers

Velocity applies `utilities.teleport.cross-server` to `/tpa`, `/tpahere`, `/tpaall`, `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere`, `/tpoffline`, and `/back` when the destination is on another server. Standalone servers omit this section.

| Setting | Default | Behavior |
| --- | --- | --- |
| `enabled` | `true` | Allow teleports between servers at all |
| `no-outgoing` | none | Servers players cannot teleport out of |
| `no-incoming` | none | Servers that refuse players teleporting in from another server |
| `groups` | none | Named groups of servers, such as `survival: [survival, survival-nether]`. A grouped server only exchanges players with its own group, and servers in no group only with each other |
| `check-compatibility` | `true` | Refuse teleports to servers the player's client may not be able to join |

Players with `moonbase.bypass.cross_server` skip `enabled`, `no-outgoing`, `no-incoming`, and `groups` for teleports they start. For `/tpa`, that's the player who sent the request. Nobody skips the compatibility check.

Velocity compares the destination’s required mod content and versions with the source report. It also pings the destination using the player’s protocol and checks the reported version. ViaVersion can satisfy this check when it accepts that protocol. Both servers need a compatibility report and an authenticated configuration contact within the last 15 seconds.

Every check happens before the player moves. A `/tpa` that can't complete isn't sent, and an accepted request is checked again. If the destination rejects the transfer, Moonbase tries to keep the player on the original server or return them there and report the reason. A client that disconnects itself cannot be recovered this way. The `cross-server-*`, `teleport-connect-failed`, and `teleport-kicked` keys in the `backend` section of `messages.yml` set these messages.

Use the backend names from Velocity. A server can belong to only one travel group. In this example survival and nether can exchange players and arena refuses incoming cross-server teleports. Players on different ungrouped servers can still travel between them if the direction permits.

```yaml
utilities:
  teleport:
    cross-server:
      enabled: true
      no-outgoing: []
      no-incoming: [arena]
      groups:
        smp: [survival, nether]
      check-compatibility: true
```

## Vanilla commands

Moonbase replaces `gamemode`, `give`, `time`, `weather`, `clear`, `xp`, `enchant`, `tp`, `teleport`, `list`, and `help` for players. Each server still has vanilla's version at `/minecraft:<command>`, and Paper keeps its own help at `/bukkit:help`. The console, command blocks, data packs, and players without the Moonbase permission get vanilla's version too. Choose which commands to replace with `utilities.vanilla-overrides` in `config.yml`. On Velocity, use `utilities.server-vanilla-overrides` for individual servers, such as `creative: [gamemode]` or `minigames: []`. An unchanged earlier default list gains `help` on upgrade. A list you edited keeps its names. `/moonbase:<command>` always runs Moonbase's version.

The configuration list uses `tp` for both `tp` and `teleport`. For example, merge this into the existing section to keep all defaults outside two backends.

```yaml
utilities:
  server-vanilla-overrides:
    creative: [gamemode, give]
    minigames: []
```

Velocity separately intercepts `minecraft:me`, `minecraft:msg`, `minecraft:tell` and `minecraft:w` to apply Moonbase chat rules. Those names are outside the utility override list.

### Disabling and hiding any command

The `command-restrictions` section of `config.yml` applies to every command, whether it comes from a plugin, a mod, vanilla, or Moonbase. `utilities.disabled-commands` only switches off Moonbase utility commands. All three restriction lists default to `[]`.

| Setting | Behavior | Allow it for a player with |
| --- | --- | --- |
| `disabled` | Commands players cannot use or see, such as `[help, "?", "//br"]` | `moonbase.allow.command.<name>`, such as `moonbase.allow.command.help` or `moonbase.allow.command./br` |
| `disabled-plugins` | Every command of a plugin or mod, such as `[worldedit]` | `moonbase.allow.plugin.<id>`, such as `moonbase.allow.plugin.worldedit` |
| `hidden` | Commands left out of the command list and suggestions. Players can still run them | `moonbase.bypass.hidden_commands` shows them |

- Write one command label per entry without arguments. The first slash is optional, so WorldEdit's `//br` is `"//br"` and `/br` is `br`. `help` also covers `minecraft:help` and `bukkit:help`, while `minecraft:help` covers only itself.
- List aliases separately. A block on `msg` alone does not express a restriction on `tell` or `/moonbase message`. Deny the canonical command permission to cover the feature. A disabled command gets vanilla's unknown-command reply and disappears from tab completion. When a command is both disabled and in a disabled plugin, the player needs both permissions.
- `disabled-plugins` takes the mod ID on Fabric, Forge, and NeoForge, the plugin name on Paper, the plugin ID for commands Velocity registers, and `minecraft` for vanilla. A command's namespace, such as `worldedit` in `/worldedit://br`, also counts.
- Each server applies the rules to its own commands, and Velocity to the commands it registers. Permissions are checked where the command runs. Operators on a server hold the allow permissions unless a permissions plugin denies them, and Velocity's own commands check LuckPerms on Velocity. So `disabled-plugins: [worldedit]` stops every non-op player from using WorldEdit without any permission setup.
- Servers without Moonbase are not covered. The console, command blocks, and data-pack functions are never restricted.

For example, the following blocks the help label including namespaced versions and every WorldEdit command, but merely hides `seed`. Use `utilities.disabled-commands` for Moonbase utilities only. It takes registered names or aliases without a slash and disables the whole alias family. For example, `[gm, near]` also disables `/creative` and `/nearby`. Chat commands such as `msg` belong in `command-restrictions`.

```yaml
command-restrictions:
  disabled: [help]
  disabled-plugins: [worldedit]
  hidden: [seed]
```

### Command aliases

The `command-aliases` map defaults to `{}`. Each entry runs another command as the player who uses it. For example, the following entries add shortcuts for mail, home visits and the lobby.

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
- In `usage`, `<name>` is required, `[name]` is optional, `[name=value]` is optional with a default, and `...` reads the rest of the line, as in `<message...>`. Optional arguments come after required ones, and only the last argument can use `...`. `run` names each argument as `<name>`. Other text in angle brackets, such as MiniMessage tags, stays as written. A missing optional argument without a default is left out.
- Without `usage`, whatever the player types after the alias goes on the end of `run`, so `/hub` runs `/server lobby`. The short form `name: 'command'` is the same as a mapping with only `run`.
- Tab suggests visible online players for a parameter named `player`. When a parameter fills a player or chat argument in a Moonbase command, it can also offer player names or chat tokens. Defaults and passwords are never suggested.
- `permission` is needed to see and use the alias. Without it, everyone can.
- An alias can't use the name of a Moonbase command or chat channel, or run another alias. It also has a `/moonbase:<name>` name. A player who leaves out a required argument sees the usage line from the `alias-usage` key in the `backend` section of `messages.yml`.
- A command run on a backend arrives unsigned, so an alias can't run a vanilla command that needs signed chat, such as `/say`, on a server that enforces secure profiles.

On standalone servers, `/moonbase reload` updates existing aliases. Restart the server to add or remove an alias. On Fabric, Forge, and NeoForge, an alias whose name another command already has is only available as `/moonbase:<name>`.

Use 1–32 lower-case letters, digits, underscores or hyphens for the alias name. The expansion is a single command, up to 255 characters. Declare each parameter once and use it in `run`. The examples give `/devmail <message>`, `/visit <player> [home]` and `/hub`. The first requires mail access. The second also needs `moonbase.command.home.others`. The last assumes a proxy command and a server called lobby.

## Live alerts

Grant `moonbase.command.alert` to staff who can start, list and stop [alerts](commands.md#chat-and-mail). Open the in-chat menu with `/alert` or **Staff → Alerts**. Customize the menu in `messages.yml` under `backend.alert-menu-*`. Keep `<buttons>` in `alert-menu-options` to display the choices. Each bar has an ID and its own lifetime. Bars clear on shutdown. Use matching jars across the network.

On Velocity, an administrator or the proxy console can use `alert server lobby,survival countdown 3m10s purple all Tournament starts`. Omit `server lobby,survival` to reach the whole network. On standalone servers, use `/alert countdown 3m10s purple bar,chat Tournament starts` in game. Use `/alert list` to find a bar and `/alert stop <id>` to remove it. Omitting the ID clears all bars, including targeted ones.

For Discord, enable `broadcasts: true` on each desired webhook route. Alerts with `discord` or `all` send one post per matching route. Targeted alerts use the server broadcast format and include only the selected backends on that route. Network-wide alerts use the broadcast format.

## Announcements

Available on both setups. Edit `announcements` where Moonbase runs chat. The default schedule is disabled with an empty `messages` list.

```yaml
announcements:
  enabled: true
  interval-seconds: 300
  order: sequential
  min-players: 1
  prefix: '<gold>[News]</gold> '
  format: '<prefix><message>'
  messages:
    - '<gray>Welcome, <player>! Read /rules.</gray>'
    - text: |-
        <green>There are <online> players online.</green>
        Use /spawn to return to town.
      prefix: '<aqua>[Town]</aqua> '
      servers: [survival]
```

- Set `interval-seconds` to 10–86400 seconds. `min-players` is 0–10000. A low player count skips the announcement. Defaults are 300 and 1.
- `order` accepts `sequential` (default) or `random`. Random avoids consecutive repeats when there is a choice.
- `prefix` defaults to a styled [Announcement] label. `format` must contain `<message>` and defaults to `<prefix><message>`. Each entry can be text or a mapping with required `text` and optional `prefix` and `format`. Use a block scalar for multiple lines. Templates use MiniMessage. `<player>`, `<server>` and `<online>` are the recipient, their server and their visible online count.
- On Velocity, `servers` limits one entry to listed backends. Omit that line on standalone. An omitted or empty list reaches all servers.

## Chat

The remaining channel, chat policy, notification and formatting sections in `config.yml` are Velocity-only. Standalone uses `messages.yml` for chat and recognizes `@player` mentions.

### Channels

Keep at least one entry in `channels`. The defaults are `global` (alias `g`, scope `GLOBAL`) and `local` (alias `l`, scope `SERVER`). Add a new list entry alongside them, keeping `default-channel` valid. This example adds a network channel. Grant `moonbase.command.channel` and `moonbase.channel.trade.send` or `moonbase.channel.trade.receive` as appropriate.

```yaml
channels:
  - id: trade
    aliases: [tr]
    display-name: Trade
    scope: GLOBAL
    format: '<gold>[Trade]</gold> <prefix><name><suffix> » <message>'
    discord-format: '<blue>[Discord]</blue> <name> » <message>'
    discord-username-format: '[<channel>] <name>'
    discord-message-format: '<message>'
```

| Channel field | Meaning |
| --- | --- |
| `id`, `aliases` | Unique command names of 1–32 letters, digits, underscores or hyphens. Use lower case. A channel ID or alias cannot replace a built-in command such as `friend`, `pt` or `moonbase`. The default channel labels `local`, `global`, `l` and `g` can be reassigned. `aliases` can be `[]`. Hyphens become underscores in permission nodes. |
| `display-name` | Player-facing label used by menus and channel placeholders. |
| `scope` | `GLOBAL` for the network or `SERVER` for the sender's backend. |
| `format` | In-game MiniMessage template for ordinary messages. Keep `<message>` visible. |
| `discord-format` | In-game template for incoming Discord talkback. |
| `discord-username-format`, `discord-message-format` | Outgoing webhook username and message text. See [Discord](#discord). Keep all Discord templates nonblank. |

### Limits and moderation

| Key in `chat` | Default | Effect |
| --- | --- | --- |
| `suppress-unsecured-chat-warning` | `false` | Request login and switch warning suppression through PacketEvents. This does not change chat signing. |
| `clear-lines` | 50 | Blank lines sent by `/clearchat`, 1–200. |
| `max-message-length` | 256 | Positive character limit for chat. |
| `rate-limit-messages` | 5 | Positive number of messages per sender per window. |
| `rate-limit-window-millis` | 5000 | Positive window length in milliseconds. |
| `max-pending-messages-per-sender` | 8 | Cap queued work per player during slow checks, 1–100. |
| `max-message-age-millis` | 5000 | Drop stale processing work after 100–60000 ms. |
| `max-delivery-age-millis` | 30000 | Discard delayed transport messages older than this, 1000–300000 ms. |

`liberty-bans.fail-closed` defaults to `true`. When a mute lookup fails, Moonbase refuses the message. Setting it to `false` risks letting muted players speak during an outage. Keep LibertyBans installed on the proxy.

### Mentions and shared information

| Section | Settings and defaults |
| --- | --- |
| `mentions` | `enabled: true` and a nonblank `prefix` (default `@`) control detection and suggestions. `highlight-format` styles `<mention>`. `play-sound: true` plays `sound` (default `minecraft:entity.experience_orb.pickup`). `sound-volume` is at least 0 and `sound-pitch` is 0–2. Both default to 1.0. |
| `item-links` | `enabled: true`. `placeholders` defaults to `<item>` and `[item]`. `format` uses `<amount>` and `<item_name>` for the sender's main hand. |
| `coordinates` | `enabled: true`. `placeholders` defaults to `<coords>` and `[coords]`. The nonblank `format` can show `<x>`, `<y>`, `<z>`, `<world>` and `<server>`. Sharing exposes the location to readers. |
| `external-placeholders` | `enabled: true`. Install PlaceholderAPI or MiniPlaceholders on Paper/Purpur, or Text Placeholder API or MiniPlaceholders on Fabric. Grant specific [placeholder permissions](permissions.md#external-placeholders). Unresolved tokens remain visible. |

Both `placeholders` lists need at least one nonblank value. Set `enabled: false` to turn off the feature. Each lookup section has its own `response-timeout-millis` (100–10000 ms), default 1500 for items and coordinates, 350 for external placeholders. A missing backend bridge or empty hand can prevent item linking. External requests handle up to 16 distinct tokens with a maximum token length of 160.

### Notifications and formats

Use `notifications.local-join` and `notifications.local-leave` (both true) for the current backend and switches. `notifications.global-join` and `notifications.global-leave` (both false) announce network arrival and departure elsewhere. If both are enabled, local replaces global on the affected backend. Players never see their own presence notice. Vanish appears as a departure and reappearing as an arrival. Use the switches to disable notices. Blank presence templates revert to defaults.

`formats` uses MiniMessage. `<moonbase_prefix>` inserts the response prefix. `<prefix>` and `<suffix>` are LuckPerms metadata. `<name>` or `<user>` denotes the sender, `<server>` the source, `<target>` or `<channel>` the destination and `<message>` the content. Choose placeholders that make sense for the route.

| Keys under `formats` | Where they appear |
| --- | --- |
| `me` | Action in the active route. |
| `direct-incoming`, `direct-outgoing` | Recipient and sender views. Show `<name>` on incoming messages and `<target>` on outgoing ones. |
| `group` | Group messages. `<target>` identifies the group. |
| `broadcast` | Both broadcasts. `<target_server>` is the receiving backend for targeted broadcasts and empty for network-wide ones. |
| `chat-clear` | Who cleared `<target>` chat. |
| `social-spy`, `social-spy-direct` | Channel or group spy view and private spy view. For private messages `<target>` identifies the recipient. |
| `join`, `leave`, `global-join`, `global-leave` | Local and network presence using `<name>` and `<server>`. |
| `server-switch` | One notice for viewers with `moonbase.bypass.global_player_notifications`. Use `<user>`, `<old_server>` and `<new_server>`. |

## Messages

Set `response-prefix` at the top of `messages.yml`. Use `''` for no prefix. A legacy `formats.response-prefix` moves here unless a value is already present. Velocity's other sections contain proxy replies, including `root`, `channel`, `direct`, `group`, `discord` and `denial`. Edit the corresponding keys in the [template](../velocity/src/main/resources/messages.yml). Use the placeholders shown for each response.

Utility replies come from the `backend` section of `messages.yml`, which has success and failure keys for each command. A reply to a player someone else targeted uses the `-received` key, such as `gamemode-complete-received`. Templates use MiniMessage. Placeholders include `<coords>` and `<world>` in teleport arrivals, `<new>` in setting changes, and `<old>` in `itemname-cleared`.

Commands in replies are clickable. A complete command, such as `/tpaccept Alice` or the next page, runs when clicked. A command that needs more input, such as `/msg` in a usage line, fills the chat box instead. Your own templates can use `<click:run_command:"/tpaccept <player>">` and `<click:suggest_command:"/msg ">`. Placeholders inside the quotes are filled in. When Moonbase changes a default message, it updates your `messages.yml` unless you edited that message.

- `backend.help` is the short `/help` list, one line per entry. Only the first line gets the prefix. `backend.menu-*`, `backend.dashboard-*` and `backend.settings-*` control clickable menus. Keep `<buttons>` in `menu-section`.
- For mail buttons keep `/mail clear <reference>` as the stable action and `<number>` as the label. For activity use `<relative>`, `<time>`, `<timezone>` and `<date>` where provided. Replace hardcoded UTC in old templates. `utilities.timezone` sets display time.
- On standalone, edit `backend.standalone-chat`, `backend.standalone-action` and `backend.standalone-broadcast` for player chat. Use `<sender>` and `<message>`. Public chat also supports `<channel>`.

## Storage and multiple proxies

Velocity defaults to local files. Back up the data directory on each server and proxy, including `social-state.json`, `player-activity.properties`, `teleport-preferences.properties`, `mail.properties`, `discord.properties` and `powertools.properties` where present. Homes, warps, spawn and logout positions belong to each backend. A database switch changes the active store. Do not assume that selecting MariaDB imports an existing file installation.

### MariaDB

For shared groups, invitations, ignores, channel and notice preferences, playtime, last seen, saved player counters, teleport preferences and mail, create the database and a dedicated account, then enable `mariadb` on each proxy with the same database and table prefix. Allow reads and writes plus table creation and schema changes during installation and upgrades. Back up the database and stop all proxies before a shared schema upgrade. Keep versions aligned.

| Key under `mariadb` | Default | What to set |
| --- | --- | --- |
| `enabled` | `false` | Set true to use MariaDB. |
| `fallback-to-memory` | `false` | Keep false to fail startup on database initialization error. True permits volatile social storage and local activity, mail and teleport files during fallback. Changes can diverge across proxies. |
| `jdbc-url` | `jdbc:mariadb://127.0.0.1:3306/moonbase` | MariaDB JDBC URL for your host, port and database. Override with `MOONBASE_MARIADB_URL`. |
| `username`, `password` | `moonbase`, empty | Supply credentials. Prefer `MOONBASE_MARIADB_USERNAME` and `MOONBASE_MARIADB_PASSWORD`. The username must be nonblank. |
| `table-prefix` | `moonbase` | Use 1–32 letters, digits or underscores. A different prefix points to different tables. |
| `maximum-pool-size`, `minimum-idle` | 8, 2 | Maximum simultaneous connections (1–64) and idle reserve (0 through maximum). Budget for all proxies. |
| `connection-timeout-millis` | 10000 | Wait for a pool connection, minimum 250 ms. |
| `validation-timeout-millis` | 5000 | Validate a connection, from 250 ms to the pool wait above. |
| `idle-timeout-millis` | 600000 | Retire extra idle connections, minimum 10000 ms. |
| `max-lifetime-millis` | 1800000 | Recycle connections after this age, minimum 30000 ms. |
| `connect-timeout-millis` | 10000 | Driver connection timeout, minimum 100 ms. |
| `socket-timeout-millis` | 15000 | Driver socket timeout, minimum 100 ms. |
| `worker-threads` | 8 | Database workers, 1–64. |
| `max-queued-operations` | 1024 | Waiting operations before rejecting more work, 1–100000. |

### RabbitMQ

Use `rabbitmq` to carry chat between proxies. Shared records and message delivery are independent. A single proxy needs neither RabbitMQ nor MariaDB. For multiple proxies use matching channel definitions and broker settings, and a **unique** `instance-id` per proxy.

| Key under `rabbitmq` | Default | What to set |
| --- | --- | --- |
| `enabled` | `false` | Set true on each participating proxy. |
| `fallback-to-local` | `true` | Permit local chat if the broker is unavailable. Duplicate queue consumers still prevent startup. |
| `uri` | Local guest connection on port 5672 | Broker URI including credentials and virtual host. Prefer `MOONBASE_RABBITMQ_URI` and a dedicated account. |
| `exchange` | `moonbase.events` | Common message exchange for this network. |
| `queue-prefix` | `moonbase.velocity` | Base for `<queue-prefix>.<instance-id>`. Allow the broker account to configure and use its exchange and queues. |
| `publish-confirm-timeout-millis` | 5000 | Milliseconds to wait for the broker to confirm a publish. |

## Optional integrations

- Install [TAB](https://modrinth.com/plugin/tab-was-taken) on Velocity and enable `global-playerlist`. Vanished players stay hidden without TAB-Bridge. On Paper and Purpur, Moonbase also sets the standard `vanished` metadata for other plugins.
- With **Plasmo Voice**, vanished players drop out of the voice player list and proximity voice of players who cannot see them, on Paper, Purpur, Fabric, and NeoForge backends. Vanishing disconnects you from Moonbase group voice. Players can rejoin manually while vanished. Unrelated Plasmo groups keep working while vanished. On Velocity, the groups addon's commands no longer accept vanished players as targets, but its invite search in the voice menu still lists them, because the proxy addon does not check visibility there.
- Install [PacketEvents](https://modrinth.com/plugin/packetevents/version/ilvasJzS) 2.15.0 or later on Velocity and set `chat.suppress-unsecured-chat-warning: true` to hide Minecraft's unsecured chat warning.

**Group voice.** Install [Plasmo Voice](https://modrinth.com/plugin/plasmo-voice) and [pv-addon-groups 2.0.0-beta.2](https://modrinth.com/plugin/pv-addon-groups/version/2LpCfVDd) together on a supported standalone server. For cross-server voice, install both on Velocity and only Plasmo Voice on each linked backend. Follow the [Plasmo Voice proxy setup](https://plasmovoice.com/docs/server/proxy/) for UDP ports and its separate forwarding secret. Players need the Plasmo Voice client mod and access to `/group` (`moonbase.command.group`). The older 1.x Groups add-on lacks the required API.

Players automatically join their selected group’s voice channel at login, when they unvanish and when they switch their default group, unless they opt out with `/moonbase settings voiceautojoin off`.

Each Moonbase group gets a voice channel automatically. Plasmo can remove an empty channel, and Moonbase recreates it on demand. Moonbase protects every room with a separate random password, even for public text groups. Only current members can join through Moonbase. The Plasmo browser can still show generic room labels and participant counts. Use Moonbase's group commands to invite members and join voice. Native Plasmo invitations can still display a notification, but they grant no access. Voice spans the backends of one Velocity proxy. Separate proxies do not share audio, even with shared storage.

**AFK prefixes in TAB.** Install TAB on Velocity for a linked network, or on the standalone server. In TAB's `groups.yml`, add `%moonbase_afk%` before the existing prefix in each group that sets one. For example, this keeps LuckPerms ranks and adds a grey `[AFK]` only while away.

```yaml
_DEFAULT_:
  tabprefix: "%moonbase_afk%%luckperms-prefix%"
  tagprefix: "%moonbase_afk%%luckperms-prefix%"
```

Enable TAB's tablist name formatting and scoreboard teams. On Velocity, install [VelocityScoreboardAPI](https://github.com/NEZNAMY/VelocityScoreboardAPI/releases) for nametags and run `/btab reload`. On a standalone server, run `/tab reload`. Moonbase leaves LuckPerms groups and player metadata unchanged.

## Discord

Both `discord.webhook-enabled` and `discord.bot-enabled` default to `false`. Leave `routes: {}` if unused. Enable webhooks for outbound posts, the bot for inbound chat, commands or status boards, or both. Start with one named route. Use at least one backend in its `servers` list. Route switches default to false except `deaths`, which defaults to true. Discord IDs are quoted strings of 17–20 digits without a leading zero. The example uses dummy IDs and tokens. Replace them before enabling the bridge.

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

### Webhooks

Each outbound route needs exactly one of `webhook-url` and `webhook-env` and at least one enabled kind of content. At least one outbound route is required when webhooks are enabled. A route with no URL or environment key can serve only bot functions. A chat-only route must explicitly set `deaths: false`.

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

**Death Messages.** Webhook routes forward public player deaths from their backends by default, including existing routes that omit `deaths`. Set `deaths: false` to opt out on a route. For a death-only webhook, set `channels: []` and leave the other notifications disabled. Update Velocity and the linked backend jars together. The Discord bot is optional.

The webhook uses its own avatar and suppresses pings. Team-restricted and disabled death messages stay in Minecraft. Vanished victims produce no death notice. When a vanished attacker is involved, the message keeps the environmental cause where possible. For example, “Alex was doomed to fall by Steve” becomes “Alex fell from a high place”. A direct kill becomes “Alex died”. Under `discord`, customize the username and text with `<name>` (victim), `<server>` (backend) and `<message>` (the backend's death text).

```yaml
  death-username-format: 'Moonbase'
  death-message-format: '💀 <message>'
```

**Broadcasts.** Each webhook route has two independent switches, both off by default. For a broadcast-only webhook, set `channels: []` and `deaths: false`, and leave joins and leaves disabled.

- `broadcasts: true` forwards `/broadcast` from the console or a visible player, regardless of the sender's backend.
- `server-broadcasts: true` forwards `/serverbroadcast` and `/sbc` when at least one target belongs to the route. Each webhook gets one post listing only its own targets. With the example above, `/sbc survival,lobby,creative Restarting` posts **[survival, lobby]** Restarting to SMP and **[creative]** Restarting to creative.

Broadcasts use the webhook's avatar. Under `discord`, set `broadcast-username-format` for `/broadcast` and `server-broadcast-username-format` for `/serverbroadcast`. Both default to `Broadcast`. Use `News from <target_server>` to include the matching servers in the webhook name. The message templates are `broadcast-message-format` (default `<message>`) and `server-broadcast-message-format` (default `**[<target_server>]** <message>`). The templates also accept `<name>` and `<server>` for the sender and origin. For network-wide broadcasts, `<target_server>` is empty.

### Bot and channel access

**Discord bot.** Create an application in the [Discord Developer Portal](https://discord.com/developers/applications), install it on each Discord server with the `bot` and `applications.commands` scopes, and paste its token into `discord.bot-token` in Velocity's `config.yml`. Enable Developer Mode in Discord to copy channel IDs. Grant the bot View Channel on the channels you configure. Keep the file private and redact the token before sharing it. Reload Moonbase after changing the token in YAML. If `bot-token` is blank or omitted, Moonbase uses `MOONBASE_DISCORD_BOT_TOKEN` instead. Restart Velocity after changing environment variables.

**Multiple Discord servers.** Use one bot token. Moonbase links each Discord server to the routes that name one of its channels in `talkback` or `command-channels`. Webhook URLs can point to any Discord server and do not grant command access. When upgrading, Moonbase removes `guild-id`. If you used `/list` without talkback, add a channel ID to `command-channels` on each route you want to list.

In the example above, a Discord server with the SMP talkback channels sees survival and lobby. If the creative command channel belongs to another Discord server, that server sees only creative. A command channel links the whole Discord server without forwarding its messages. Use Discord's integration settings to restrict where members can run commands.

Discord's `/list` replies privately with an embed showing the online total, player names and counts for the invoking Discord server's linked backends. It includes empty servers and excludes vanished players. Use `/list server:survival` to show one backend. Large lists show an overflow count or a hint to filter by server. On a multi-proxy network run the bot on one proxy per bot token.

**Persistent status.** Set `status-channel` on a route to the quoted ID of a Discord text channel. The bot posts one embed and edits it about every 30 seconds with availability and visible player counts for that route's servers. In the example, the embed covers survival and lobby only. To combine servers across webhook routes, add a separate route containing just `servers` and `status-channel`. Give each board a unique channel and grant the bot View Channel, Send Messages and Embed Links. A status channel alone grants no slash command or chat access.

The bot remembers its message ID across restarts and replaces a deleted message. Moving or removing a route stops updates to the old message. Delete it manually if desired. Check the timestamp if the proxy itself is offline.

See [Discord command syntax](commands.md#discord) for the full set of named options. The keys accepted under `command-roles` are `seen`, `whisper`, `mail`, `list`, `status`, `profile`, `playtime`, `link` and `unlink`.

**Linking accounts.** On the proxy running the bot, grant `moonbase.command.discord`. Run `/discord link` in Minecraft. Hover over **Link code** to read it or click to copy it. Enter the eight characters in Discord’s `/link` within five minutes. Capitalization and the middle hyphen are optional. Each Discord account gets five failed attempts per minute. Stay online and visible on a backend linked to that Discord server. Keep the code private. A new code invalidates the previous one. Each account can have only one link. In Minecraft, use `/discord` to check your link or `/discord unlink` to disconnect and cancel pending codes. Linking does not change roles or permissions.

Back up the bot proxy's private `discord.properties` alongside player data. It stores completed Minecraft UUID to Discord ID links and status message IDs locally, including on networks using MariaDB. Codes are held only in memory. Ability to link depends on control of the in-game identity. Use authenticated Minecraft accounts.

**Private messages.** Use `/discord notifications on` in Minecraft to receive private bot messages for whispers, new mail and enabled friend presence alerts. The bot sends a mail notice without the letter body. Discord privacy settings may prevent delivery. Unlinking resets this preference. The bot handles only its own proxy’s local notifications.

Discord `/whisper` and `/mail` require an account link and the corresponding `moonbase.command.message` or `moonbase.command.mail` permission. The sender and recipient must be on servers linked to this guild, using the last public server for offline accounts. Offline senders need a recorded LibertyBans address for mute checks. Whispers require a visible recipient online on the bot proxy. Chat limits, ignores, private message audiences and mailbox limits still apply. Discord `/seen` shows only public activity within the guild’s routes.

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

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Reload rejected | Read the first named field in the console. Check indentation, list versus map, duplicate keys, channel IDs, numeric limits and environment overrides. Correct it before retrying. |
| Backend missing or no recent contact | Compare `MOONBASE_BACKEND_ID` with Velocity, check URL and port from the backend and verify matching secrets privately. Check clocks and jar versions. A registered but unlinked backend has no report. |
| Settings pending | Wait for the next poll. If it persists, inspect backend logs for rejected settings or signatures. `/moonbase doctor` and `/moonbase network [page]` distinguish storage and link failures. |
| Can speak but cannot read, or the menu is missing a button | Check both channel directions, the command grant, current server context, backend permissions, personal settings and hidden or disabled labels. Use `/moonbase debug <player>` on a visible test player. |
| Transfer refused | Check the travel group, direction, both reports and the destination protocol and mod requirements. An override permission cannot bypass compatibility. |
| Discord commands missing or no talkback | Check bot enablement and token, channel IDs, View Channel, command installation, roles and Message Content Intent for talkback. A status channel alone grants no commands. |
| Multi-proxy chat stays local | Check the broker connection and fallback log, exchange, queue permissions and unique instance IDs. A shared database alone does not transport messages. |
