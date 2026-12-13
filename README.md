# Moonbase

Moonbase combines server utilities and tkChat's server-authored chat with a Velocity plugin and a server-side jar for each backend. This is an alpha build.

| Platform | Minecraft target |
| --- | --- |
| Velocity | 4.3.2 or a compatible newer build |
| Paper and Purpur | 26.1.1 and later 26.x releases, using one jar |
| Fabric | One jar per minor version (26.1, 26.2, 26.3, 26.4) with matching Fabric API |
| Forge | One jar per minor version (26.1, 26.2, 26.3, 26.4) |
| NeoForge | One jar per minor version (26.1, 26.2, 26.3, 26.4) |

Each Fabric, Forge, and NeoForge jar is named for its minor version and also loads on that version's patch releases. For example, `Moonbase-Fabric-26.1` runs on 26.1, 26.1.1, and 26.1.2. Paper has no 26.1 release, and Purpur starts at 26.1.2.

Build with Java 25 and `./gradlew check releaseArtifacts`. Runtime jars are staged in `build/releases`. Upgrade Velocity and its linked backend jars together to keep the network command protocol compatible. GitHub Actions builds each target in a separate matrix job and attaches the combined runtime jars to successful CI runs.

## Velocity network

1. Put Moonbase, LuckPerms, and LibertyBans in Velocity's `plugins` directory. Put the matching Moonbase jar in each backend's `plugins` or `mods` directory.
2. Enable Velocity modern player forwarding and authenticate players at Velocity. Keep the backend listeners private and set backend `online-mode=false` in this setup. Use Paper/Purpur's native modern forwarding on those servers. Forge deployments use Proxy Compatible Forge. Moonbase provides modern forwarding on Fabric and NeoForge.
3. Configure Moonbase on Velocity in `plugins/moonbase/config.yml` and `messages.yml`. Enable `backend-link.enabled`. Set its bind address to an interface reachable by your backend servers. The default loopback address works when all processes share the same host.
4. Set the same random `MOONBASE_LINK_SECRET` (at least 32 bytes) on Velocity and each backend. Set `MOONBASE_PROXY_URL` to the configuration endpoint origin on the backend, for example `http://127.0.0.1:25765`. Set `MOONBASE_BACKEND_ID` to the matching name in Velocity's `[servers]`. Fabric and NeoForge also need `VELOCITY_FORWARDING_SECRET` set to the modern forwarding secret from Velocity.
5. Restart the processes. Backend startup and config refresh work with zero connected players. Configure network chat permissions in LuckPerms, including `moonbase.channel.local.send`, `moonbase.channel.local.receive`, `moonbase.channel.global.send`, and `moonbase.channel.global.receive` for players who should use those channels.

On Velocity, Moonbase checks permissions in the contexts LuckPerms calculates for the player, including contexts other plugins register, with one exception: `server` is the name of the backend the player is on, not the proxy's LuckPerms `server` setting. Rules such as `moonbase.channel.global.send false server=survival` match on that backend, and a plugin context such as `crackauth:offline=true` can scope a rule to players that plugin marks.

For TAB's global player list, install [TAB](https://modrinth.com/plugin/tab-was-taken) on Velocity and enable its `global-playerlist` feature. Moonbase reports network vanish directly to TAB 6.2.1, so the vanish hook works without TAB-Bridge. Paper and Purpur publish the standard Bukkit `vanished` metadata for backend plugins.

To hide Minecraft's unsecured chat warning on first login and after backend switches, install PacketEvents 2.15.0 or later in Velocity's `plugins` directory and set `chat.suppress-unsecured-chat-warning: true` in Moonbase's `config.yml`. If PacketEvents is already running, apply the setting with `/moonbase reload`. This changes the flag Minecraft uses to decide whether to show the warning. Moonbase chat is still server-authored. [PacketEvents for Velocity](https://modrinth.com/plugin/packetevents/version/ilvasJzS)

The configuration endpoint sends authenticated backend settings and templates. Velocity keeps database credentials and proxy-only settings locally. Keep the endpoint on a private interface or put an HTTPS reverse proxy in front of it. Fabric and NeoForge use the existing Velocity forwarding secret separately from Moonbase's link secret. Configure native forwarding on Paper/Purpur and Proxy Compatible Forge on Forge.

`/moonbase reload` updates templates and supported settings. Updates insert missing YAML keys without replacing existing values or comments. Backends fetch the updated settings automatically. Chat and player notification formats support `<moonbase_prefix>` alongside LuckPerms' `<prefix>` and `<suffix>`. Set command feedback's `formats.response-prefix` to an empty string to omit it.

