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
| `yaml` | Shared YAML defaults, ordered key insertion, standalone projection and legacy properties import |
| `backend-common` | Utility commands and persistence, authenticated link configuration and action frames, and shared teleport logic |
| `minecraft-common` | Native Minecraft utility, signed-input, and visibility adapters shared by mod loaders, with version-specific sources |
| `paper-platform` | Paper and Purpur lifecycle, chat bridge, and world and inventory operations |
| `fabric-platform` | Shared Fabric build and adapter, modern forwarding, and vanilla command permission predicates |
| `paper-targets`, `fabric-targets`, `forge-targets`, `neoforge-targets` | Lightweight Gradle project directories grouped by platform |
| `forge-platform`, `neoforge-platform` | Loader-specific initialization, payloads, and forwarding integration |
| `placeholder-bridge` | Backend placeholder resolution and its wire protocol |

## Proxy and backend ownership

- Velocity is the authority for linked installations. It owns chat routes and network permissions, config and template distribution, network commands, playtime, and last-seen data. Linked backends apply authorized game-thread operations and keep backend-local homes, warps, spawn, and logout positions.
- Standalone backends load their local `config.yml` and `messages.yml`, track local sessions, and use the shared standalone chat commands. Linked backends fetch configuration even with zero players connected.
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
- Utility command settings are defined once in `UtilitySettings`, which validates them and owns their flat backend link names. Mirror a new setting in `AppConfig.Utilities` and the `utilities` section of `config.yml`, and keep bundled map defaults empty so the key migration cannot restore entries an operator removed.
- Add player-facing utility templates under `backend` in `messages.yml` with matching standalone fallbacks. Use the shared response prefix, even for error messages. Standalone uses the same `backend.<key>` entries. `StandaloneYaml` selects standalone sections from the bundled templates. `LegacyProperties` imports the old standalone file once, before `UtilityDefaults` archives it. Keep player data and the link encoding separate from this migration.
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
- Maintain the per-version adapters. Paper and Purpur share an artifact. Check Forge and NeoForge on their own runtimes. Moonbase provides modern forwarding on Fabric, Forge and NeoForge. Forge and NeoForge share `ModernForwarding` and the login mixins in `minecraft-common/src/forge`. Forge defers to an installed Proxy Compatible Forge (`pcf`) to avoid issuing two login queries.
- Preserve license notices when reusing upstream code and include the applicable notice in the shipped jars. The root build copies the MIT notices into the jars from the README's `### Third-party MIT notices` block, so keep that heading and its `text` fence.

## Verification and GitHub Actions

- Run `./gradlew check releaseArtifacts` for a complete local build. For an isolated CI-equivalent build, run `./gradlew check releaseArtifacts -PreleaseBuildProjects=:fabric-26.4`. For the proxy, use `-PreleaseBuildProjects=":core :velocity"`. Each invocation replaces the staged output directory with its selected artifacts.
- For the optional Paper 26.3 through 26.4.1 smoke test, use Python 3.11+ and Java 25. After building the Paper jar run `python3 .github/scripts/smoke_paper.py --paper /path/to/paper-26.3.jar --plugin /path/to/Moonbase-Paper.jar --eula /path/to/accepted/eula.txt`. Add `--cached-server /path/to/paper-26.3-folder` to reuse launcher cache, libraries and versions. The script starts a temporary loopback-only offline server, drives two simulated clients, checks command and dialog packets, and stops it. It never runs during normal CI. The script selects packet IDs for protocols 777, 778 and 779 from the launcher's version.json.
- Put shared backend logic tests where their source is compiled into the test classpath, typically in `velocity/src/test`. Exercise native hooks in the platform suites or a dedicated-server smoke test. Optional MariaDB tests skip when their test database details are absent.
- `.github/workflows/ci.yml` runs on main pushes, pull requests, and manual dispatch. The planning job emits the platform matrix. Build jobs independently run checks and stage one jar each. The assembly job verifies the set and attaches an `Moonbase` artifact to the run. Release jobs use that artifact after the checks pass.
- For integration changes, check standalone operation and a linked Velocity network when relevant. For a new backend version, check startup, forwarding, signed-input behavior, and a representative cross-backend operation. State which runtime and authentication mode you verified.

## Implementation notes

- `UtilityCommands` dispatches backend commands. `UtilityContext` provides common permissions, player lookup and replies. `LocationCommands` owns homes, warps and spawn. `InventoryCommands` owns inventory commands and item feedback. `TeleportCommands` owns requests, warmups, movement and logout positions.
- `BackendRequests` correlates authenticated replies by connection and request. `NetworkVisibility` binds visibility transitions to one login and retargets them on server switches. For offline travel, the normal action accepts unmarked legacy saves only for ordinary logouts. `TELEPORT_PUBLIC_LOGOUT` requires an explicit public snapshot and `TELEPORT_PRIVATE_LOGOUT` requires a truly offline target and proxy authorization. Upgrade linked jars together.
- `PlaytimePeriod` retains 31 UTC days for calendar rankings. File checkpoints prune expired days from public snapshots too. The MariaDB worker prunes old rows outside the retryable write transaction. Lifetime server totals remain independent.

- Proxy teleports to another server switch the moving player to the destination backend first, then teleport on arrival. Cross-server `/back` lasts for the proxy session. Offline teleports use positions saved on the player's last backend.
- Velocity checkpoints network playtime every 30 seconds. Each writer commits its batch ID alongside the increments. After a failed acknowledgement, the activity worker checks that marker before adding pending time to a lookup or retrying the batch. A read can include uncommitted time without first retrying the write. The public offline view freezes when a player vanishes. Joining vanished retains the last public logout. Tracking starts when a version with activity tracking is installed; earlier time is not backfilled.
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
  - Only standalone backends read aliases, from `command-aliases` in `config.yml`, and register them when commands register. Paper runs the expansion with `Player#chat` so `PlayerCommandPreprocessEvent` sees it; mod loaders call `refuseCommand` before `performPrefixedCommand`. Mod loaders skip a bare name that another command owns, because merging nodes would keep that command's requirement.
  - Values are substituted in one pass and never reparsed. Aliases cannot use Moonbase's command or channel names or run another alias, which also prevents loops.
