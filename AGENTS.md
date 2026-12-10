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
- Keep Velocity's network command set and backend registration in sync. Update `UtilityCommands`, `ChatCommandNames`, and the proxy dispatcher when adding an alias. Describe a new command's arguments in `CommandSyntax`; every platform builds its Brigadier argument names and suggestions from it through `CommandTree`. Always expose the `moonbase:` command name. Vanilla names that Moonbase can take over are listed in `UtilityCommands.VANILLA_OVERRIDES`. Each backend keeps the vanilla command at `/minecraft:<name>`, routes players to Moonbase only when that server's `vanilla-overrides` setting includes the name, and passes every other source to vanilla. Velocity forwards bare `tp`, `teleport`, and `list` to the backend, arguments intact, when that server does not override them or the player lacks the Moonbase permission. The `moonbase:` name always runs Moonbase on every platform.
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
- Preserve license notices when reusing upstream code and include the applicable notice in the shipped jars.

## Verification and GitHub Actions

- Run `./gradlew check releaseArtifacts` for a complete local build. For an isolated CI-equivalent build, run `./gradlew check releaseArtifacts -PreleaseBuildProjects=:fabric-26.4`. For the proxy, use `-PreleaseBuildProjects=":core :velocity"`. Each invocation replaces the staged output directory with its selected artifacts.
- Put shared backend logic tests where their source is compiled into the test classpath, typically in `velocity/src/test`. Exercise native hooks in the platform suites or a dedicated-server smoke test. Optional MariaDB tests skip when their test database details are absent.
- `.github/workflows/ci.yml` runs on main pushes, pull requests, and manual dispatch. The planning job emits the platform matrix. Build jobs independently run checks and stage one jar each. The assembly job verifies the set and attaches an `Moonbase` artifact to the run. Release jobs use that artifact after the checks pass.
- For integration changes, check standalone operation and a linked Velocity network when relevant. For a new backend version, check startup, forwarding, signed-input behavior, and a representative cross-backend operation. State which runtime and authentication mode you verified.

## Publishing

- Set the release version in `gradle.properties` using `projectVersion`. Use `-alpha` or `-beta` for prereleases, adding `.N` (for example `-alpha.2`) when a version needs more than one prerelease. Keep the Modrinth loader, game version, dependency, and filename mapping in `gradle/modrinth/targets.json` in sync with the build targets. Paper and Purpur use one Modrinth version when their supported game versions match.
- Configure the repository's `modrinth` Actions environment with `MODRINTH_PROJECT_ID` as a variable and `MODRINTH_TOKEN` as a secret. Use a Modrinth personal access token with permission to create versions on the chosen project. Keep the project set to dedicated servers only and set its license to match the repository.
- Push a `projectVersion` change to `main` to publish to Modrinth and create the matching GitHub release. CI compares the version at the previous `main` tip with the version at the new tip. For a credential-free Modrinth preview, run **Moonbase CI** from GitHub Actions with **preview** checked. Rerun the original version-change workflow to retry a failed release. Commit subjects since the preceding version tag supply the changelog.
- To verify locally, run `./gradlew check releaseArtifacts`, then `python3 .github/scripts/publish_modrinth.py build/releases /path/to/changelog.md`. A live retry resumes when prior uploads match the expected version, loader, game versions, release channel, and jar hash. If a version already exists with different bytes, bump `projectVersion`.
