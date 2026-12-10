# Apolune

Apolune combines server utilities and tkChat's server-authored chat with a Velocity plugin and a server-side jar for each backend. This is an alpha build.

| Platform | Minecraft target |
| --- | --- |
| Velocity | 4.3.2 or a compatible newer build |
| Paper and Purpur | 26.3, using the same jar |
| Fabric | Separate 26.3 and 26.4 jars with matching Fabric API |
| Forge | 26.3 |
| NeoForge | 26.3 |

Build with Java 25 and `./gradlew check releaseArtifacts`. Runtime jars are staged in `build/releases`. Upgrade Velocity and its linked backend jars together to keep the network command protocol compatible. GitHub Actions builds each target in a separate matrix job and attaches the combined runtime jars to successful CI runs.

## Velocity network

1. Put Apolune, LuckPerms, and LibertyBans in Velocity's `plugins` directory. Put the matching Apolune jar in each backend's `plugins` or `mods` directory.
2. Enable Velocity modern player forwarding and authenticate players at Velocity. Keep the backend listeners private and set backend `online-mode=false` in this setup. Use Paper/Purpur's native modern forwarding on those servers. Forge deployments use Proxy Compatible Forge. Apolune provides modern forwarding on Fabric and NeoForge.
3. Configure Apolune on Velocity in `plugins/apolune/config.yml` and `messages.yml`. Enable `backend-link.enabled`. Set its bind address to an interface reachable by your backend servers. The default loopback address works when all processes share the same host.
4. Set the same random `APOLUNE_LINK_SECRET` (at least 32 bytes) on Velocity and each backend. Set `APOLUNE_PROXY_URL` to the configuration endpoint origin on the backend, for example `http://127.0.0.1:25765`. Set `APOLUNE_BACKEND_ID` to the matching name in Velocity's `[servers]`. Fabric and NeoForge also need `VELOCITY_FORWARDING_SECRET` set to the modern forwarding secret from Velocity.
5. Restart the processes. Backend startup and config refresh work with zero connected players. Configure network chat permissions in LuckPerms, including `apolune.channel.local.send`, `apolune.channel.local.receive`, `apolune.channel.global.send`, and `apolune.channel.global.receive` for players who should use those channels.

For TAB's global player list, install [TAB](https://modrinth.com/plugin/tab-was-taken) on Velocity and enable its `global-playerlist` feature. Apolune reports network vanish directly to TAB 6.2.1, so the vanish hook works without TAB-Bridge. Paper and Purpur publish the standard Bukkit `vanished` metadata for backend plugins.

To hide Minecraft's unsecured chat warning on first login and after backend switches, install PacketEvents 2.15.0 or later in Velocity's `plugins` directory and set `chat.suppress-unsecured-chat-warning: true` in Apolune's `config.yml`. If PacketEvents is already running, apply the setting with `/apolune reload`. This changes the flag Minecraft uses to decide whether to show the warning. Apolune chat is still server-authored. [PacketEvents for Velocity](https://modrinth.com/plugin/packetevents/version/ilvasJzS)

The configuration endpoint sends authenticated backend settings and templates. Velocity keeps database credentials and proxy-only settings locally. Keep the endpoint on a private interface or put an HTTPS reverse proxy in front of it. Fabric and NeoForge use the existing Velocity forwarding secret separately from Apolune's link secret. Configure native forwarding on Paper/Purpur and Proxy Compatible Forge on Forge.

`/apolune reload` updates templates and supported settings. Updates insert missing YAML keys without replacing existing values or comments. Backends fetch the updated settings automatically. Chat and player notification formats support `<apolune_prefix>` alongside LuckPerms' `<prefix>` and `<suffix>`. Set command feedback's `formats.response-prefix` to an empty string to omit it.

For a single proxy, groups, invites, player channel preferences, ignores, playtime, last-seen records, and teleport preferences use local files by default. Set `mariadb.enabled` to keep all of them in MariaDB, which lets several proxies share them. On its first start with MariaDB, Velocity imports `player-activity.properties` and `teleport-preferences.properties` and renames each with an `.imported` suffix. If `mariadb.fallback-to-memory` takes effect, social data stays in memory while playtime and teleport preferences use the local files. RabbitMQ remains configurable for multi-proxy chat. Runtime files are separate from operator configuration.

## Fabric settings

Apolune accepts the existing `config/FabricProxy-Lite.toml` settings and `FABRIC_PROXY_*` environment variables. For the forwarding secret, Apolune checks `VELOCITY_FORWARDING_SECRET`, `FABRIC_PROXY_SECRET`, `FABRIC_PROXY_SECRET_FILE`, then the legacy TOML file. Choose one forwarding mod per server.

