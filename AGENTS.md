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
| `fabric-26.3`, `fabric-26.4` | Gradle target directories using `fabric-platform/build.gradle.kts` |
| `forge-platform`, `neoforge-platform` | Loader-specific initialization, payloads, and forwarding integration |
| `placeholder-bridge` | Backend placeholder resolution and its wire protocol |

## Proxy and backend ownership

- Velocity is the authority for linked installations. It owns chat routes and network permissions, config and template distribution, network commands, playtime, and last-seen data. Linked backends apply authorized game-thread operations and keep backend-local homes, warps, spawn, and logout positions.
- Standalone backends load their local `config.properties` and track local sessions. Preserve the standalone paths when changing the shared utility commands. Linked backends fetch configuration even with zero players connected.
- Keep Velocity's network command set and backend command registration in sync. Update `UtilityCommands.PROXY_COMMANDS`, the proxy dispatcher, and the platform entry points together. Preserve vanilla command roots when the modded backend registers an Apolune command with the same name.
- Use `VelocityAccessController` and platform permission adapters. Keep explicit LuckPerms denials authoritative and preserve server contexts. Protect visibility in player lookup, suggestions, listing, chat, and activity queries.
- LibertyBans owns player moderation. Use its existing decision for custom chat delivery. The feature scope excludes moderation commands, economy, nicknames, random teleport, and scripting.

## Network, sessions, and persistence

- Keep signed input processing and proxy routing coordinated. Backends process original signed packets and suppress duplicate native output. Keep the linked chat output server-authored. Exercise cancellation and rewriting with an actual proxy and backend pair when changing the bridge.
- Authenticate backend configuration requests and action frames. Bind replies to the requesting player, backend connection, and request ID. Retain replay, size, timeout, and stale-connection checks.
- Preserve teleport consent and target visibility. Treat transfer and arrival as separate operations. Check connection identity before applying an arrival action or accepting its response. Keep rollback and previous-position updates consistent if a transfer fails.
- Track playtime at the active authority. Settle the previous backend session when a player switches, preserve UUID identity through name changes, and prevent a stale disconnect from ending a newer session. Keep disk writes atomic and exclude downtime when reopening activity data.
- Use game-thread access for world, player, or inventory mutations on backends. Keep proxy storage calls and network waiting off proxy event threads where feasible.

## Configuration and outputs

- Bundled operator defaults live in `velocity/src/main/resources/config.yml` and `messages.yml`. Add missing keys through the existing migration and preserve user values and comments. Keep reload transactional.
- Add player-facing utility templates under `backend` in `messages.yml` with matching standalone fallbacks. Use the shared response prefix, even for error messages. Standalone overrides use `message.<key>` in `config.properties`.
- Pass names and other player-controlled text as literal placeholders. Administrator templates and trusted formatting metadata may contain MiniMessage.
- Keep configuration separate from runtime state. Never commit populated server directories, databases, logs, or deployment secrets. Link and forwarding secrets belong in the deployment environment.

## Build targets and artifacts

| Target | Command | Output |
| --- | --- | --- |
| Velocity | `:velocity:shadowJar` | `Apolune-Velocity-*.jar` |
| Paper and Purpur 26.3 | `:paper-platform:jar` | `Apolune-Paper-26.3-*.jar` |
| Fabric 26.3 | `:fabric-26.3:jar` | `Apolune-Fabric-26.3-*.jar` |
| Fabric 26.4 | `:fabric-26.4:jar` | `Apolune-Fabric-26.4-*.jar` |
| Forge 26.3 | `:forge-platform:jar` | `Apolune-Forge-26.3-*.jar` |
| NeoForge 26.3 | `:neoforge-platform:jar` | `Apolune-NeoForge-26.3-*.jar` |

- Register backend projects in `gradle/platform-targets.json`. Gradle settings and `.github/scripts/release_matrix.py` read it. Commit lightweight project directories for any shared builds that require them.
- Keep the shadow jar for Velocity and the runtime jar for each backend. The root `releaseArtifacts` task stages the current version under `build/releases`. Upgrade linked artifacts together when a change affects the wire protocol.
- Maintain the existing per-version Fabric adapters. Paper and Purpur share an artifact. Check Forge and NeoForge on their own runtimes. Forge currently uses Proxy Compatible Forge for Velocity forwarding. Apolune provides modern forwarding on Fabric and NeoForge.
- Preserve license notices when reusing upstream code and include the applicable notice in the shipped jars.

## Verification and GitHub Actions

- Run `./gradlew check releaseArtifacts` for a complete local build. For an isolated CI-equivalent build, run `./gradlew check releaseArtifacts -PreleaseBuildProjects=:fabric-26.4`. For the proxy, use `-PreleaseBuildProjects=":core :velocity"`. Each invocation replaces the staged output directory with its selected artifacts.
- Put shared backend logic tests where their source is compiled into the test classpath, typically in `velocity/src/test`. Exercise native hooks in the platform suites or a dedicated-server smoke test. Optional MariaDB tests skip when their test database details are absent.
- `.github/workflows/ci.yml` runs on main pushes, pull requests, and manual dispatch. The planning job emits the platform matrix. Build jobs independently run checks and stage one jar each. The final job verifies the set and attaches an `Apolune` artifact to the run. CI artifacts are build outputs. Publishing requires a separate workflow and explicit release intent.
- For integration changes, check standalone operation and a linked Velocity network when relevant. For a new backend version, check startup, forwarding, signed-input behavior, and a representative cross-backend operation. State which runtime and authentication mode you verified.
