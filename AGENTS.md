# Repository guidance for coding agents

Keep `README.md` focused on installation, operator settings, commands, permissions, and player-visible behavior. Use this file to maintain the implementation and build.

## Start with the repository

- Read the owning implementation, bundled templates, and related tests before editing. Preserve unrelated changes and use existing policy and platform helpers.
- Use Java 25 and the checked-in Gradle wrapper. Utility and chat implementations are Java. Keep platform APIs in their adapters and policy in shared code.
- Check the current upstream API and artifact for the target you are editing. A successful compile verifies an API surface. Record dedicated-server and real-client verification separately.

## Module layout

| Path | Owns |
| --- | --- |
| `core` | Platform-neutral chat routing, policy, social models, and repository contracts |
| `velocity` | Proxy commands, configuration authority, chat delivery, LuckPerms and LibertyBans, network teleports, vanish, player activity, and transport |
| `backend-common` | Utility commands and persistence, authenticated link configuration and action frames, and shared teleport logic |
| `minecraft-common` | Native Minecraft utility, signed-input, and visibility adapters shared by mod loaders, with version-specific sources |
| `paper-platform` | Paper and Purpur lifecycle, chat bridge, and world and inventory operations |
| `fabric-platform` | Shared Fabric build and adapter, modern forwarding, and vanilla command permission predicates |
| `paper-targets`, `fabric-targets`, `forge-targets`, `neoforge-targets` | Lightweight Gradle project directories grouped by platform |
| `forge-platform`, `neoforge-platform` | Loader-specific initialization, payloads, and forwarding integration |
| `placeholder-bridge` | Backend placeholder resolution and its wire protocol |

## Proxy and backend ownership

- Velocity is the authority for linked installations. It owns chat routes and network permissions, config and template distribution, network commands, playtime, and last-seen data. Linked backends apply authorized game-thread operations and keep backend-local homes, warps, spawn, and logout positions.
- Standalone backends load their local `config.properties`, track local sessions, and use the shared standalone chat commands. Linked backends fetch configuration even with zero players connected.
- Keep Velocity's network command set and backend registration in sync. Update `UtilityCommands`, `ChatCommandNames`, and the proxy dispatcher when adding an alias. Describe a new command's arguments in `CommandSyntax`; every platform builds its Brigadier argument names and suggestions from it through `CommandTree`. A command whose first argument picks a subcommand with its own arguments goes in `CommandSyntax.BRANCHES`, and one whose first argument names another command in `SUBCOMMANDS`; Velocity builds `/moonbase` from its registered commands instead. Never branch a vanilla override name such as `xp` or `time`: a subcommand literal would win the parse over the greedy vanilla node, so players routed to vanilla could no longer run it. Always expose the `moonbase:` command name. Vanilla names that Moonbase can take over are listed in `UtilityCommands.VANILLA_OVERRIDES`. Each backend keeps the vanilla command at `/minecraft:<name>`, routes players to Moonbase only when that server's `vanilla-overrides` setting includes the name, and passes every other source to vanilla. Velocity forwards bare `tp`, `teleport`, and `list` to the backend, arguments intact, when that server does not override them or the player lacks the Moonbase permission. The `moonbase:` name always runs Moonbase on every platform.
- Use `VelocityAccessController` and platform permission adapters. Keep explicit LuckPerms denials authoritative and preserve server contexts. Protect visibility in player lookup, suggestions, listing, chat, and activity queries.
- LibertyBans owns player moderation. Use its existing decision for custom chat delivery. The feature scope excludes moderation commands, economy, nicknames, random teleport, and scripting.

## Network, sessions, and persistence