For a single proxy, groups, invites, player channel preferences, ignores, playtime, last-seen records, and teleport preferences use local files by default. Set `mariadb.enabled` to keep all of them in MariaDB, which lets several proxies share them. If `mariadb.fallback-to-memory` takes effect, social data stays in memory while playtime and teleport preferences use the local files. RabbitMQ remains configurable for multi-proxy chat. Runtime files are separate from operator configuration.

## Fabric settings

Moonbase accepts the existing `config/FabricProxy-Lite.toml` settings and `FABRIC_PROXY_*` environment variables. For the forwarding secret, Moonbase checks `VELOCITY_FORWARDING_SECRET`, `FABRIC_PROXY_SECRET`, `FABRIC_PROXY_SECRET_FILE`, then the legacy TOML file. Choose one forwarding mod per server.

| TOML setting | Environment override | Default | Behavior |
| --- | --- | --- | --- |
| `hackOnlineMode` | `FABRIC_PROXY_HACK_ONLINE_MODE` | `true` | Delegate authentication to Velocity even if the Fabric backend runs with `online-mode=true` |
| `hackEarlySend` | `FABRIC_PROXY_HACK_EARLY_SEND` | `false` | Resolve the forwarded UUID and profile before other mods' login-query callbacks |
| `hackMessageChain` | `FABRIC_PROXY_HACK_MESSAGE_CHAIN` | `false` | Use FabricProxy-Lite's unsigned chat compatibility mode. Leave this off to preserve native player signatures |
| `disconnectMessage` | `FABRIC_PROXY_DISCONNECT_MESSAGE` | `This server requires you to connect with Velocity.` | Message shown to clients that connect directly |

