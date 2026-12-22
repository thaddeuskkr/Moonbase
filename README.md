# Moonbase

Moonbase brings chat, groups, mail, teleports, homes and server utilities to a standalone Minecraft server or a Velocity network. Players can start with `/moonbase` for a clickable menu.

| Guide | What you’ll find |
| --- | --- |
| [Commands](docs/commands.md) | Player and staff commands, aliases, required and optional arguments, and examples |
| [Permissions](docs/permissions.md) | Default access, subpermissions, bypasses and where to grant each node |
| [Configuration](docs/configuration.md) | Setup, YAML settings, message templates, integrations and troubleshooting |

## Downloads and compatibility

[Latest release](https://github.com/thaddeuskkr/Moonbase/releases/latest) · [Velocity](https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Velocity.jar) · [Paper and Purpur](https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Paper.jar) · [Fabric 26.4](https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Fabric-26.4.jar) · [Forge 26.4](https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-Forge-26.4.jar) · [NeoForge 26.4](https://github.com/thaddeuskkr/Moonbase/releases/latest/download/Moonbase-NeoForge-26.4.jar)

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

## Install

**Standalone** — Put the matching jar in `plugins/` for Paper or Purpur, or `mods/` for Fabric, Forge or NeoForge. Install matching Fabric API on Fabric. Start without link or forwarding variables. Edit the generated files in `plugins/Moonbase/` or `config/moonbase/` and use `/moonbase reload`.

**Velocity network** — Install Moonbase, LuckPerms and LibertyBans on Velocity and a matching Moonbase jar on each backend. Keep backends private. Follow the [network setup](docs/configuration.md#velocity-network) to configure forwarding, the authenticated link and [chat permissions](docs/permissions.md#starter-roles). Manage settings in Velocity's `plugins/moonbase/`. Check `/moonbase doctor` and `/moonbase network` after restarting.

Open **Moonbase** from the Java pause menu or type `/moonbase settings`. Choose **Friends** or type [`/friends`](docs/commands.md#friends-by-command) to see who’s online and manage requests. Choose **Teleport** to request a visit. Under **Settings**, you can adjust teleport, chat and gameplay preferences or choose **Friends Settings** to control requests and alerts. [Customize the menu](docs/configuration.md#player-settings-menu) or use [commands without dialogs](docs/commands.md#playing-without-dialogs). Run `/moonbase settings textmode on` to keep settings and travel confirmations in chat.

With [sign permissions](docs/permissions.md#sign-formatting), mix Minecraft codes and MiniMessage on signs, or use [`/sign`](docs/commands.md#sign-formatting) to choose a line, color, gradient and style.

Optional integrations include [Discord](docs/configuration.md#discord), [Plasmo Voice, TAB and PacketEvents](docs/configuration.md#optional-integrations), [MariaDB and RabbitMQ](docs/configuration.md#storage-and-multiple-proxies).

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