- Keep signed input processing and proxy routing coordinated. Backends process original signed packets and suppress duplicate native output. Keep the linked chat output server-authored. Exercise cancellation and rewriting with an actual proxy and backend pair when changing the bridge.
- Authenticate backend configuration requests and action frames. Bind replies to the requesting player, backend connection, and request ID. Retain replay, size, timeout, and stale-connection checks.
- Preserve teleport consent and target visibility. Treat transfer and arrival as separate operations. Check connection identity before applying an arrival action or accepting its response. Keep rollback and previous-position updates consistent if a transfer fails.
- With MariaDB, Velocity keeps playtime, last-seen records, and teleport preferences in the shared database. Each proxy adds settled playtime as increments and tags every session with a token, so a late disconnect cannot end a newer session on another proxy. Records without a recent checkpoint count as offline.
- Track playtime at the active authority. Settle the previous backend session when a player switches, preserve UUID identity through name changes, and prevent a stale disconnect from ending a newer session. Keep disk writes atomic and exclude downtime when reopening activity data.
- Use game-thread access for world, player, or inventory mutations on backends. Keep proxy storage calls and network waiting off proxy event threads where feasible.

## Configuration and outputs

- Bundled operator defaults live in `velocity/src/main/resources/config.yml` and `messages.yml`. Add missing keys through the existing migration and preserve user values and comments. Keep reload transactional.
- `messages.yml` begins with `response-prefix`, which `ConfigLoader` reads into `AppConfig.Formats.responsePrefix` and keeps out of `ResponseMessages`. Chat formats stay in `config.yml`. Earlier versions kept the prefix in `config.yml` as `formats.response-prefix`; `YamlDefaults.readSettingsAndMessages` moves that value to the top of `messages.yml` unless `messages.yml` already has the key.
- Utility command settings are defined once in `UtilitySettings`, which validates them and owns their flat `config.properties` names. Mirror a new setting in `AppConfig.Utilities` and the `utilities` section of `config.yml`, and keep bundled map defaults empty so the key migration cannot restore entries an operator removed.
- Add player-facing utility templates under `backend` in `messages.yml` with matching standalone fallbacks. Use the shared response prefix, even for error messages. Standalone overrides use `message.<key>` in `config.properties`.
- Pass names and other player-controlled text as literal placeholders. Administrator templates and trusted formatting metadata may contain MiniMessage.
- Keep configuration separate from runtime state. Never commit populated server directories, databases, logs, or deployment secrets. Link and forwarding secrets belong in the deployment environment.

## Build targets and artifacts

| Target | Command | Output |
| --- | --- | --- |
| Velocity | `:velocity:shadowJar` | `Moonbase-Velocity-*.jar` |
| Paper and Purpur 26.1.1 and later | `:paper-platform:jar` | `Moonbase-Paper-*.jar` |
| Fabric 26.N | `:fabric-26.N:jar` | `Moonbase-Fabric-26.N-*.jar` |
| Forge 26.N | `:forge-26.N:jar` | `Moonbase-Forge-26.N-*.jar` |
| NeoForge 26.N | `:neoforge-26.N:jar` | `Moonbase-NeoForge-26.N-*.jar` |

Fabric, Forge, and NeoForge build one target per minor version (26.1 through 26.4). `gradle/platform-targets.json` lists them.