- Vanish is announced as a leave and unvanish as a join. The real join and leave of a vanished player are never announced.
  - Velocity publishes them through `PlayerLifecycleListener.visibilityChanged`, and delivery never shows a player their own presence notices. `moonbase.vanish.join` is checked at `PostLoginEvent`, before the first server connection.
  - Standalone backends send vanilla's translated join and leave messages directly. Mod loaders vanish a joining player at the head of `PlayerList.placeNewPlayer` (`VanishTabListMixin`) and drop vanilla presence broadcasts with `MinecraftVanish.suppressed`, which reads the player UUID from the display name's hover event (its insertion text is the player's name). Paper vanishes at `LOWEST` and clears the messages at `HIGHEST`.
  - Advancement announcements that name a vanished player go only to the console and players who can see them. When a route enables advancements the backend relays public announcements as signed `ADVANCEMENT` frames to Velocity for Discord. For death messages, `VanishDeathMixin` uses vanilla's disabled-message branch for a hidden victim and sanitizes the combat tracker message before vanilla uses it on the death screen or in chat. Paper's `PaperVanishCoverage` handles the event and its death screen override before the Discord monitor. Both use `DeathMessages.withoutAttacker` to keep a single-argument cause and discard the hidden attacker and weapon. Vanilla enforces team visibility. Linked backends with `relayDeaths` send public death text to Velocity as a signed `DEATH` frame on the victim’s connection. Matching webhook routes receive it by default unless they set `deaths: false`. A player's display name carries their name as insertion text, so both platforms read the UUID from its `ShowEntity` hover event.
  - Mod loaders also hide vanished players from the locator bar (`VanishLivingEntityMixin.makeWaypointConnectionWith`, remade on every visibility change), vanilla `/list` (`VanishListMixin`), the sleep count (`VanishSleepMixin`, which keeps vanished players when nobody else is online), and the status ping (`VanishStatusMixin`). `VanishLivingEntityMixin` also makes `canBeSeenByAnyone` false for vanished players, which every `TargetingConditions` check reads first, so mobs neither target nor watch them. Check new injection points against the Forge and NeoForge patched sources too, because `defaultRequire` makes a missing target fail the server.
  - Paper already hides players hidden with `hidePlayer` from vanilla `/list`, the locator bar, and Plasmo Voice. `PaperVanishCoverage` adds the rest: it cancels `EntityTargetLivingEntityEvent` and clears existing mob targets, sets sleeping-ignored (restored only if Moonbase set it), filters `PaperServerListPingEvent`, and refreshes the locator bar with a zero transient modifier on the waypoint transmit range, because Paper rechecks visibility only when a player moves. Paper has no API to stop mobs watching a player or to leave a player out of the sleep count.
  - Velocity's `NetworkUtilities.ping` filters the sample and caps the count at the number of visible proxy players so an already filtered backend count survives ping passthrough.
  - Sounds and level events go through `PlayerList.broadcast`, which `VanishSoundMixin` filters with `MinecraftVanish.hearsBroadcast`. Its source is the player vanilla names as `except`, or else the player marked by `MinecraftVanish.acting`: `VanishActingPlayerMixin` marks a player during `tick` and `doTick`, and `VanishActionMixin` during the action packet handlers on the server thread. `VanishBlockCrackMixin` hides mining cracks. `VanishContainerMixin` and `VanishShulkerBoxMixin` skip counting a vanished opener and the matching closes (both halves of a double chest), so the container stays shut and silent. The return from `ServerPlayer.doCloseContainer` clears leftover openings when a removed block skips its close callback. Paper's own patches already filter `broadcast` by `except` and block cracks by `canSee`; it has no hook for the rest.
  - Linked backends hold every arriving player hidden (`PENDING` in `MinecraftVanish`, `pending` in `PaperUtilities`) until Velocity's `VANISH` action says whether they are vanished. Velocity sends it on every `ServerPostConnectEvent` to servers with a compatibility report. The backend shows the player after 5 seconds without an answer. For an actually vanished player, Velocity makes two 1.5-second attempts and disconnects only if the player is still active, hidden and on the same connection. Ordinary arrivals never take this path.
  - Only isolated servers listed in `backend-link.limbo-servers` without an authenticated peer skip vanish confirmation. `ConfigAuthority.limbo` also drives diagnostics. `NetworkVisibility` settles changes locally there and protects the next regular arrival. A missing compatibility report alone never exempts a server.
  - Mod loaders recheck entity tracking on every visibility change through `ChunkMapAccessor` and `VanishTracker`, because vanilla mostly rechecks only for players who move.
  - Plasmo Voice asks its bundled mc-slib library (`su.plo.slib`, not relocated) whether one player can see another. On mod loaders, `PlasmoVoiceVanish` answers `McPlayerVisibilityCheckEvent` from `MinecraftVanish.canSee` and fires `McPlayerVisibilityChangedEvent` from `setVanished`, which reaches mc-slib's `ModServerLib` by reflection. Plasmo Voice checks from network threads, so the vanish sets are concurrent. On Velocity, `PlasmoVoiceVanishIntegration` answers the check from `NetworkUtilities.canSee`. In proxy mode the backend still builds the voice player list and decides proximity audio. Paper needs no hook, because mc-slib reads `Player#canSee` and Paper's hide events. Broadcast sources, which pv-addon-groups uses, never check visibility.
- `/powertool` and `/pt` store one command per UUID and registry item ID in `PowerTools` at the command authority. `/powertooltoggle` and `/ptt` persist the per-player pause in the same file. Edits and inspection use the saved bindings, while execution and backend synchronization use `activeForPlayer`. Linked backends answer `HELD_ITEM` and receive `POWERTOOL_ITEMS` when bindings, pauses or permissions change. They send only the item ID in `POWERTOOL_USE`. Velocity checks the current connection and permissions and dispatches the saved command through `PlayerCommandDispatch`. Backend commands return as `POWERTOOL_RUN` and go through the normal restriction checks. Upgrade linked jars together.
- `/sudo` on Velocity runs the command as the target typed it (`PlayerCommandDispatch`, shared with command aliases): Moonbase's command listeners decide it, Velocity runs its own commands, and the rest reach the backend as a `COMMAND` action rather than spoofed chat, so signed arguments such as `/say` still work.
  - Backends run sudo and signed-command replacements through `PlayerCommands`. Since 26.4 it parses with `ParseContext.of(player)`, the context the server uses for typed commands, because loaders and mods extend `ParseContext.of(source)` from `performPrefixedCommand` separately. Forge and NeoForge also wrap it in `SourceParseContext`, as `PlayerCommandMixin` does.
- `/serverbroadcast` is a Velocity-only chat command (`ChatCommandNames.PROXY_COMMANDS`, which `CommandAliases.RESERVED` includes). It publishes `RouteKind.SERVER_BROADCAST` with the target servers comma-joined in the route ID (`ApprovedMessage.targetServers`). Proxies that predate the route cannot read it and drop the message instead of showing it network-wide. Delivery uses `formats.broadcast` and fills `<target_server>` with the viewer's own server.
- Add Discord slash commands to `DiscordCommand` with a definition and handler. The same command key drives guild registration, `discord.command-roles` validation and dispatch. `reply` checks the invoking member before calling the handler, and `DiscordBot` sends its embed privately.
- `YamlDefaults.SUPERSEDED` lists earlier bundled defaults from `config.yml` and `messages.yml`. On load, a value still equal to an earlier default is replaced with the current one; operator-edited values are kept. Add the old value there whenever you change a bundled template.

## Chat groups

Memberships are keyed by player and group. The selected membership has `inactive=false`, the default for old single-membership saves. Removing it leaves no selection. Group channel IDs remain UUID-based. Bind outgoing chat to the chosen UUID before asynchronous permission checks. Group management uses `GroupAction` under the repository lock or transaction. Keep the file, standalone and MariaDB stores consistent. On MariaDB, group routing and public tags recheck membership even without RabbitMQ. `/group mine` also refreshes the local membership list. `GroupDashboard.targets` uses stored names for member, invitation and ban suggestions.

Keep the persisted `PRIVATE` value for hidden password groups. Use `GroupVisibility.listed()` for discovery and `requiresPassword()` for password checks. Apply `GroupPrivacy` under the repository lock or transaction. Group bans apply to all join paths including private-group bypass. Invitation preferences affect new invitations only.

`GroupVoice` runs at the chat authority. It binds an explicit join to the selected UUID, checks storage, and cancels pending joins on removal or disconnect. `PlasmoGroups` is the optional Plasmo Voice add-on. It creates ownerless, nonpersistent rooms with unrelated names and passwords. Only the synchronous `GroupsApi.join` call initiated by Moonbase authorizes a join. Plasmo's group callbacks run under its lock and must never take the Moonbase lock. The Groups activation is named `groups`. Use that activation for the speaking indicator so proximity audio does not count.

## AFK and statistics

Poll the native idle duration and player counters on the game thread every three seconds. Linked backends send signed `PRESENCE` samples on each player's own connection. Velocity accepts only the current player and backend, adds proxy chat and command activity and expires the cached statistics after 15 seconds. Standalone servers decide AFK locally. Save the last public `PlayerStats` with the activity record. Only accept samples from the active session and backend, and keep hidden samples out of public snapshots. `TabAfk` provides `%moonbase_afk%` where TAB runs, leaving LuckPerms and TAB's own formatting intact.

The seventh `PREFERENCES` flag carries Velocity's current AFK state. Upgrade linked jars together. Both manual and automatic changes refresh the level's sleep count. `VanishSleepMixin` and `PaperSleep` exclude AFK players from both `SleepStatus.update` and `areEnoughDeepSleeping`. Paper's sleeping-ignored flag adds a sleeper, so `PaperSleep` temporarily replaces the native tracker while a world has AFK players. Keep the compile-only signatures in `paper-platform/src/sleepApi` out of the jar.

## Personal settings

`SettingsPanel` handles both authorities. Only accept explicit state changes after checking current permissions, membership or ignore ownership. Staff controls reuse session state. Personal notice overrides and per-group delivery preferences live in social storage. Existing DM, invite and teleport settings keep their own stores. Velocity sends `PREFERENCES` over the authenticated action link on player load, backend switch and settings changes. `MENU` asks the current backend for permitted travel controls. These actions require matching artifacts.

`DialogSettings` defines the public menu nodes. Check the parent and relevant section on each personal route at the authority, including chat fallback changes and friend shortcuts. Keep menu permissions out of underlying commands and command-originated travel confirmations. Linked backend home buttons relay their resolved selection for Velocity approval. Only a signed `HOME_ACTION` returns a terminal menu selection to the current backend, which checks the local command. Upgrade linked jars together. Leaderboards use a fixed ten entries per page with a period selector.

`/fullbright [on|off]` and the Fullbright button share the opt-in `fullbright` social preference. Velocity checks the current server permission and appends a third flag to `PREFERENCES` when enabled. Two flags mean fullbright is off. Backends refresh client-only Night Vision on the three-second player sample, even with AFK disabled. When turning it off, send the player's current real Night Vision effect if present.

`DialogPack` registers a static menu at data pack discovery through Paper bootstrap or the mod-loader folder source. The linked startup fetch must precede the compatibility report. Do not send another empty report on a live reload. `SettingsDialogs` builds per-player pages at the chat authority. Paper maps `DialogPage` to its public API and mods decode it with the vanilla dialog codec. The shared pause menu only opens configured sections. Keep `pause: false` and `after_action: none` on both the static hub and personal pages. Back is a regular button because Escape runs the exit action after closing. Done and terminal actions clear the dialog explicitly. Each setting button saves a single explicit value, then renders the current state. Use form inputs for values that require a submission. `DialogActions` binds every personal route to a one-use native click ID on the current backend. Keep routes server-side. Only read the fields expected by that button. Paper handles `PlayerCustomClickEvent` and the mod loaders use `DialogClickMixin` after the vanilla thread check. `DIALOG` carries a private page layout and `HOME_MENU` asks the current backend to build one from local data. `DIALOG_CLICK` forwards only resolved proxy selections on the authenticated link. Recheck permissions and command restrictions at the authority without dispatching a player command. The fourth `PREFERENCES` flag enables travel confirmation, the fifth enables private death coordinates and the sixth selects chat for travel confirmations when the client lacks dialogs or has opted into `textmode`. Omit trailing zeros after the first two flags. Upgrade linked jars together.

`SettingsPanel.FORMS` and `CYCLES` supply both the command grammar and personal pages. Keep explicit audience changes in `SettingsPanel.save`. Chat `on` restores the existing filter. Use `SocialCommands` for the chat lists, `PlayerPicker` for target resolution and `FriendActions` for shared mutations. Text mode is a stored preference. Typed confirmation markers must parse through `CommandSyntax` even for bed and back.

`DialogSettings.submenus` derives Settings from the configured Teleport, Friends, Chat and Gameplay sections. Keep their existing permission nodes. `PlayerPicker` renders the paged online list for Teleport, Send Friend Request and Invite Player. The group picker uses the displayed group UUID and `groupInviteTargets` for a bulk eligibility check. Recheck active invitations and membership capacity inside the write lock or transaction for picker clicks. Named commands can still renew invitations. `TeleportMenu` rechecks each direction on click and confirmation. `FriendDialogs` keeps the originating Friends page separate from the picker page. Check candidate UUIDs with `SocialRepository.friendRequestTargets` in bulk and recheck visibility at submission. On Velocity, `PlayerStateService.teleportFilter` batches friendship and shared-group reads for the picker. Sending still goes through the normal request and compatibility checks. `Friendship.check` applies the recipient’s new-request preference inside the friendship transaction. Request and acceptance alert preferences only affect notifications.

`GroupDialogs` binds group and roster operations to UUIDs, checks current membership and delegates mutations to the same repository as commands. `GroupDialogs.Actions` applies authority-specific selection, cache, voice and notification changes. Group delivery toggles are keyed by group UUID under Settings → Chat Settings → Subscribed Channels.

`FriendDialogs` shows only accepted friendships as online, subject to the viewer’s vanish permissions. `Friendship` validates and writes matching pairs of preference keys under one lock or transaction. Both MariaDB and file restore preserve mutual legacy grants and place one-way entries under private previous contacts. Never write relationship keys through ordinary preference setters. Recheck cross-proxy grants for restricted audiences.

Friend actions bind to the friend’s UUID and recheck visibility, friendship and permissions on submission. Pass the selected player directly to the teleport request handler to avoid prefix matches. Offline mail uses a UUID-bound `MailCommands.Recipient` and the same authorization and cooldown as the command. Friend messages, mail and group passwords use a separate field on the authenticated `DIALOG_CLICK` link. Keep passwords out of routes, command invocations, logs and response messages. The backend reads the field only for the button that submits it. Use the existing `GroupPasswords` validation, `GroupPrivacy` and repository join checks.

`RequestAudience` filters visits, summons, private messages (including offline mail) and group invitations. The existing enable flags store OFF. Save the two audience flags together before enabling a feature. A missing filter means Anyone. The recipient’s UUID-based Friends list is independent of teleport trust. Match any shared group, including inactive memberships. Recheck shared membership for MariaDB-backed sessions and check invitation filters under the repository lock. Simple toggles show ON or OFF. The server chooses the next audience and validates it against the current value.

Combat tags belong to the backend game thread and expire on the clock. Paper observes uncancelled final damage and mod loaders observe `CombatTracker.recordDamage`. Apply the logout death before the player save and before loader disconnect callbacks forget the session. Keep shutdown cleanup separate. The combat timer and coordinates share one action bar.

Gameplay preferences use the same social store. Save a slider or cycle value in one preference update with `Gameplay.flags`. The active authority applies the personal AFK timeout only while automatic detection is enabled. The signed `PREFERENCES` flags can carry an optional `:hud:threshold:time:weather` suffix. When needed, a final `:HIDE` hides the combat countdown or `:EXEMPT` carries Velocity's contextual `moonbase.bypass.combat_log` grant. Only the display preference comes from social storage. An absent suffix resets the backend to server defaults. Upgrade the proxy and backends together. `GameplayEffects` checks opted-in players on the game thread. Paper uses personal time and weather. Mod loaders replace only the recipient's outgoing clock and weather packets and clear the override on disconnect.

## Operator diagnostics

`ConfigAuthority.health` uses authenticated configuration contacts and settings revisions. `BackendCompatibility` includes the packaged Moonbase version for display, separate from the mod compatibility checks. Use `Diagnostics` for the shared output. Keep debug lookup and completion visibility-filtered and never print secret material, private group names or lists of trusted visitors.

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

The Plasmo Voice vanish hooks (`PlasmoVoiceVanish`, `PlasmoVoiceVanishIntegration`) compile against mc-slib 2.2.1. The Velocity hook loaded alongside Plasmo Voice, but proximity audio and vanish filtering have not been tested with real clients.

Simulated offline-mode clients connected over Plasmo Voice 2.2.1 UDP with pv-addon-groups 2.0.0-beta.2 on standalone Paper 26.3 build 273 and Velocity 4.4.1 with two modern-forwarded Paper 26.3 backends. Group voice checks covered explicit join, the speaking and listening indicators, leaving, rejoining after the last listener left, and a backend switch. One synthetic group audio packet reached a player on the other backend. After the sender was banned a second packet did not arrive. Tests also covered group rename, leave, kick and disband. A native invite on Paper displayed a notification but granted no access. A privileged native join briefly sent roster packets before the join callback removed the player. No graphical client, microphone, audio playback, mod-loader runtime or multi-proxy voice setup was tested.

Simulated offline-mode clients on standalone Paper 26.3 build 273 verified that `/ptt` paused a bound `/kittycannon` and `/moonbase:powertooltoggle` restored it. Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified that pausing restored Creative mining, preserved the binding in `/pt l:`, remained paused across reconnect and resumed the original `/ping` binding. Unit tests reopened the saved file with tools paused and enabled.

Simulated offline-mode clients tested `/pt kittycannon`, left-clicking air and clearing a binding on standalone Paper 26.3 build 273 and Fabric 26.4. Velocity 4.4.1 with modern forwarding to Fabric 26.4 also covered running `/ping` on the proxy, running `/kittycannon` on the backend, Creative block protection, LuckPerms revocation restoring mining, regranting permission, restoring the binding on reconnect and clearing it. No graphical client, Forge or NeoForge runtime was used for these checks.

Simulated offline-mode clients on standalone Paper 26.3 build 273 and Fabric 26.4 with Fabric API 0.169.2 tested `/smite` and `/kittycannon` on Hard. Targeting a player dealt five points of lightning damage without igniting them or the ground. An aimed strike started fires. Eight kittens reached a glass wall, produced eight particle bursts and disappeared. All 1,156 tested block positions, including a turtle egg, matched the pre-launch copy. These checks did not use a graphical client, Velocity, Forge or NeoForge.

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

Offline-mode Velocity 4.4.1 with LuckPerms 5.5.71, LibertyBans and modern forwarding to unmodified Paper 26.3 build 273 ran with a protocol-777 simulated client and a local Discord Gateway and REST simulator. The player received a private copy-to-clipboard action from `/moonbase discord`, redeemed it with `/link`, received confirmation, disconnected through both unlink commands, and could not reuse a spent code. Three simulated guilds covered registration of six commands, ephemeral replies, denial for an unlinked guild, scoped `/status`, `/profile` and `/playtime`, and a persistent status embed created once and updated by the stored ID across a restart. Stopping and starting Paper generated one unreachable webhook after two missed polls and one online webhook after recovery. Each status update edited the same message across these transitions. Unit tests covered the link store, status route isolation, reachability transitions and loopback advancement webhook content. The simulated client did not test graphical clipboard interaction.

After the command rename, the same offline-mode Velocity and Paper versions with a simulated Discord Gateway and REST API verified Minecraft `/discord link`, redemption via Discord `/link`, status checks before and after redemption, and both Minecraft `/discord unlink` and Discord `/unlink`. Checking status preserved the issued code. The client received help for `/discord` and Velocity rejected `/moonbase discord`. No live Discord account was used.

The Discord integration has not been verified against a live guild, production credentials or online-mode Minecraft clients.

Group management and multiple memberships ran with three simulated offline-mode clients on Velocity 4.4.1 with LuckPerms and LibertyBans linked to Paper 26.3 using modern forwarding, and separately on standalone Paper 26.3. Both runs checked group-specific delivery, switching, manager promotion, rejection of a manager kicking the owner, transfer and confirmed disband. The linked run also checked renaming, kicking and ordinary chat after switching. The standalone run checked leaving after transfer. After a proxy restart the linked clients also verified a persisted manager, receipt from a non-selected group, demotion and no /gc fallback after disbanding. The simulated sender received chat.disabled.options alongside successful ordinary group chat delivery. These runs used local storage. MariaDB coverage is from integration tests, not a running proxy network. Group changes have not been tested with authenticated clients or mod loaders.

Simulated offline-mode clients on Velocity 4.4.1 linked to Paper 26.3 with modern forwarding and on standalone Paper 26.3 verified offline invitations and login reminders, pending actions in packets, decline, opt-out and opt-in, revocation, acceptance, group bans and unbans, public and invite-only access, password listing and password rotation. Standalone Paper logged password commands in plain text. These runs used local storage. MariaDB 13.1.2 integration tests covered schema upgrades and group operations. No graphical client, authenticated login, mod loader or shared proxy network was exercised for these changes.

Clickable dashboards ran on standalone Paper 26.3 and on offline-mode Velocity 4.4.1 with modern forwarding to Paper 26.3. Simulated clients received command and suggestion events for the root menu, groups, channel selection, empty mail and homes. Commands were submitted through the protocol. These runs did not check graphical clicks, authenticated clients or mod-loader runtimes. A second standalone Paper run verified the reply and delete suggestions on a delivered letter, the unban suggestion for a banned player, unbanning, and the saved home buttons after restart. Multi-page ban and leaderboard navigation were not exercised in a client.

Settings and staff controls ran with simulated offline-mode clients on standalone Paper 26.3 and Velocity 4.4.1 with modern forwarding to two Paper 26.3 backends. Checks covered travel buttons, social spy and vanish changes, teleport toggles, and join, leave and advancement preferences. The proxy run checked that a group mute persisted when switching backends and that the second backend suppressed deaths and advancements while disabled and showed both when enabled. No graphical or authenticated clients or mod loader runtimes were used for this feature.

The eight-line main menu ran on standalone Paper 26.3 and through offline-mode Velocity 4.4.1 with modern forwarding to Paper 26.3. Simulated clients received the new run and suggestion actions. Only the authorized player saw Staff. Both clients opened group invites and notification settings by command.

The compact three-section menu passed a repeat run on the same offline-mode Paper and Velocity setup. Decoded chat packets matched the nine-line layout and all nine commands, plus Staff for the authorized player. The proxy upgraded the previous bundled menu templates on startup. No graphical client was used.

Simulated clients on offline-mode standalone Paper 26.3 and Velocity 4.4.1 with modern forwarding to Paper 26.3 exercised group home creation and limits, member travel and edit denial, home sharing and revocation, selected public tags, group chat, profiles and dashboard counters. A restart retained the group homes, styles and playtime. The initial period filters beginning with @ failed Brigadier parsing. A repeat run confirmed -today, -week and -month on both setups, including profile actions from lists, group rosters and leaderboards. These checks did not use a graphical client or mod loaders.

Simulated clients on offline-mode Paper 26.3, standalone and linked through Velocity 4.4.1 with modern forwarding, verified Asia/Singapore timestamps for /seen and /whois. Reloading configs without the timezone key added the UTC default and changed /seen to the previous calendar day for the same logout on both setups. Mail formatting and the New York daylight saving offset were checked in unit tests.

Standalone YAML migration ran on offline-mode Paper 26.3 with a simulated client. The old config.properties backup matched byte for byte. A migrated alias ran with the imported reply and timezone, an invalid reload retained the previous settings, and the next valid reload applied both YAML files. Offline-mode Velocity 4.4.1 with modern forwarding to Paper 26.3 restored missing keys in template order and left the linked backend without local config files. Both setups restored a missing timezone in place on a subsequent run. An isolated class loader exercised YAML import, save and reload from each of the 14 staged jars. The YAML changes have not run on mod-loader servers or in an authenticated client.

Two simulated clients on offline standalone Paper 26.3 build 273 tested group creation, password change and joining through a native dialog. The test password stayed out of the server logs and saved group state. The same run verified a trusted visitor's automatic `/tpa`, manual `/tpahere`, offline revocation, and replay of a stale mail deletion while a second letter remained. No graphical client was used. MariaDB 13.1.2 integration tests covered the teleport table upgrade and preserving trusted visitors across proxies.

Offline-mode simulated clients tested AFK on standalone Paper 26.3 and Velocity 4.4.1 with modern forwarding to Paper 26.3. TAB 6.2.1 sent updated player-list and scoreboard team packets on manual AFK and return. Velocity used LuckPerms 5.5.71 and VelocityScoreboardAPI 2.1.3. The rank stayed visible beside the AFK marker, including after a TAB reload. Automatic AFK was observed with a 12-second standalone timeout and 15-second linked timeout. Both setups returned vanilla counters on /profile. No graphical client or standalone mod-loader TAB installation was tested.

Two simulated offline-mode clients on Velocity 4.4.1 with LuckPerms 5.5.71 and modern forwarding to Fabric 26.4 with Fabric API 0.169.2 and LuckPerms 5.5.95 verified `/sudo` with seed, say, a vanilla item grant and a game-mode change. Both typed and sudo `/say` initially failed in the selector mixin because Fabric returned a player parse context under the command source key. With the type guard, both ran. Denying and granting minecraft.selector kept @a literal and expanded @s respectively. This local run did not use the original production network.

The same setup exercised the updated dashboard and staff action packets, AFK status, statistics, doctor, network and debug. A viewer without vanish visibility could not debug a vanished player. With a deliberately mismatched link secret the vanished client was disconnected after the retry, while the ordinary player remained online. With matching secrets a loopback HTTPS webhook received the ordinary player's Stone Age advancement once and omitted the vanished player's. No graphical client or live Discord was involved.

Simulated offline-mode clients on standalone Paper 26.3 build 273, Fabric 26.3, Forge 66.1.11 and NeoForge 26.3.0.119 exercised deliberate global and group messages while vanished, mail and group invitations addressed to the hidden player, unvanish and saved homes. On Velocity 4.4.1 with modern forwarding to two Fabric 26.3 servers, online-only lookups failed for the concealed player while mail and invitations worked. After moving while hidden and switching servers, the player could still chat globally. Both `/tpoffline` before the switch and `/tp` after it used the original public position. Delayed replies during a switch and replacement logins were exercised with controlled futures in unit tests.

The expanded `.github/scripts/smoke_paper.py` suite passed on standalone Paper 26.3 build 273 and Purpur 26.3 build 2662. Two offline-mode simulated clients checked vanish chat, direct lookup, mail, enchantment application and removal, smite, power tools, kitten cleanup, AFK, diagnostics, group dialogs and teleport preferences.

### Minecraft 26.4.1

- Keep the 26.4 jars for protocol 779. Forge 26.4.1 uses major 68, so both the JavaFML and Forge ranges must cover 67 and 68. Include each patch in the applicable loader, Paper and Velocity entries of `gradle/modrinth/targets.json`.
- Simulated offline-mode clients passed the Paper smoke test on Paper 26.3 build 273, 26.4 build 71 and 26.4.1 build 73. The 26.4.1 standalone Fabric (Loader 0.20.1 and API 0.169.5), Forge 68.0.0 and NeoForge 26.4.1.0-beta servers ran chat, vanish, mail, group commands, enchanting, homes, TPA and a data-pack function with `tp`, `teleport` and `list` before and after reload. The Forge jar also passed on 26.4 with 67.0.0. The home tests included saving, visiting and deleting a home named `bed`.
- Velocity 4.4.1 in offline mode with modern forwarding rejected direct backend logins and carried two simulated players through Forge, Fabric and Paper, and separately from NeoForge to Fabric. Tests covered ordinary chat, a single private message using the signed-command packet with empty signatures, vanish, playtime and cross-server TPA. Vanish and teleport opt-out during the warmup both stopped travel. Holding the destination ping until the player switched backends reproduced a transfer from an unchecked origin. Binding the move to the checked connection kept the player on their chosen server. These runs did not use authenticated clients.
- Proxy Compatible Forge 1.3.1 failed on Forge 68.0.0 without Moonbase (`ModLoadingContext.get()` missing). The existing forwarding path with that mod passed on Forge 66.1.11. Built-in forwarding also passed on Forge 62.0.9 and 65.1.6 with Velocity 4.4.1, including direct-login rejection, chat, vanish and playtime. On NeoForge 26.4.1.0-beta without Moonbase, 3 of 16 simulated vanilla logins failed during configuration in NeoForge's vanilla filter. See README compatibility notes.

### Fullbright

Simulated offline-mode clients on standalone Paper 26.3 build 273 verified client-only Night Vision, reconnect, the settings button command and restoration of an existing potion. Velocity 4.3.1 with modern forwarding to Paper and Fabric 26.3 verified the effect packets on a backend switch, permission removal and regrant, reconnect and a proxy restart with file storage. These checks did not exercise graphical rendering.

### Channel selectors

Offline-mode simulated clients on standalone Paper 26.3 build 273 verified `/channel global *`, `/moonbase:ch l *`, rejection of `/moonbase:ch l **` and permission denial. Earlier tests on Velocity 4.3.1 with modern forwarding between Paper and Fabric 26.3 covered the separate `.all` grant, cross-server changes, exclusion of a vanished player and `channel global *` from the proxy console.

### Review verification on 2026-12-18

- The standalone Paper 26.3 build 273 smoke test passed with two simulated clients, including trusted visits, revocation, mail, vanish, group dialogs and fullbright.
- Two offline-mode clients used modern forwarding through Velocity 4.3.1 to Paper 26.3 build 273 and then Fabric 26.3 with Loader 0.20.1 and Fabric API 0.169.0. A temporary proxy listener cancelled one `/say` and replaced another on each backend. The observer received only the replacement and the next unchanged message. Velocity classified these packets as `SIGNED_WITHOUT_ARGS`. The run also checked `/playtime` and `/playtimetop -today` on the proxy. It did not use authenticated clients.

### Native settings menu

Simulated offline-mode clients sent native custom click packets on standalone Paper 26.3 build 273, Forge 66.1.11 and NeoForge 26.3.0.119. Paper verified the custom title, controls, chat fallback, player profiles, playtime rankings and personal and group home confirmations. Forge and NeoForge covered profile lookup, rankings, gameplay settings and saving, renaming and deleting a home.

Offline-mode Velocity 4.3.1 with modern forwarding verified native form submissions on Paper 26.3 and opening personal pages after switching to Fabric 26.3. Velocity 4.4.1 in offline mode with modern forwarding to Fabric 26.4 (Loader 0.20.1 and Fabric API 0.169.2) verified the original six sections, typed inputs, the chat fallback and the home lifecycle. The test checked native click IDs and the absence of command actions in dialog packets. The 26.4 client code routes those events through `sendCustomAction`. Graphical rendering and authenticated clients remain unverified for these menus.

The earlier single-option controls ran with two simulated players on standalone Paper 26.3 build 273 and on offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4. Packet checks covered native single-option inputs, the absence of checkboxes, colors, adding a friend, allowing a visit without automatic acceptance and blocking a summon independently. The Velocity check also sent a private message through Friends or Group and verified rejection after removing the friend. A local MariaDB 13.1.2 test database exercised invitation filters and friend removal alongside the file-backed tests.

### Immediate settings and group menus

Two simulated clients on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 checked creation, invitations, acceptance, banning, unbanning and disbanding. Both runs verified that a muted group message stayed hidden and the next message arrived after enabling that group under Subscribed channels.

The Fabric 26.4 run also covered all eight sections, Back, malformed input recovery, immediate saves across reconnect, public joining, renaming, selection of roster entries, promotion, demotion, removal, transfer, leaving and invitation revocation. Six page updates contained no clear-dialog packet. Done sent one. Standalone Forge and NeoForge 26.3 and a Velocity 4.3.1 switch from Paper to Fabric 26.3 passed the updated native click checks. These are packet-level tests. The graphical transitions and authenticated login remain unverified for this change.

### Friendships and group password dialogs

Two simulated offline-mode players on standalone Paper 26.3 build 273 and Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified friend requests, decline, acceptance, online status and removal. Both runs created password-protected groups, changed the password, rejected the old password, enabled listing and joined through Browse groups. The test passwords were absent from the checked logs and saved social state.

The Velocity run also checked presence across reconnects, Friends-only direct messages before and after removal, setting a password on a public group, joining a hidden group by name and removing the password. MariaDB tests exercised simultaneous opposite requests and migration of one-way contacts. The tests used protocol clients and did not verify graphical rendering.

### Fabric forwarding with Floodgate

Floodgate can consume the hello packet before Moonbase sees it. Keep the Fabric `QUERY_START` fallback registered even with early send enabled. Only replay a hello that Moonbase intercepted. A prefilled profile still needs a verified Velocity reply before permission lookups.

Offline-mode Velocity 4.4.1 with Floodgate b143 and PROXY protocol verified Java and simulated unlinked Floodgate logins on Fabric 26.3, 26.4 and 26.4.1 with Floodgate b69, b70 and b71 respectively. Both early-send settings produced one forwarding request per login and preserved the Floodgate UUID. On 26.4.1, server switches and standalone logins passed, and linked servers rejected declined requests and mismatched forwarding secrets. These checks used synthetic Floodgate data without a live Geyser client or Microsoft authentication.

## Publishing

- Set the release version in `gradle.properties` using `projectVersion`. Use a plain major.minor.patch version for new releases so GitHub and Modrinth publish stable releases with a matching `vX.Y.Z` Git tag. Keep the Modrinth loader, game version, dependency, and filename mapping in `gradle/modrinth/targets.json` in sync with the build targets. Paper and Purpur use one Modrinth version when their supported game versions match.
- Configure the repository's `modrinth` Actions environment with `MODRINTH_PROJECT_ID` as a variable and `MODRINTH_TOKEN` as a secret. Use a Modrinth personal access token with permission to create versions on the chosen project. Keep the project set to dedicated servers only and set its license to match the repository.
- Push a `projectVersion` change to `main` to publish to Modrinth and create the matching GitHub release. CI compares the version at the previous `main` tip with the version at the new tip. For a credential-free Modrinth preview, run **Moonbase CI** from GitHub Actions with **preview** checked. Rerun the original version-change workflow to retry a failed release. The GitHub release also attaches a copy of each jar with the `-<version>` suffix removed, for the README's latest-release links; the job fails if a jar name does not end in the release version. Commit subjects since the preceding version tag supply the changelog.
- To verify locally, run `./gradlew check releaseArtifacts`, then `python3 .github/scripts/publish_modrinth.py build/releases /path/to/changelog.md`. A live retry resumes when prior uploads match the expected version, loader, game versions, release channel, and jar hash. If a version already exists with different bytes, bump `projectVersion`.

### Online friend actions

Two simulated players on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 opened a friend’s stats, went Back, sent a literal slash-prefixed message and invited the friend to a group. Both runs verified that shared groups disappear from the picker. Paper also checked a blocked summon and both invitation entry points. The linked run checked replies, visit confirmation, both teleport request directions and rejection of open message drafts after logout or friendship removal. These were protocol tests without a graphical client.

### Offline friends and gameplay

Simulated players on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified last online, saved profile counters and native mail delivery after reconnect. Paper exercised the Power tools button. The linked test verified a player without the power tool permission could not see that control, then checked private death coordinates after reconnecting and dying. File and MariaDB tests covered freezing public counters at vanish and ignoring samples from stale sessions. Graphical client rendering was not tested.

### Gameplay preferences

Two simulated clients on standalone Paper 26.3 build 273, Fabric 26.4, Forge 26.3 and NeoForge 26.3 verified the grey Back label, both native sliders, coordinates and a warning for a damaged offhand pickaxe. Packet checks verified that only the player who selected noon and rain received the fixed clock and precipitation. Offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 passed the same checks and verified saved thresholds, HUD and time after reconnect, plus both slider resets. After setting a one-minute timeout just after login, an idle player received the AFK notice 64 seconds after login and successfully returned with `/afk off`. These were protocol checks without graphical rendering.

### Menu tooltips

Protocol clients verified native button tooltips on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4. The Paper smoke test checks the generated pause menu and counts tooltip fields on every multi-action page it visits. The linked test checked the hub and opened all eight sections. Mouse hover rendering was not checked in a graphical client.

### Friend teleport auto-accept

The friend toggle uses the same UUID-based teleport preferences as the legacy chat command. It accepts allowed `/tpa` requests only. Removing a friendship through the menu clears individual auto-accept in both directions. The global setting remains separate.

Simulated clients on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified both request labels, the confirmation tooltip, automatic `/tpa`, manual `/tpahere`, offline changes, reconnect and revocation by the other friend. The linked run used one proxy. A raw `/tpa` sent immediately after `/mail read` was reported as unknown on the preview with a 50 ms command rate limit. Spacing the commands by 120 ms and using the native friend request button both passed.

### Chat notification defaults

A fresh simulated client through offline-mode Velocity 4.4.1 and Fabric 26.4 received green ON labels for both Death messages and Advancements in Chat settings. The same preview verified online and offline friends and pending requests on the Friends page. These checks inspected the dialog packets.

### Friends list layout

Simulated clients on standalone Paper 26.3 build 273 and offline-mode Velocity with modern forwarding to Fabric 26.4 opened the first friend directly below the summary, used Back from the separate request form, sent a request and tested decline, acceptance and removal. A shared test checks that Back and submission retain the second list page. Graphical rendering was not checked.

### Native menu icons

`DialogIcon` uses Minecraft item atlas sprites and ID-only player profiles. Keep icon selection independent of custom labels. Paper decodes the same literal components through Adventure. Check each new sprite under `assets/minecraft/textures/item` in every supported client version.

The 34 item textures were checked in the 26.1 through 26.4 client jars. Simulated clients verified native icon and head packets on standalone Paper 26.3 build 273 and Fabric 26.4. Offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified all eight hub icons, player UUIDs in stats and friend buttons, and a full 20-head leaderboard. These checks did not exercise graphical rendering or authenticated skin retrieval.


### Menu permissions and leaderboard paging

Offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 and LuckPerms verified a master denial with an explicit child grant, dashboard filtering, and revocation while Homes and Gameplay were open. Denying the relevant menu sections left `/sethome`, `/fullbright` and `/playtimetop` usable. A simulated player on the preview verified ten rows, the second page starting at rank 11 and changing period returning to page one. Standalone Paper 26.3 build 273 passed the smoke suite. These checks inspected packets, without graphical rendering or authenticated login.

### Bed travel from Homes

The Homes button uses the bare `bed` selection so a saved home named Bed stays independent. The initial click requires Homes access. The `bed !confirm` follow-up stays local, just like confirmation after typing `/bed`. Simulated clients on standalone Paper 26.3 build 273 and offline-mode Velocity 4.4.1 with modern forwarding to Fabric 26.4 verified missing and set respawn points. The linked run also verified confirmation. The test used a command-set spawn point and inspected packets.

### Combat logging

Fabric runs session cleanup at the head of `PlayerList.remove`. Fabric API can fire its disconnect event on channel inactivity, before the game thread reaches `ServerGamePacketListenerImpl.onDisconnect` and checks the tag.

Simulated offline clients on standalone Paper 26.3 build 273, Forge 66.1.11 and NeoForge 26.3.0.119 verified both action bars, hiding the countdown in Gameplay and an item drop on logout. Offline-mode Velocity 4.3.1 with modern forwarding to Fabric 26.3 also verified a nine-second override, a server-specific LuckPerms bypass, ignored generic damage and retained inventory after reconnect for exempt and expired players. Tests used player-attributed damage commands and inspected packets and world state. Graphical rendering and authenticated login were not tested.

### Friendship and teleport consent

Simulated offline-mode clients passed the standalone Paper 26.3 build 273 smoke suite. A separate run used Velocity 4.4.1 with modern forwarding to Paper 26.3 build 273, LuckPerms, LibertyBans and MariaDB 13.1.2. It verified friend request decline and acceptance, a private message from the friend menu, automatic approval for a trusted visitor and a return to manual approval after removal. Cross-proxy revocation was tested with two MariaDB stores sharing a database. The network run used one proxy and did not cover authenticated login or graphical rendering.

### Settings submenus and teleport picker

Simulated offline-mode clients verified the shared Settings menu, AFK timeout, friend request opt-out and both teleport request directions on standalone Paper 26.3 build 273. The same build behind Velocity 4.4.1 with modern forwarding, LuckPerms, LibertyBans and MariaDB 13.1.2 passed with both players on one backend and with a player on each of two backends. With lobby in `no-outgoing`, the lobby player could only summon and the other player could only visit. Audience restrictions hid the lobby player until a friendship was accepted. The cross-server checks covered denial in both directions. An accepted visit switched the visitor to the lobby, confirmed arrival at the host and reopened Friends Settings on the new backend. Client jars for 26.1 through 26.4 and 26.4.1 contain the new item sprites. Authenticated login and graphical rendering were not tested.

### Friend request player picker

Simulated offline-mode clients on standalone Paper 26.3 build 273 verified opt-out, rejection of a stale click, sending from the player list, decline and acceptance. On Velocity 4.4.1 with modern forwarding to Fabric 26.4, a simulated client verified the two preview players’ names and heads, sorting, Refresh, Back and the Teleport picker. Authenticated login and graphical rendering were not tested.

### Group invitation player picker

Simulated offline-mode clients on standalone Paper 26.3 build 273 sent an invitation by selecting a player head, verified the pending recipient disappeared from the list, declined the invitation and accepted a new one sent from the friend menu. On Velocity 4.4.1 with modern forwarding to Fabric 26.4, a simulated client verified player heads, sorting, Refresh and Back for a temporary group and opened the Friends and Teleport lists. Authenticated login and graphical rendering were not tested.

### Command access without dialogs

Simulated offline-mode clients passed the standalone Paper 26.3 build 273 smoke suite. The command-only checks covered text mode, AFK timeout, durability threshold, time, weather, teleport audience selection, bed confirmation and sending and declining a friend request. The same sequence passed on Velocity 4.4.1 with modern forwarding to Fabric 26.4, along with restoring the native menu, accepting a friend request, granting auto-accept, removing a friend and revoking trust, listing teleport destinations and sending a group invitation. The preview uses a 50 ms command rate limit. A rapid command sequence returned an unknown command, then passed with 500 ms intervals. The tests used modern protocols in text mode. They did not cover a translated legacy client, authenticated login or graphical rendering.

### Change Channel shortcut

Simulated offline-mode clients verified the main menu shortcut and Back on standalone Paper 26.3 build 273 and Velocity 4.4.1 with modern forwarding to Fabric 26.4. The linked test also checked the generated two-column menu’s last row, switched between Global and Local, and verified that Back from the nested shortcut returns to Chat Settings. Authenticated login and graphical rendering were not tested.

### Join Group Voice shortcut

Simulated offline-mode clients using Plasmo Voice 2.2.1 and Groups 2.0.0-beta.2 verified the shortcut on standalone Paper 26.3 build 273 and on Velocity 4.4.1 with modern forwarding to Paper. Joining the starred group and joining another group from its details preserved text selection. An outsider saw a generic listing and needed a password. On the proxy a stale click after a kick failed the membership check. The proxy logged a missing backend AES key during connection, then both voice clients connected. These checks covered room membership and access, without testing audio playback, graphical rendering or authenticated login.

### Chat, mail and teleport regression checks

Simulated offline-mode clients passed the standalone Paper 26.3 build 273 smoke suite. The temporary world disables natural mob spawning because a slime killed an idle client during offline friend checks. Hard difficulty remains enabled for the lightning checks.

Two simulated clients on Velocity 4.4.1 with modern forwarding to Paper 26.3 build 273 verified global chat, shared coordinates, a two-diamond item link, rejection of extra `/tpauto` arguments, disabling auto-accept, requesting and accepting a teleport, `/msg`, `/reply`, mail delivery and reading, and `/playtime`. The run used a single backend and offline-mode login. Authenticated login and graphical rendering were not tested.

### Limbo vanish confirmation

An offline-mode simulated client on Velocity 4.4.1 with modern forwarding reproduced the hidden-login disconnect on Paper 26.3 build 273 without Moonbase. After adding that server to `backend-link.limbo-servers` and reloading, login, both vanish toggles, `/moonbase network` and switches to linked Paper, back to limbo and back to linked Paper passed. The linked server retained its regular status even when listed. A rapid command after the network check returned unknown command. With 500 ms between commands, unvanish on linked Paper passed. This used an unlinked server as a stand-in and did not test a specific limbo implementation or authenticated login.

### AFK and sleeping

Four simulated offline-mode clients on Paper 26.3 build 273, standalone and behind Velocity 4.4.1 with modern forwarding, verified manual and automatic AFK, return and logout. At 50% one sleeper among three active players stayed in bed. The night skipped when another player went AFK. A proxy command restored the returning player's eligibility. Fabric 26.1 through 26.4 tests exercised both native sleep checks. The full build passed. No authenticated or graphical client was tested.
