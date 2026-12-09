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

The configuration endpoint sends authenticated backend settings and templates. Velocity keeps database credentials and proxy-only settings locally. Keep the endpoint on a private interface or put an HTTPS reverse proxy in front of it. Fabric and NeoForge use the existing Velocity forwarding secret separately from Apolune's link secret. Configure native forwarding on Paper/Purpur and Proxy Compatible Forge on Forge.

`/apolune reload` updates templates and supported settings. Updates insert missing YAML keys without replacing existing values or comments. Backends fetch the updated settings automatically. Chat and player notification formats support `<apolune_prefix>` alongside LuckPerms' `<prefix>` and `<suffix>`. Set command feedback's `formats.response-prefix` to an empty string to omit it.

For a single proxy, groups, invites, player channel preferences, and ignores use the local state file by default. MariaDB and RabbitMQ remain configurable for deployments that need them. Runtime files are separate from operator configuration.

## Commands

- Chat supports local and global channels, DMs, replies, persistent groups, invites, ignores, broadcasts, mentions, item and coordinate links, and `/socialspy`. Permission nodes start with `apolune.`. Use `/apolune help` for the chat commands available to your account.
- Network player teleports include `/tp`, `/tphere`, `/tpall`, `/tpo`, `/tpohere`, and `/tpoffline`. The proxy switches the moving player to the destination backend before teleporting. `/back` can return to the origin of an Apolune cross-server teleport during the same proxy session. Offline teleports use positions saved on the player's last backend.
- Requests include `/tpa`, `/tpahere`, `/tpaall`, `/tpaccept`, `/tpdeny`, `/tpacancel`, `/tpauto`, and `/tptoggle`. `/tpauto on` auto-accepts requests. `/tptoggle off` opts out of player-targeted teleports, with `/tpo` and `/tpohere` reserved for overrides. Both preferences persist across reconnects and restarts.
- `/tppos` takes absolute or tilde coordinates, optional yaw and pitch, and an optional world. `/top`, `/bottom`, and `/jump` find a landing above a solid block. Backends also handle `/world`, `/bed`, `/spawn`, homes, and warps, including `/renamehome` and `/warpinfo`. Saved homes, warps, and spawn are scoped to each backend.
- `/playtime` shows total connected time and the breakdown by backend. `/playtime [player] [server]` can filter the result. `/seen <player>` shows online status or the last backend and logout time. Velocity owns network totals and checkpoints them every 30 seconds. A standalone server tracks its own sessions. Tracking starts when the new version is installed.
- Additional utilities include `/list`, `/ping`, `/whois`, `/getpos`, `/compass`, `/depth`, `/gc`, `/fly`, `/speed`, `/heal`, `/feed`, `/rest`, `/repair`, `/extinguish`, `/gamemode`, `/time`, `/weather`, `/item`, `/give`, `/itemdb`, `/itemname`, `/itemlore`, `/exp`, `/enchant`, `/more`, `/hat`, self-only `/clearinventory`, workstations, read-only local `/invsee`, and block-placement `/unlimited`.
- Velocity handles `/vanish` across server switches and `/sudo` on the target's current backend. `/sudo` uses the target's backend permissions and honors `apolune.sudo.exempt`. `apolune.vanish.see` grants visibility.
- Apolune uses LibertyBans for custom chat delivery checks. Manage server discipline in LibertyBans.

Player utility permissions are named `apolune.command.<command>`. Use `apolune.command.playtime.others` to inspect another player's playtime, `apolune.command.tp.others` to move one player to another, and `apolune.command.back.death` to record death locations. On modded standalone servers, use the `apolune:` prefix where a vanilla command already owns the unqualified name, such as `/apolune:tp` or `/apolune:give`. The `/tele` alias also works for Apolune's `/tp`. Utility commands are available to in-game players. Linked server utility replies use the `backend` section of the proxy's `messages.yml`.

## Standalone servers

Omit the Apolune link environment variables. The server creates a local `config.properties` with its utility settings and uses vanilla chat. Set `message.<key>` in that file to customize utility replies. Use the proxy's `messages.yml` for template keys. Standalone utilities include local teleport requests, playtime, and vanish. The shared chat state and routing require Velocity.

## Verification scope

Local smoke tests used simulated clients through Velocity. They verified chat, TPA, `/playtime`, and `/seen` on Paper/Purpur, Fabric, Forge, and NeoForge. The Paper–Fabric 26.3 run also covered signed-command cancellation, social spy, vanish, teleport opt-out, cross-server `/back`, and offline teleport into an empty backend. The Fabric 26.4 run used a single backend through Velocity. The Forge test used Forge 66.1.11 with Proxy Compatible Forge 1.3.1. The NeoForge test used Apolune’s built-in forwarding. Standalone Paper and Fabric 26.3 runs covered playtime, logout lookup, local teleport commands, saved homes, and item and world utilities.

Apolune includes signed-command cancellation and rewriting for backend commands. SignedVelocity's optional client warning suppression is outside this build. The test network used local offline accounts, so the real online-mode key exchange still needs a staging run.

## Source reuse

Apolune is GPL-3.0-or-later. See [LICENSE](LICENSE).

- [tkChat](https://github.com/thaddeuskkr/tkChat) supplies the shared chat model, delivery, formatting and storage. See [the tkChat notice](LICENSE-tkChat).
- [FabricProxy-Lite](https://github.com/OKTW-Network/FabricProxy-Lite) supplies the modern forwarding implementation pattern. See [the FabricProxy-Lite notice](LICENSE-FabricProxy-Lite).
- [Vanilla Permissions](https://github.com/DrexHD/VanillaPermissions) supplies the Fabric vanilla-command predicate approach. See [the Vanilla Permissions notice](LICENSE-VanillaPermissions).
- [SignedVelocity](https://github.com/4drian3d/SignedVelocity) supplies the approach for forwarding signed-input decisions while processing the original packet on the backend.
- [Essential Commands](https://github.com/John-Paul-R/Essential-Commands) and [EssentialsX](https://github.com/EssentialsX/Essentials) are behavioral references for the utility commands.