- Each mod-loader target builds against the first release of its minor version and accepts that minor's patch releases: `~26.N-` in `fabric.mod.json` and `[26.N,26.N+1)` in the Forge and NeoForge metadata. Its loader and API versions live in the `when` table of the shared platform build script. Paper builds against its oldest supported API and declares that `api-version`, so one jar serves later releases.
- Version-specific sources are layered in directories named for the first Minecraft release that needs them, such as `minecraft-common/src/26.1`, `26.3`, and `26.4`. A target compiles every layer up to its own version. A file in a newer layer replaces the file at the same relative path in older layers, as resolved by `versionedSources` in the root build. When a release changes vanilla code, put only the changed files in a new layer. Later targets pick it up automatically.
- Register a new backend build under its platform key in `gradle/platform-targets.json`. Create `<platform>-targets/<project-name>/.gitkeep` so the target directory exists in a clean checkout. Gradle names the project `:<project-name>` and uses the shared `<platform>-platform/build.gradle.kts`. The CI matrix reads the same manifest.
- Since 26.4 the server copies the command tree into parse and suggestion trees that accept only vanilla permission checks and test them against parse or suggestion contexts. Wrap every Moonbase requirement with the platform `wrap`. Fabric goes through the Fabric Permission API. Forge and NeoForge use `CommandChecks` and the `moonbase-commands.mixins.json` hooks in `minecraft-common/src/26.4`, which their builds declare only when that layer is present. Requirements on vanilla nodes must still answer without a source, because data-pack functions are parsed with only a permission set. Use `SourcelessRequirement` for those requirements. Since 26.4, arguments must also use serializable vanilla types such as `StringArgument`, and suggestions must use `CustomSuggestion`.
- Keep adapter sources and optional version-specific source sets in the shared platform directory. Resolve them from the repository root in the shared build script. Target directories hold build outputs and Gradle state.
- Keep the shadow jar for Velocity and the runtime jar for each backend. The root `releaseArtifacts` task stages the current version under `build/releases`. Upgrade linked artifacts together when a change affects the wire protocol.
- Maintain the per-version adapters. Paper and Purpur share an artifact. Check Forge and NeoForge on their own runtimes. Forge currently uses Proxy Compatible Forge for Velocity forwarding. Moonbase provides modern forwarding on Fabric and NeoForge.
- Preserve license notices when reusing upstream code and include the applicable notice in the shipped jars. The root build copies the MIT notices into the jars from the README's `### Third-party MIT notices` block, so keep that heading and its `text` fence.

## Verification and GitHub Actions

- Run `./gradlew check releaseArtifacts` for a complete local build. For an isolated CI-equivalent build, run `./gradlew check releaseArtifacts -PreleaseBuildProjects=:fabric-26.4`. For the proxy, use `-PreleaseBuildProjects=":core :velocity"`. Each invocation replaces the staged output directory with its selected artifacts.
- Put shared backend logic tests where their source is compiled into the test classpath, typically in `velocity/src/test`. Exercise native hooks in the platform suites or a dedicated-server smoke test. Optional MariaDB tests skip when their test database details are absent.
- `.github/workflows/ci.yml` runs on main pushes, pull requests, and manual dispatch. The planning job emits the platform matrix. Build jobs independently run checks and stage one jar each. The assembly job verifies the set and attaches an `Moonbase` artifact to the run. Release jobs use that artifact after the checks pass.
- For integration changes, check standalone operation and a linked Velocity network when relevant. For a new backend version, check startup, forwarding, signed-input behavior, and a representative cross-backend operation. State which runtime and authentication mode you verified.

## Implementation notes

- Proxy teleports to another server switch the moving player to the destination backend first, then teleport on arrival. Cross-server `/back` lasts for the proxy session. Offline teleports use positions saved on the player's last backend.
- Velocity checkpoints network playtime every 30 seconds. The activity worker retries the same batch before draining more time, and lookups count that unconfirmed batch so a failing write never blocks them. Each writer commits its batch ID alongside the increments so a lost acknowledgement cannot double-count them. The public offline view freezes when a player vanishes. Joining vanished retains the last public logout. Tracking starts when a version with activity tracking is installed; earlier time is not backfilled.
- The cross-server compatibility check:
  - Each linked backend posts what a client needs to join it. Later signed GETs carry settings and report revisions in the timestamped nonce. Velocity returns a signed 304 for unchanged settings and a signed 409 to request the full report again after a restart. It accepts each request ID once within the 10-second clock window, in any order, and answers a stale or repeated request with a signed 425 carrying its clock so the backend can report skew. That covers modded blocks, items, entities, menus, particles, effects, data components, and command argument types, each with the version of the mod that adds it.
  - Velocity allows a teleport only when the destination needs nothing the origin lacks.
  - It then pings the destination as the player's protocol version and refuses if the reported version differs. Servers with ViaVersion that accept the version pass.
  - Paper and Purpur report no modded content. A backend without a report (starting, older Moonbase, or unlinked) is refused.
  - A client that disconnects itself during a switch cannot be kept connected, which is the case the check exists to prevent.