Fabric includes Vanilla Permissions. Install a compatible Fabric Permissions API provider such as LuckPerms on the backend to configure `minecraft.*` permissions and selector metadata. The permissions apply to vanilla command nodes, selectors, operator blocks, NBT, the debug stick and chart, admin feedback, and the vanilla bypasses. The Fabric jar also includes the client gamemode switcher integration and the `/execute if permission`, `/execute feedback`, and `/execute oplevel` extensions. [Vanilla Permissions permission and metadata reference](https://modrinth.com/mod/vanilla-permissions)

## Commands

- Chat supports local and global channels, DMs, replies, persistent groups, invites, ignores, broadcasts, mentions, item and coordinate links, and social spy. Run `/socialspy` or `/spy` to toggle social spy, or add `on` or `off` to set it explicitly. Permission nodes start with `moonbase.`. Use `/moonbase help` for the chat commands available to your account.
- `/clearchat <channel>` clears chat on the current backend for a server-scoped channel or across the network for a global channel. Grant `moonbase.command.clearchat` to operators and `moonbase.bypass.chat_clear` to viewers who should keep their history. Set `chat.clear-lines` on Velocity to change how many blank lines it sends.
- Network player teleports include `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere`, and `/tpoffline`. The proxy switches the moving player to the destination backend before teleporting. `/back` can return to the origin of an Moonbase cross-server teleport during the same proxy session. Offline teleports use positions saved on the player's last backend.
- Accepted teleport requests, `/home`, and `/warp` check where the player will land. A destination inside blocks, in lava, fire, or a portal, outside the world border, or above a fall of more than three blocks is unsafe. The player then lands at the nearest safe spot within `teleport.safe-landing-radius` blocks and is told so, or the teleport is refused and nothing moves. A cross-server request is checked on the destination server before the player switches, and a player who arrives at an unsafe spot after the check returns to their original server. Creative and spectator players skip the check, and players who may fly start flying instead of falling. Staff commands such as `/tp` and `/tppos` go exactly where they are told.
- Teleports between servers follow per-server rules and a compatibility check. Velocity refuses a teleport the player's client could not complete before the switch starts, and the player stays where they are with the reason in chat. See [Teleports between servers](#teleports-between-servers).
- Requests include `/tpa`, `/tpahere`, `/tpaall`, `/tpaccept`, `/tpdeny`, and `/tpacancel`. Run `/tpauto` to toggle auto-accepting requests or `/tptoggle` to switch between allowing and blocking player-targeted teleports. Add `on` or `off` to set either preference explicitly. `/tpo` and `/tpohere` can override teleport opt-out. Both preferences persist across reconnects and restarts.
- `/tppos` takes absolute or tilde coordinates, optional yaw and pitch, and an optional world. `/top`, `/bottom`, and `/jump` find a landing above a solid block. Backends also handle `/world`, `/bed`, `/spawn`, homes, and warps, including `/renamehome` and `/warpinfo`. Saved homes, warps, and spawn are scoped to each backend.
- `/playtime` shows total connected time and the breakdown by backend. `/playtime [player] [server]` can filter the result. `/seen <player>` shows online status or the last backend and logout time. Velocity owns network totals and checkpoints them every 30 seconds. Proxies that share a MariaDB database share totals and last-seen records. A standalone server tracks its own sessions. Tracking starts when the new version is installed.
- `/playtimetop [server] [page]`, or `/ptop`, ranks players by total playtime, or by playtime on one server. Each page lists `utilities.playtime-top-page-size` players and ends with your own rank. With MariaDB, the ranking covers every proxy's stored totals and this proxy's unsaved time.
- `/mail send <player> <message>` leaves a letter for any player who has played before, online or not. `/mail` or `/mail read [page]` lists your letters, newest last, and marks them read. `/mail clear` deletes all of them, `/mail clear read` the ones you have read, and `/mail clear <number>` one. Players hear about unread mail when they join and about new mail while online. Mail follows the private-message rules: mutes, link permissions, `/ignore`, and `/dmtoggle` all apply. With MariaDB, proxies share mailboxes; otherwise mail is stored in `mail.properties` in Moonbase's data folder. Standalone servers keep their own mail.
- `/suicide` kills the player, the same way `/kill` does.
- Scheduled announcements send operator messages to everyone at a fixed interval. Velocity sends them across the network from the `announcements` section of `config.yml`, and standalone servers from `announcements.` settings in `config.properties`. See [Announcements](#announcements).
- Additional utilities include `/list`, `/ping`, `/whois`, `/getpos`, `/compass`, `/depth`, `/serverinfo`, `/fly`, `/speed`, `/heal`, `/feed`, `/rest`, `/repair`, `/extinguish`, `/gamemode`, `/time`, `/weather`, `/item`, `/give`, `/itemdb`, `/itemname`, `/itemlore`, `/exp`, `/enchant`, `/more`, `/hat`, self-only `/clearinventory`, workstations, read-only local `/invsee`, and block-placement `/unlimited`.
- Velocity handles `/vanish` across server switches and `/sudo` on the target's current backend. `/sudo` uses the target's backend permissions and honors `moonbase.sudo.exempt`. `moonbase.vanish.see` grants visibility.
- Moonbase uses LibertyBans for custom chat delivery checks. Manage server discipline in LibertyBans.

Player utility permissions are named `moonbase.command.<command>`. Use `moonbase.command.playtime.others` to inspect another player's playtime, `moonbase.command.tp.others` to move one player to another, and `moonbase.command.back.death` to record death locations. Every player command has a consistent `/moonbase:<command>` form across platforms. Use it when another plugin or vanilla owns the short name, such as `/moonbase:tp` or `/moonbase:give`. `/gc` is an alias for group chat. Commands also accept short aliases, such as `/gm`, `/v`, `/xp`, `/i`, `/ci`, `/fix`, `/s`, `/otp`, and `/m`. `/gmc`, `/gms`, `/gma`, and `/gmsp` set a game mode directly, `/gmt` toggles between survival and creative, and `/sun` and `/rain` set the weather. Channel names and aliases cannot reuse a command alias.

Moonbase replaces these vanilla commands for players: `gamemode`, `give`, `time`, `weather`, `clear`, `xp`, `enchant`, `tp` (and `teleport`), and `list`. Vanilla stays available as `/minecraft:<command>` on every platform, including its selectors such as `@a`. The console, command blocks, and datapack functions always run vanilla, including functions a player runs with `/function` or `execute as`. Set `utilities.vanilla-overrides` in Velocity's `config.yml` to choose the commands, and `utilities.server-vanilla-overrides` to replace that list for individual servers, for example `creative: [gamemode]` or `minigames: []`. Standalone servers use `vanilla-overrides` in `config.properties`, a comma-separated list. A player without the Moonbase permission for a command gets vanilla's version. `/moonbase:<command>` always runs Moonbase's version, including on servers that leave the short name to vanilla.

Player commands accept a target after their own arguments, for example `/heal Steve`, `/gamemode creative St`, `/fly *`, or `/give * diamond 5`. A target can be a name, a prefix that matches one player you can see, `@s` or `@p` for yourself, or `*` for everyone online. When a command targets several players, you get one reply for each outcome, such as "Healed 3 players.", and each other player gets their own message. A player someone else targets gets a `-received` message, such as `gamemode-complete-received`, worded for them. The `target-count` key in the `backend` section sets the plain-text wording of the count. Targeting someone else needs `moonbase.command.<command>.others`, and `*` also needs `moonbase.command.<command>.all`. Commands with targets are `gamemode`, `heal`, `feed`, `rest`, `extinguish`, `fly`, `god`, `clearinventory`, `speed`, `walkspeed`, `flyspeed`, `exp`, and `give`. Commands show their argument names and suggest players you can see, your homes, permitted warps, items, enchantments, worlds, and fixed choices such as game modes. Use `/serverinfo` for Java heap information. Utility commands are available to in-game players. Linked server utility replies use the `backend` section of the proxy's `messages.yml`. Each utility command has its own success and failure keys in that section. Teleport arrivals accept `<coords>` and `<world>`, and messages for changed settings accept `<new>`, and `itemname-cleared` accepts `<old>`.

## Utility settings

The `utilities` section of Velocity's `config.yml` configures the utility commands on the proxy and every linked server. Standalone servers use the same settings in `config.properties`, with nested names joined by dots, such as `teleport.delay-seconds=3`, comma-separated lists, and `\n` between `motd` or `rules` lines.

| Setting | Default | Behavior |
| --- | --- | --- |
| `disabled-commands` | none | Utility commands players cannot use or see. Naming a command also disables its aliases and its `/moonbase:` name |
| `teleport.request-timeout-seconds` | `60` | How long a teleport request waits for an answer |
| `teleport.delay-seconds` | `0` | Warmup before `/home`, `/warp`, `/spawn`, `/bed`, `/back`, and accepted teleport requests move a player |
| `teleport.cancel-on-move` | `true` | Cancel the warmup when the player walks away. Jumping in place and looking around are allowed |
| `teleport.cooldown-seconds` | `0` | Wait between those teleports |
| `teleport.back-on-death` | `true` | Let `/back` return to a death location for players with `moonbase.command.back.death` |
| `teleport.safe-landing` | `true` | Check where accepted teleport requests, `/home`, and `/warp` land, and move players away from unsafe spots |
| `teleport.safe-landing-radius` | `3` | How far, in blocks from 0 to 16, to look for a safe spot. `0` only accepts the destination itself |
| `homes.default-limit` | `3` | Homes each player can set |
| `homes.limits` | none | Named tiers, such as `vip: 5`. Grant `moonbase.homes.<tier>` for a tier's limit. Standalone servers write `homes.limit.vip=5` |
| `homes.bed-or-spawn-fallback` | `true` | With no homes, `/home` goes to the player's bed, then spawn. Set `false` to report that they have no homes |
| `warps.per-warp-permissions` | `false` | Require `moonbase.warps.<name>` to use, list, or inspect each warp |
| `near-radius` | `200` | How far `/near` looks for players, in blocks |
| `max-walk-speed`, `max-fly-speed` | `10` | Highest speed, from 1 to 10, that `/speed`, `/walkspeed`, and `/flyspeed` accept |
| `max-item-amount` | `64` | Most items `/item` and `/give` hand out at once, up to 2304 |
| `item-blacklist` | none | Item IDs, such as `bedrock`, that `/item` and `/give` refuse |
| `repair-enchanted` | `true` | Let `/repair` fix enchanted items |
| `motd`, `rules` | a welcome line, none | MiniMessage lines for `/motd` and `/rules`. `<name>` is the player's name |
| `motd-on-join` | `false` | Show the motd when a player joins the network or a standalone server |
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

The compatibility check prevents a failed switch that would send the player to the title screen. Each linked backend reports, with its regular configuration requests, the modded blocks, items, entities, menus, particles, effects, data components, and command argument types a client needs, with the version of each mod that adds them. Velocity allows a teleport only when the destination needs nothing the origin server lacks, because a client on the origin already has that content. It then pings the destination as the player's game version and refuses the teleport if the server reports another version. Servers with ViaVersion that accept that version pass. Paper and Purpur report no modded content. A backend that has not sent a report, such as one that is still starting, runs an older Moonbase, or is not linked, is refused.

Refusals happen before anything moves. A `/tpa` that could not complete is not sent at all, and an accepted request is checked again in case a player has changed servers. If the destination still rejects the player during the switch, Moonbase keeps them on, or returns them to, the server they came from and shows the destination's reason. A client that disconnects itself, rather than being kicked by the server, cannot be kept connected. The compatibility check exists to prevent that case. Messages use the `cross-server-*`, `teleport-connect-failed`, and `teleport-kicked` keys in the `backend` section of `messages.yml`.

## Announcements

Velocity's `announcements` section and the standalone `announcements.` settings work the same way. Linked servers leave announcements to Velocity.

| Setting | Default | Behavior |
| --- | --- | --- |
| `enabled` | `false` | Send announcements |
| `interval-seconds` | `300` | Time between announcements, from 10 to 86400 |
| `order` | `sequential` | `sequential`, or `random`, which never repeats the last announcement while there are others |
| `min-players` | `1` | Skip an announcement while fewer players are online |
| `prefix` | `[Announcement]` in gold | Inserted where the format says `<prefix>` |
| `format` | `<prefix><message>` | How each line is shown. It must contain `<message>` |
| `messages` | none | The announcements |

On Velocity, each entry of `messages` is either text or a mapping with `text` and any of `prefix`, `format`, and `servers`. A `prefix` or `format` there replaces the section's for that announcement, and `servers` sends it only to players on those servers. An announcement nobody would receive is skipped in favor of the next. A YAML block scalar (`|-`) gives an announcement several lines:

```yaml
announcements:
  enabled: true
  interval-seconds: 600
  messages:
    - '<gray>Read the rules with <white>/rules</white>.</gray>'
    - text: |-
        <gray>Vote for us to earn rewards!</gray>
        <aqua>example.com/vote</aqua>
      prefix: '<green>[Vote]</green> '
    - text: '<gray>PvP is enabled in this world.</gray>'
      servers: [survival]
```

Standalone servers number their announcements and send them in number order:

```properties
announcements.enabled=true
announcements.message.1=<gray>Read the rules with <white>/rules</white>.</gray>
announcements.message.2=<gray>Vote for us to earn rewards!</gray>\n<aqua>example.com/vote</aqua>
announcements.message.2.prefix=<green>[Vote]</green>\u0020
```

The prefix, format, and announcement text are MiniMessage. `<player>`, `<server>`, and `<online>` insert the recipient's name, their server, and the number of players they can see online as plain text. Standalone servers leave `<server>` empty. `/moonbase reload` applies changes, and a shorter interval takes effect right away.

## Standalone servers

Omit the Moonbase link environment variables. The server creates a local `config.properties`. Set `message.<key>` in that file to customize replies and standalone chat formats. Use `/moonbase reload` after editing the file. Chat channels, DMs, groups, ignores, and social spy operate within that server. Velocity shares those features across linked servers and owns network routes and LibertyBans delivery checks.

## Verification scope

Local smoke tests used simulated clients through Velocity. They verified chat, TPA, `/playtime`, and `/seen` on Paper/Purpur, Fabric, Forge, and NeoForge. The Paper–Fabric 26.3 run also covered signed-command cancellation, social spy, vanish, teleport opt-out, cross-server `/back`, and offline teleport into an empty backend. The Fabric 26.4 run used a single backend through Velocity. The Forge test used Forge 66.1.11 with Proxy Compatible Forge 1.3.1. The NeoForge test used Moonbase’s built-in forwarding. Standalone Paper and Fabric 26.3 runs covered playtime, logout lookup, local teleport commands, saved homes, and item and world utilities.

Standalone offline-mode dedicated servers tested the per-minor jars on each loader's release builds. A test client joined each server and ran 20 utility commands, and a test-only mod force-applied every Moonbase mixin. Fabric, Forge, and NeoForge passed on 26.1, 26.1.1, 26.1.2, 26.2, 26.3, and 26.4, and the Paper jar passed on 26.1.2, 26.2, 26.3, and 26.4. The 26.4 runs also loaded a data-pack function that uses `/tp`, `/teleport`, and `/list`. Forge 26.4 used 67.0.0 and NeoForge 26.4 used 26.4.0.4-beta and 26.4.0.9-beta. The Forge 26.2 run used 65.1.6, because Forge 65.1.7 fails to start a dedicated server even without mods. Paper 26.1.1 (build 29) fails to create a world even without plugins, so use Paper 26.1.2 or later. A longer Fabric 26.4 run compared an op and a non-op player, the console, data-pack functions, `/reload`, and server-side suggestions against the same server without Moonbase. Vanilla results and function loading matched, and a Prism Launcher 26.4 client joined and received the command tree for both permission levels.

Real Prism Launcher clients authenticated through Velocity with profile-key enforcement enabled. They verified signed-command cancellation on Paper 26.3 and signed-command rewriting on Paper 26.3, Fabric 26.3, and Fabric 26.4. The Paper–Fabric 26.3 network also verified cross-server TPA, `/back`, activity tracking, and vanish in the client tab list. Paper's read-only `/invsee` and Fabric's unlimited-block placement were checked in-game. A controlled test reproduced global chat loss during the Velocity configuration phase. The same message arrived once after the phase completed with Moonbase’s per-connection buffer. With TAB 6.2.1 on the proxy, a remote vanished player stayed out of the observer’s global tab list across a backend switch and reappeared on unvanish.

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