| TOML setting | Environment override | Default | Behavior |
| --- | --- | --- | --- |
| `hackOnlineMode` | `FABRIC_PROXY_HACK_ONLINE_MODE` | `true` | Delegate authentication to Velocity even if the Fabric backend runs with `online-mode=true` |
| `hackEarlySend` | `FABRIC_PROXY_HACK_EARLY_SEND` | `false` | Resolve the forwarded UUID and profile before other mods' login-query callbacks |
| `hackMessageChain` | `FABRIC_PROXY_HACK_MESSAGE_CHAIN` | `false` | Use FabricProxy-Lite's unsigned chat compatibility mode. Leave this off to preserve native player signatures |
| `disconnectMessage` | `FABRIC_PROXY_DISCONNECT_MESSAGE` | `This server requires you to connect with Velocity.` | Message shown to clients that connect directly |

Fabric includes Vanilla Permissions. Install a compatible Fabric Permissions API provider such as LuckPerms on the backend to configure `minecraft.*` permissions and selector metadata. The permissions apply to vanilla command nodes, selectors, operator blocks, NBT, the debug stick and chart, admin feedback, and the vanilla bypasses. The Fabric jar also includes the client gamemode switcher integration and the `/execute if permission`, `/execute feedback`, and `/execute oplevel` extensions. [Vanilla Permissions permission and metadata reference](https://modrinth.com/mod/vanilla-permissions)

## Commands

- Chat supports local and global channels, DMs, replies, persistent groups, invites, ignores, broadcasts, mentions, item and coordinate links, and social spy. Run `/socialspy` or `/spy` to toggle social spy, or add `on` or `off` to set it explicitly. Permission nodes start with `apolune.`. Use `/apolune help` for the chat commands available to your account.
- `/clearchat <channel>` clears chat on the current backend for a server-scoped channel or across the network for a global channel. Grant `apolune.command.clearchat` to operators and `apolune.bypass.chat_clear` to viewers who should keep their history. Set `chat.clear-lines` on Velocity to change how many blank lines it sends.
- Network player teleports include `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere`, and `/tpoffline`. The proxy switches the moving player to the destination backend before teleporting. `/back` can return to the origin of an Apolune cross-server teleport during the same proxy session. Offline teleports use positions saved on the player's last backend.
- Requests include `/tpa`, `/tpahere`, `/tpaall`, `/tpaccept`, `/tpdeny`, and `/tpacancel`. Run `/tpauto` to toggle auto-accepting requests or `/tptoggle` to switch between allowing and blocking player-targeted teleports. Add `on` or `off` to set either preference explicitly. `/tpo` and `/tpohere` can override teleport opt-out. Both preferences persist across reconnects and restarts.
- `/tppos` takes absolute or tilde coordinates, optional yaw and pitch, and an optional world. `/top`, `/bottom`, and `/jump` find a landing above a solid block. Backends also handle `/world`, `/bed`, `/spawn`, homes, and warps, including `/renamehome` and `/warpinfo`. Saved homes, warps, and spawn are scoped to each backend.
- `/playtime` shows total connected time and the breakdown by backend. `/playtime [player] [server]` can filter the result. `/seen <player>` shows online status or the last backend and logout time. Velocity owns network totals and checkpoints them every 30 seconds. Proxies that share a MariaDB database share totals and last-seen records. A standalone server tracks its own sessions. Tracking starts when the new version is installed.
- Additional utilities include `/list`, `/ping`, `/whois`, `/getpos`, `/compass`, `/depth`, `/serverinfo`, `/fly`, `/speed`, `/heal`, `/feed`, `/rest`, `/repair`, `/extinguish`, `/gamemode`, `/time`, `/weather`, `/item`, `/give`, `/itemdb`, `/itemname`, `/itemlore`, `/exp`, `/enchant`, `/more`, `/hat`, self-only `/clearinventory`, workstations, read-only local `/invsee`, and block-placement `/unlimited`.
- Velocity handles `/vanish` across server switches and `/sudo` on the target's current backend. `/sudo` uses the target's backend permissions and honors `apolune.sudo.exempt`. `apolune.vanish.see` grants visibility.
- Apolune uses LibertyBans for custom chat delivery checks. Manage server discipline in LibertyBans.

Player utility permissions are named `apolune.command.<command>`. Use `apolune.command.playtime.others` to inspect another player's playtime, `apolune.command.tp.others` to move one player to another, and `apolune.command.back.death` to record death locations. Every player command has a consistent `/apolune:<command>` form across platforms. Use it when another plugin or vanilla owns the short name, such as `/apolune:tp` or `/apolune:give`. `/gc` is an alias for group chat. Commands also accept the EssentialsX aliases, such as `/gm`, `/v`, `/xp`, `/i`, `/ci`, `/fix`, `/s`, `/otp`, and `/m`. `/gmc`, `/gms`, `/gma`, and `/gmsp` set a game mode directly, `/gmt` toggles between survival and creative, and `/sun` and `/rain` set the weather. Channel names and aliases cannot reuse a command alias.

Apolune replaces these vanilla commands for players, EssentialsX style: `gamemode`, `give`, `time`, `weather`, `clear`, `xp`, `enchant`, `tp` (and `teleport`), and `list`. Vanilla stays available as `/minecraft:<command>` on every platform, including its selectors such as `@a`. The console, command blocks, and datapack functions always run vanilla. Set `utilities.vanilla-overrides` in Velocity's `config.yml` to choose the commands, and `utilities.server-vanilla-overrides` to replace that list for individual servers, for example `creative: [gamemode]` or `minigames: []`. Standalone servers use `vanilla-overrides` in `config.properties`, a comma-separated list. A player without the Apolune permission for a command gets vanilla's version. `/apolune:<command>` always runs Apolune's version, including on servers that leave the short name to vanilla.

Player commands accept an EssentialsX-style target after their own arguments, for example `/heal Steve`, `/gamemode creative St`, `/fly *`, or `/give * diamond 5`. A target can be a name, a prefix that matches one player you can see, `@s` or `@p` for yourself, or `*` for everyone online. Targeting someone else needs `apolune.command.<command>.others`, and `*` also needs `apolune.command.<command>.all`. Commands with targets are `gamemode`, `heal`, `feed`, `rest`, `extinguish`, `fly`, `god`, `clearinventory`, `speed`, `walkspeed`, `flyspeed`, `exp`, and `give`. Use `/serverinfo` for Java heap information. Utility commands are available to in-game players. Linked server utility replies use the `backend` section of the proxy's `messages.yml`. Each utility command has its own success and failure keys in that section. Teleport arrivals accept `<coords>` and `<world>`, and messages for changed settings accept `<old>` and `<new>`.

## Standalone servers

Omit the Apolune link environment variables. The server creates a local `config.properties`. Set `message.<key>` in that file to customize replies and standalone chat formats. Use `/apolune reload` after editing the file. Chat channels, DMs, groups, ignores, and social spy operate within that server. Velocity shares those features across linked servers and owns network routes and LibertyBans delivery checks.

## Verification scope

Local smoke tests used simulated clients through Velocity. They verified chat, TPA, `/playtime`, and `/seen` on Paper/Purpur, Fabric, Forge, and NeoForge. The Paper–Fabric 26.3 run also covered signed-command cancellation, social spy, vanish, teleport opt-out, cross-server `/back`, and offline teleport into an empty backend. The Fabric 26.4 run used a single backend through Velocity. The Forge test used Forge 66.1.11 with Proxy Compatible Forge 1.3.1. The NeoForge test used Apolune’s built-in forwarding. Standalone Paper and Fabric 26.3 runs covered playtime, logout lookup, local teleport commands, saved homes, and item and world utilities.

Real Prism Launcher clients authenticated through Velocity with profile-key enforcement enabled. They verified signed-command cancellation on Paper 26.3 and signed-command rewriting on Paper 26.3, Fabric 26.3, and Fabric 26.4. The Paper–Fabric 26.3 network also verified cross-server TPA, `/back`, activity tracking, and vanish in the client tab list. Paper's read-only `/invsee` and Fabric's unlimited-block placement were checked in-game. A controlled test reproduced global chat loss during the Velocity configuration phase. The same message arrived once after the phase completed with Apolune’s per-connection buffer. With TAB 6.2.1 on the proxy, a remote vanished player stayed out of the observer’s global tab list across a backend switch and reappeared on unvanish.

## Source reuse

Apolune is GPL-3.0-or-later. See [LICENSE](LICENSE).

- tkChat supplies the shared chat model, delivery, formatting, and storage. [tkChat](https://github.com/thaddeuskkr/tkChat)
- FabricProxy-Lite supplies the modern forwarding implementation pattern. [FabricProxy-Lite](https://github.com/OKTW-Network/FabricProxy-Lite)
- Vanilla Permissions supplies the Fabric permissions implementation. [Vanilla Permissions](https://github.com/DrexHD/VanillaPermissions)
- [SignedVelocity](https://github.com/4drian3d/SignedVelocity) supplies the approach for forwarding signed-input decisions while processing the original packet on the backend.
- [Essential Commands](https://github.com/John-Paul-R/Essential-Commands) and [EssentialsX](https://github.com/EssentialsX/Essentials) are behavioral references for the utility commands. Default replies for commands shared with EssentialsX adapt the wording of its GPL-3.0 `messages.properties`.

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