- Reply templates support click tags. Complete commands use `run_command`; commands that need arguments use `suggest_command` with the words before the first argument (`ClickArguments.suggestion`). Destructive complete commands such as `/mail clear` suggest rather than run.
  - `ClickArguments.inline` fills placeholders inside quoted click arguments before MiniMessage or `UtilityMessageRenderer` parses the template, because MiniMessage does not resolve placeholders there.
  - Java fallbacks build the same tags with `ClickArguments.run` and `ClickArguments.suggest`.
- `command-restrictions` (`CommandRestrictions`) disables or hides any command and travels in `BackendSettings`. It is separate from `utilities.disabled-commands`, which only covers Moonbase's commands.
  - Each platform enforces it on its own commands, because only the platform knows a command's owner. Paper uses the registering plugin and command namespaces. Mod loaders use `CommandOwners`, which walks the full dispatcher captured by `CommandTreeMixin` to a command's class. Fabric matches that class's jar to a mod, Forge its module name, and NeoForge the mod file that contains it.
  - Backends refuse commands in `SignedCommandMixin` or `PlayerCommandPreprocessEvent` and filter the command packet in `CommandTreeMixin` or `PlayerCommandSendEvent`. The refusal repeats vanilla's two unknown-command lines.
  - `CommandRestrictionListener` covers commands Velocity registers. It decides `tp`, `teleport`, and `list` after Moonbase chooses whether to forward them, leaving forwarded ones to the backend, and treats the intercepted `minecraft:me` and `minecraft:msg` family as owned by `minecraft`.
- `command-aliases` (`CommandAliases`) are operator commands that expand into another command and run it as the player.
  - Velocity owns a linked network's aliases and registers them in `CommandRegistrar` through `AliasCommands`. It fires its own `CommandExecuteEvent` for the expanded command, so restrictions, vanilla forwarding, and the `minecraft:msg` interception still decide it, then runs it on the proxy or sends it to the backend with `spoofChatInput`, unsigned.
  - Only standalone backends read aliases, from `command-alias.*` in `config.properties`, and register them when commands register. Paper runs the expansion with `Player#chat` so `PlayerCommandPreprocessEvent` sees it; mod loaders call `refuseCommand` before `performPrefixedCommand`. Mod loaders skip a bare name that another command owns, because merging nodes would keep that command's requirement.
  - Values are substituted in one pass and never reparsed. Aliases cannot use Moonbase's command or channel names or run another alias, which also prevents loops.
- Vanish is announced as a leave and unvanish as a join. The real join and leave of a vanished player are never announced.
  - Velocity publishes them through `PlayerLifecycleListener.visibilityChanged`, and delivery never shows a player their own presence notices. `moonbase.vanish.join` is checked at `PostLoginEvent`, before the first server connection.
  - Standalone backends send vanilla's translated join and leave messages directly. Mod loaders vanish a joining player at the head of `PlayerList.placeNewPlayer` (`VanishTabListMixin`) and drop vanilla presence broadcasts with `MinecraftVanish.suppressed`, which reads the player UUID from the display name's hover event (its insertion text is the player's name). Paper vanishes at `LOWEST` and clears the messages at `HIGHEST`.
  - Advancement announcements that name a vanished player go only to the console and players who can see them. Velocity does not relay advancements. For death messages, `VanishDeathMixin` uses vanilla's disabled-message branch for a hidden victim and sanitizes the combat tracker message before vanilla uses it on the death screen or in chat. Paper's `PaperVanishCoverage` handles the event and its death screen override before the Discord monitor. Both use `DeathMessages.withoutAttacker` to keep a single-argument cause and discard the hidden attacker and weapon. Vanilla enforces team visibility. Linked backends with `relayDeaths` send public death text to Velocity as a signed `DEATH` frame on the victim’s connection. Matching webhook routes receive it by default unless they set `deaths: false`. A player's display name carries their name as insertion text, so both platforms read the UUID from its `ShowEntity` hover event.
  - Mod loaders also hide vanished players from the locator bar (`VanishLivingEntityMixin.makeWaypointConnectionWith`, remade on every visibility change), vanilla `/list` (`VanishListMixin`), the sleep count (`VanishSleepMixin`, which keeps vanished players when nobody else is online), and the status ping (`VanishStatusMixin`). `VanishLivingEntityMixin` also makes `canBeSeenByAnyone` false for vanished players, which every `TargetingConditions` check reads first, so mobs neither target nor watch them. Check new injection points against the Forge and NeoForge patched sources too, because `defaultRequire` makes a missing target fail the server.
  - Paper already hides players hidden with `hidePlayer` from vanilla `/list`, the locator bar, and Plasmo Voice. `PaperVanishCoverage` adds the rest: it cancels `EntityTargetLivingEntityEvent` and clears existing mob targets, sets sleeping-ignored (restored only if Moonbase set it), filters `PaperServerListPingEvent`, and refreshes the locator bar with a zero transient modifier on the waypoint transmit range, because Paper rechecks visibility only when a player moves. Paper has no API to stop mobs watching a player or to leave a player out of the sleep count.
  - Velocity's `NetworkUtilities.ping` filters the sample and caps the count at the number of visible proxy players so an already filtered backend count survives ping passthrough.
  - Sounds and level events go through `PlayerList.broadcast`, which `VanishSoundMixin` filters with `MinecraftVanish.hearsBroadcast`. Its source is the player vanilla names as `except`, or else the player marked by `MinecraftVanish.acting`: `VanishActingPlayerMixin` marks a player during `tick` and `doTick`, and `VanishActionMixin` during the action packet handlers on the server thread. `VanishBlockCrackMixin` hides mining cracks. `VanishContainerMixin` and `VanishShulkerBoxMixin` skip counting a vanished opener and the matching closes (both halves of a double chest), so the container stays shut and silent. The return from `ServerPlayer.doCloseContainer` clears leftover openings when a removed block skips its close callback. Paper's own patches already filter `broadcast` by `except` and block cracks by `canSee`; it has no hook for the rest.
  - Linked backends hold every arriving player hidden (`PENDING` in `MinecraftVanish`, `pending` in `PaperUtilities`) until Velocity's `VANISH` action says whether they are vanished. Velocity sends it on every `ServerPostConnectEvent` to servers with a compatibility report. The backend shows the player after 5 seconds without an answer.
  - Mod loaders recheck entity tracking on every visibility change through `ChunkMapAccessor` and `VanishTracker`, because vanilla mostly rechecks only for players who move.
  - Plasmo Voice asks its bundled mc-slib library (`su.plo.slib`, not relocated) whether one player can see another. On mod loaders, `PlasmoVoiceVanish` answers `McPlayerVisibilityCheckEvent` from `MinecraftVanish.canSee` and fires `McPlayerVisibilityChangedEvent` from `setVanished`, which reaches mc-slib's `ModServerLib` by reflection. Plasmo Voice checks from network threads, so the vanish sets are concurrent. On Velocity, `PlasmoVoiceVanishIntegration` answers the check from `NetworkUtilities.canSee`. In proxy mode the backend still builds the voice player list and decides proximity audio. Paper needs no hook, because mc-slib reads `Player#canSee` and Paper's hide events. Broadcast sources, which pv-addon-groups uses, never check visibility.
- `/sudo` on Velocity runs the command as the target typed it (`PlayerCommandDispatch`, shared with command aliases): Moonbase's command listeners decide it, Velocity runs its own commands, and the rest reach the backend as a `COMMAND` action rather than spoofed chat, so signed arguments such as `/say` still work.
  - Backends run sudo and signed-command replacements through `PlayerCommands`. Since 26.4 it parses with `ParseContext.of(player)`, the context the server uses for typed commands, because loaders and mods extend `ParseContext.of(source)` from `performPrefixedCommand` separately. Forge and NeoForge also wrap it in `SourceParseContext`, as `PlayerCommandMixin` does.
- `/serverbroadcast` is a Velocity-only chat command (`ChatCommandNames.PROXY_COMMANDS`, which `CommandAliases.RESERVED` includes). It publishes `RouteKind.SERVER_BROADCAST` with the target servers comma-joined in the route ID (`ApprovedMessage.targetServers`). Proxies that predate the route cannot read it and drop the message instead of showing it network-wide. Delivery uses `formats.broadcast` and fills `<target_server>` with the viewer's own server.
- Add Discord slash commands to `DiscordCommand` with a definition and handler. The same command key drives guild registration, `discord.command-roles` validation and dispatch. `reply` checks the invoking member before calling the handler, and `DiscordBot` sends its embed privately.
- `YamlDefaults.SUPERSEDED` lists earlier bundled defaults from `config.yml` and `messages.yml`. On load, a value still equal to an earlier default is replaced with the current one; operator-edited values are kept. Add the old value there whenever you change a bundled template.

## Verification record

Update this record when you verify a runtime. Keep known-broken upstream builds in the README's compatibility notes too.

Local smoke tests used simulated clients through Velocity:
- They verified chat, TPA, `/playtime`, and `/seen` on Paper/Purpur, Fabric, Forge, and NeoForge.
- The Paper–Fabric 26.3 run also covered signed-command cancellation, social spy, vanish, teleport opt-out, cross-server `/back`, and offline teleport into an empty backend.
- The Fabric 26.4 run used a single backend through Velocity.
- The Forge test used Forge 66.1.11 with Proxy Compatible Forge 1.3.1. The NeoForge test used Moonbase's built-in forwarding.
- Standalone Paper and Fabric 26.3 runs covered playtime, logout lookup, local teleport commands, saved homes, and item and world utilities.

Standalone offline-mode dedicated servers tested the per-minor jars on each loader's release builds:
- A test client joined each server and ran 20 utility commands, and a test-only mod force-applied every Moonbase mixin.
- Fabric, Forge, and NeoForge passed on 26.1, 26.1.1, 26.1.2, 26.2, 26.3, and 26.4. The Paper jar passed on 26.1.2, 26.2, 26.3, and 26.4.
- The 26.4 runs also loaded a data-pack function that uses `/tp`, `/teleport`, and `/list`.
- Forge 26.4 used 67.0.0, and NeoForge 26.4 used 26.4.0.4-beta and 26.4.0.9-beta.
- The Forge 26.2 run used 65.1.6, because Forge 65.1.7 fails to start a dedicated server even without mods. Paper 26.1.1 (build 29) fails to create a world even without plugins.
- A longer Fabric 26.4 run compared an op and a non-op player, the console, data-pack functions, `/reload`, and server-side suggestions against the same server without Moonbase. Vanilla results and function loading matched. A Prism Launcher 26.4 client joined and received the command tree for both permission levels.

Real Prism Launcher clients authenticated through Velocity with profile-key enforcement enabled:
- They verified signed-command cancellation on Paper 26.3, and signed-command rewriting on Paper 26.3, Fabric 26.3, and Fabric 26.4.
- The Paper–Fabric 26.3 network also verified cross-server TPA, `/back`, activity tracking, and vanish in the client tab list.
- Paper's read-only `/invsee` and Fabric's unlimited-block placement were checked in-game.
- A controlled test reproduced global chat loss during the Velocity configuration phase. With Moonbase's per-connection buffer, the same message arrived once after the phase completed.
- With TAB 6.2.1 on the proxy, a remote vanished player stayed out of the observer's global tab list across a backend switch and reappeared on unvanish.

Command restrictions were checked with an offline-mode test client:
- Standalone Fabric 26.4 and Paper 26.4, as a non-op and an op, covered disabled commands, disabled plugins, hidden commands, and namespaced names. Paper also covered `//` command names, using `commands.yml` aliases.
- Velocity 4.3.1 with a linked Fabric 26.3 backend covered Velocity's own commands, LuckPerms allow permissions on the proxy, and vanilla `/tp` forwarded for an op while Moonbase's commands were disabled.
- WorldEdit itself was not installed. Forge and NeoForge owner lookup compiles but has not run on a server.

Command aliases (`CommandAliases`) passed unit tests and the full build, but have not run on a server.

On offline-mode Velocity 4.4.1, the console ran `/broadcast`, `/serverbroadcast lobby,factions` and `/sbc minigames` with Discord deliberately blocked. The expected one, two and zero webhook attempts were observed. Loopback HTTP tests verified the payloads and route-specific target lists. A later two-backend test checked client receipt and simulated webhook delivery below.

Vanish coverage of the locator bar, vanilla `/list`, sleep count, status ping, death messages, mob targeting, sounds, mining cracks, and silent containers passed Fabric 26.1 and 26.4 unit tests, which also check that the mixins apply, Paper unit tests for `PaperVanishCoverage`, and the full build. The injection points were checked against Forge and NeoForge 26.1 to 26.4 sources. None of it has run on a server. Velocity's ping filter passed unit tests for local, already filtered, smaller backend, and omitted player counts. It has not run on a proxy. Fabric 26.1 through 26.4 tests cover pending announcements and status, sleep refresh on vanish changes, and clearing leftover silent openings. Paper tests cover team death recipients and pending status entries. The display-name UUID fix means advancement and standalone join and leave filtering on mod loaders, which earlier tests passed with UUID insertion text, had not matched real players before.

The Plasmo Voice vanish hooks (`PlasmoVoiceVanish`, `PlasmoVoiceVanishIntegration`) compile against mc-slib 2.2.1 but have not run with Plasmo Voice on a server.

`/lightning` passed unit tests and the full build but has not run on a server.

`/help` and the `/bin` alias passed unit tests and the full build but have not run on a server. On Paper, `/help` falls back to `bukkit:help` for players Moonbase does not handle; whether Paper lets the plugin node replace Bukkit's bare `help` is unverified.

On a Fabric 26.4 network with LuckPerms, `/sudo` reached the backend but every command failed to parse at its first word, while the same commands typed by that player worked. A local Fabric 26.4 server without LuckPerms parsed them either way, so the cause was not reproduced. Backend sudo now parses like a typed command; that run checked it with a fake player on a local Fabric 26.4 game-test server. It has not run on that network.

Subcommand nodes for `/group`, `/mail`, `/itemlore`, and `/moonbase` (`CommandSyntax.branches` and `subcommands`, built by `CommandTree.attach`) and `@` mention completions (`MentionCompletions`, sent as custom chat completions once a player reaches the play state, and offered in chat commands' free-text slots through `SyntaxCommands`) passed unit tests and the full build but have not run on a server or in a real client.

Clickable command replies (`ClickArguments`) passed unit tests and the full build but have not been checked in a real client.

Discord on Velocity 4.4.1 (build 1) passed offline-mode startup, reload and shutdown with the backend link enabled. With Discord access deliberately blocked, a failed bot login left the proxy running and reload retried it. Tests used a loopback HTTP server for webhook payloads, fallback heads, filtering and HTTP 429 retries, and simulated players and Discord messages for slash command rosters and inbound delivery. The same proxy rejected a duplicate talkback ID and accepted a corrected reload. Startup and reload also passed with two inline webhook URLs, the bot disabled and no webhook environment variables. Velocity added missing discord-format, discord-username-format and discord-message-format entries for global and local channels and reloaded successfully. The loopback webhook also verified custom channel username and message templates with literal placeholder text. Delivery tests also exercised a custom channel through its alias. Tests covered separate webhook endpoints, global and local webhook names, per-channel permissions and labels, and /list embeds including empty and oversized rosters. With the bot disabled, Velocity rejected a misspelled command in the role map and accepted a corrected reload. Tests used simulated Discord members for role checks. Startup and reload passed with joins and leaves enabled on a webhook route. Loopback tests covered notification-only routes, grouped server switches and independent notification toggles. Listener tests covered public vanish transitions and hidden sessions. These initial checks ran without connected backends.

The staged 0.13.0-alpha jars ran on one offline-mode Velocity 4.4.1 proxy with modern forwarding to Paper 26.3 (lobby) and Fabric 26.3 (factions). Two simulated Minecraft clients switched servers. A local HTTPS and WebSocket Discord simulator exercised the packaged JDA login, guild registration, slash command callbacks, message events and webhook requests. Checks covered:
- Global and local chat from both backends, webhook usernames and offline head URLs, private-message exclusion, global and targeted broadcasts, and one post for multiple targets on a shared route.
- Talkback to Paper, then Fabric after reload, then both on a shared route, with no echo. Cross-route switches posted leave and join while a switch within the shared route stayed quiet.
- Private /list embeds for empty, split and shared rosters, denial after a role-rule reload, vanish and unvanish, hidden message exclusion, and no second leave on a vanished disconnect.

The 0.14.2 Velocity jar ran on offline-mode Velocity 4.4.1 with three simulated Discord guilds and two configured backends without connected players. The local Gateway and REST simulator verified guild command registration at startup and on join, private /list replies scoped to lobby or factions, denial for an unlinked guild, and command removal and registration when the command channel moved on reload. Tests with simulated players checked separate and combined guild rosters. No backend connections were needed for this run.

Discord death notices ran on offline-mode Velocity 4.4.1 with modern forwarding to Paper and Fabric 26.3, simulated players and a local HTTPS webhook simulator. Public deaths went to the correct webhook on both. Paper suppressed team-only deaths and disabled death announcements. A follow-up run on both Paper and Fabric checked chat, the combat kill packet sent to the victim and webhook bodies. A vanished victim had a blank reason and no announcement. A vanished killer left the generic direct death, lava or fall reason, while a visible killer was named. Tests also cover fall assists with named weapons. Paper 26.3 lacks UnsafeValues.plainTextSerializer(), so use PaperComponents.plainTextSerializer(). The death mixin injection points were checked in Forge and NeoForge bytecode for 26.1 through 26.4. Discord deaths have not run on those loaders.

The Discord integration has not been verified against a live guild, production credentials or online-mode Minecraft clients.

## Publishing

- Set the release version in `gradle.properties` using `projectVersion`. Use a plain major.minor.patch version for new releases so GitHub and Modrinth publish stable releases with a matching `vX.Y.Z` Git tag. Keep the Modrinth loader, game version, dependency, and filename mapping in `gradle/modrinth/targets.json` in sync with the build targets. Paper and Purpur use one Modrinth version when their supported game versions match.
- Configure the repository's `modrinth` Actions environment with `MODRINTH_PROJECT_ID` as a variable and `MODRINTH_TOKEN` as a secret. Use a Modrinth personal access token with permission to create versions on the chosen project. Keep the project set to dedicated servers only and set its license to match the repository.
- Push a `projectVersion` change to `main` to publish to Modrinth and create the matching GitHub release. CI compares the version at the previous `main` tip with the version at the new tip. For a credential-free Modrinth preview, run **Moonbase CI** from GitHub Actions with **preview** checked. Rerun the original version-change workflow to retry a failed release. The GitHub release also attaches a copy of each jar with the `-<version>` suffix removed, for the README's latest-release links; the job fails if a jar name does not end in the release version. Commit subjects since the preceding version tag supply the changelog.
- To verify locally, run `./gradlew check releaseArtifacts`, then `python3 .github/scripts/publish_modrinth.py build/releases /path/to/changelog.md`. A live retry resumes when prior uploads match the expected version, loader, game versions, release channel, and jar hash. If a version already exists with different bytes, bump `projectVersion`.
