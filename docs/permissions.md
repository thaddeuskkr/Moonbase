# Moonbase permissions

[Installation](../README.md) · [Command syntax](commands.md) · [Configuration](configuration.md)

Use this guide to build roles. Start with a non-operator test account and grant only the actions it needs. In particular, broad wildcards can enable automatic vanish, private group access, social spy, mass inventory changes and permission bypasses.

[Defaults](#defaults) · [Chat](#chat-and-groups) · [Travel](#travel) · [Activity](#activity-and-information) · [Gameplay](#gameplay) · [Signs](#sign-formatting) · [Inventory](#inventory) · [Staff](#staff-and-diagnostics) · [Target permissions](#target-permissions) · [Exceptions](#exceptions-and-bypasses) · [Formatting](#chat-formatting) · [Placeholders](#external-placeholders) · [Paper](#paper-and-purpur-vanilla-permissions) · [Fabric](#fabric-vanilla-permissions)

## Defaults

**Linked check** tells you where to grant a node on a network. Velocity uses LuckPerms on the proxy. A backend checks its own player permissions, even when Velocity supplies its settings. Install and configure a provider there for granular control. On standalone servers grant all applicable nodes locally.

| Default in the tables | If no permission is set |
| --- | --- |
| Public | Available to ordinary players where the command runs. |
| Standalone public | Available on standalone servers. Grant explicitly on Velocity. |
| Restricted | Grant explicitly on Velocity. Backend operators normally receive these permissions, ordinary players do not. |

These are fallback values. Explicit denials apply before public or operator fallbacks. Another allowed path, such as a channel bypass, can still grant access. Settings, restrictions, visibility, ownership and membership checks still apply. Subpermissions below are restricted unless stated otherwise. Grant the base command as well.

- Paper and Purpur use server permissions. Fabric, Forge and NeoForge use LuckPerms when available and otherwise fall back to the built-in public and operator rules. `moonbase.vanish.join`, `moonbase.vanish.see`, `moonbase.bypass.combat_log` and `moonbase.socialspy.default` require explicit grants even for operators. Paper also defaults `moonbase.sudo.exempt` to false.
- For Velocity's contextual checks, `server` is the current backend. For example, deny `moonbase.channel.global.send` with `server=survival` to make global chat read-only there. Keep the receive node, remove any bypass and test with a real player on that backend. Grant join-time permissions without a backend context.
- Commands use canonical names. `/god` uses `moonbase.command.invuln`, `/gm` uses `moonbase.command.gamemode`, and `/msg` and `/moonbase:msg` both use `moonbase.command.message`. See [all aliases](commands.md). `/moonbase` on Velocity has no root permission. It checks each subcommand. Standalone also checks the root.
- If a bare vanilla command still works after a denial, check `/moonbase:<name>` and `/minecraft:<name>` separately. To prohibit the vanilla or plugin version too use [command restrictions](configuration.md#disabling-and-hiding-any-command).

### Starter roles

For a Velocity network, give ordinary players the following nodes for public channels, groups, DMs and mail. Remove a feature's lines if you do not offer it. Keep the default channel usable.

```text
moonbase.command.channel
moonbase.channel.local.send
moonbase.channel.local.receive
moonbase.channel.global.send
moonbase.channel.global.receive
moonbase.command.message
moonbase.command.reply
moonbase.command.me
moonbase.command.ignore
moonbase.command.dmtoggle
moonbase.command.mail
moonbase.command.group
moonbase.command.groupchat
moonbase.channel.group.send
moonbase.channel.group.receive
```

For a support role, add `moonbase.command.doctor` and `moonbase.command.network` on the proxy. For a builder who may fly only on creative, grant `moonbase.command.fly` on that backend. Leave `.others` and `.all` unset. For a VIP with five homes, set `utilities.homes.limits.vip: 5` and grant `moonbase.homes.vip` on each applicable backend.

## Chat and groups

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.moonbase` | Standalone only | Public | Use the standalone menu and root subcommands, including help. |
| `moonbase.command.channel` | Velocity | Standalone public | Browse or select channels and use quick commands such as `/g` and `/l`. Sending and receiving are separate. |
| `moonbase.command.message` | Velocity | Standalone public | Start a private message, including the intercepted vanilla message forms on Velocity. |
| `moonbase.command.reply` | Velocity | Standalone public | Reply to the last private conversation. |
| `moonbase.command.me` | Velocity | Standalone public | Send an action in the current route, subject to send access. |
| `moonbase.command.ignore` | Velocity | Standalone public | Toggle ignoring another player and manage the ignored list. |
| `moonbase.command.dmtoggle` | Velocity | Standalone public | Control incoming direct messages and mail. |
| `moonbase.command.mail` | Velocity | Standalone public | Read, send and clear your own mail and receive login reminders. |
| `moonbase.command.group` | Velocity | Standalone public | Use `/group`, manage invitations and memberships, send through `/group chat` or `send`, use group voice and homes within your role. |
| `moonbase.command.groupchat` | Velocity | Standalone public | Use `/groupchat` or `/gc` to switch or send to the selected group. |
| `moonbase.command.alert` | Velocity | Restricted | Open the in-chat Alerts menu, start, list and stop alerts. On Velocity, target one or more backends. |
| `moonbase.command.broadcast` | Velocity | Restricted | Send a server-wide or network-wide announcement. |
| `moonbase.command.serverbroadcast` | Velocity | Restricted | Broadcast to named backends. Velocity only. |
| `moonbase.command.clearchat` | Velocity | Restricted | Clear a configured channel's chat display within its scope. |
| `moonbase.command.socialspy` | Velocity | Restricted | Toggle monitoring of eligible conversations. Treat as access to private chat. |
| `moonbase.command.discord` | Velocity | Restricted | Check, generate or remove your own account link. Requires the Velocity bot. |

### Channel permissions

Standalone grants both directions for local, global and group by default. On Velocity grant each direction independently. Replace `<id>` with the channel ID in lower case, changing hyphens to underscores. Use `staff_chat` for `staff-chat` even if its alias is `sc`. Avoid IDs that produce the same node.

| Node | Effect |
| --- | --- |
| `moonbase.channel.local.send` | Send to the default server-local channel. |
| `moonbase.channel.local.receive` | Read that channel on the same backend. |
| `moonbase.channel.global.send` | Send to the default network-wide channel. |
| `moonbase.channel.global.receive` | Read global chat. |
| `moonbase.channel.group.send` | Send to a group you belong to. |
| `moonbase.channel.group.receive` | Receive other members' chat in your groups, subject to your preferences. |
| `moonbase.channel.<id>.send` | Send to that configured public channel. |
| `moonbase.channel.<id>.receive` | Read that channel, including Discord talkback within the route. |
| `moonbase.command.channel.others` | Supply a player to `/channel`. Velocity can force a public selection without giving send access. Standalone requires send access. Selecting a group still requires membership. |
| `moonbase.command.channel.all` | Use `/channel <channel> *`. Also requires `.others`. |
| `moonbase.bypass.channel_restrictions` | Bypass channel send and receive gates, including group channel permissions. Group membership, visibility and moderation still apply. |
| `moonbase.bypass.private_groups` | Discover hidden groups and join without an invitation or password. Bans and membership limits still apply. Velocity suppresses the member notice on a non-public `/group join` with this bypass. |
| `moonbase.bypass.group_join_notifications` | On Velocity, silently join or accept an invitation. Grant to the joining player. |
| `moonbase.socialspy.default` | Enable spy on login if the player also has `moonbase.command.socialspy`. |
| `moonbase.bypass.global_player_notifications` | Receive global join and leave notices and server-switch notices on Velocity instead of local duplicates. Does not reveal hidden sessions. |
| `moonbase.bypass.chat_clear` | Keep chat history when someone clears chat. |
| `moonbase.bypass.ratelimit` | Skip Velocity's chat rate limit. Length and pending work limits remain. |
| `moonbase.bypass.links` | Allow detected links in moderated messages, including `http://`, `https://` and `www.` links. |

There are no separate group owner, manager, invitation, tag or voice grants. Membership gives ordinary group actions. Managers can also manage group homes, revoke invitations and remove ordinary members. Owners control privacy, appearance, bans, roles, transfer and deletion. See [group commands](commands.md#groups).

## Travel

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.tpa` | Velocity | Public | Request a visit to a player. |
| `moonbase.command.tpahere` | Velocity | Public | Ask a player to visit you. |
| `moonbase.command.tpaall` | Velocity | Restricted | Invite all eligible players to you. |
| `moonbase.command.tpaccept` | Velocity | Public | Accept an incoming request. |
| `moonbase.command.tpunsafe` | Velocity | Public | Confirm your own unsafe landing once within 30 seconds of the warning. |
| `moonbase.command.tpdeny` | Velocity | Public | Reject an incoming request. |
| `moonbase.command.tpacancel` | Velocity | Public | Withdraw outgoing requests. |
| `moonbase.command.tpauto` | Velocity | Public | Set global and per-friend teleport auto-accept. |
| `moonbase.command.tptoggle` | Velocity | Public | Set whether you allow incoming teleports. |
| `moonbase.command.tp` | Velocity | Restricted | Teleport to a visible player, respecting opt-out. |
| `moonbase.command.tpo` | Velocity | Restricted | Teleport to a visible player despite opt-out. |
| `moonbase.command.tphere` | Velocity | Restricted | Bring a player to you, respecting opt-out. |
| `moonbase.command.tpohere` | Velocity | Restricted | Bring a player despite opt-out. |
| `moonbase.command.tpall` | Velocity | Restricted | Move eligible players to you or a named destination without requests. |
| `moonbase.command.tpoffline` | Velocity | Restricted | Visit a known offline logout position, including through `/tp` with its base grant. |
| `moonbase.command.tppos` | Backend | Restricted | Go to coordinates. For the `/tp x y z` form also grant `moonbase.command.tp` on the proxy when linked. |
| `moonbase.command.back` | Velocity | Public | Return to the previous position. |
| `moonbase.command.home` | Backend | Public | Travel to a personal home. |
| `moonbase.command.homes` | Backend | Public | Browse personal homes. |
| `moonbase.command.sethome` | Backend | Public | Save or replace a personal home. |
| `moonbase.command.delhome` | Backend | Public | Delete a home and its shares. |
| `moonbase.command.renamehome` | Backend | Public | Rename a home. |
| `moonbase.command.sharehome` | Backend | Public | List outgoing grants or share a home. |
| `moonbase.command.unsharehome` | Backend | Public | Revoke a home share. |
| `moonbase.command.sharedhomes` | Backend | Public | Browse incoming shares. |
| `moonbase.command.sharedhome` | Backend | Public | Visit a home shared with you. |
| `moonbase.command.warp` | Backend | Public | Browse via `/warp` or travel to a warp. |
| `moonbase.command.warps` | Backend | Public | List accessible warps. |
| `moonbase.command.warpinfo` | Backend | Public | Inspect a warp's coordinates and orientation. |
| `moonbase.command.setwarp` | Backend | Restricted | Create or overwrite a public warp. |
| `moonbase.command.delwarp` | Backend | Restricted | Remove a warp. |
| `moonbase.command.spawn` | Backend | Public | Go to spawn. |
| `moonbase.command.setspawn` | Backend | Restricted | Redefine Moonbase spawn. |
| `moonbase.command.bed` | Backend | Public | Go to your bed. |
| `moonbase.command.world` | Backend | Restricted | Switch loaded worlds or dimensions. |
| `moonbase.command.top` | Backend | Restricted | Reach the highest suitable block above you. |
| `moonbase.command.bottom` | Backend | Restricted | Reach the lowest safe position below you. |
| `moonbase.command.jump` | Backend | Restricted | Jump to a block in sight. |

**Coordinate exception.** On a network, `/tppos` runs on the backend. The coordinate form of `/tp` checks both `moonbase.command.tp` and `moonbase.command.tppos` on Velocity before sending the move. Apply consistent rules on both sides.

| Additional permission | Effect |
| --- | --- |
| `moonbase.command.tpaall.others` | Name a destination for mass requests. |
| `moonbase.command.tpauto.others` | Change another player's automatic acceptance. This can waive future confirmation. |
| `moonbase.command.tptoggle.others` | Change another player's teleport opt-out. |
| `moonbase.command.tp.others` | Move the first named player to the second with `/tp`. |
| `moonbase.command.tpo.others` | Do the same with `/tpo`, bypassing opt-out. |
| `moonbase.command.back.death` | Record death locations for `/back` when `back-on-death` is enabled. Grant on the backend that records the death. |
| `moonbase.command.home.others` | Travel to another online player's home via `player:name`. |
| `moonbase.command.homes.others` | List another player's homes via `player:`. |
| `moonbase.command.sethome.others` | Save your position as another player's home without their normal limit. |
| `moonbase.command.delhome.others` | Delete someone else's home. |
| `moonbase.command.renamehome.others` | Rename someone else's home. |
| `moonbase.command.spawn.others` | Send a named player to spawn. |
| `moonbase.command.warp.others` | Send a named player to a warp. |
| `moonbase.homes.<tier>` | Qualify for the configured home tier. The highest applicable limit wins, including the default. |
| `moonbase.homes.unlimited` | Remove the personal home count limit. Group limits are independent. |
| `moonbase.warps.<name>` | With per-warp permissions enabled, use, list and inspect this lower-case warp, e.g. `moonbase.warps.shop`. Creation and deletion use their own command grants. |

## Activity and information

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.help` | Backend | Public | Show the backend's short `/help` text. `/moonbase help` is separate. |
| `moonbase.command.rules` | Backend | Public | Read the configured rules. |
| `moonbase.command.motd` | Backend | Public | Read the message of the day. |
| `moonbase.command.afk` | Velocity | Public | Set or toggle AFK manually. |
| `moonbase.command.profile` | Velocity | Public | View your card or another player's public profile. |
| `moonbase.command.playtime` | Velocity | Public | View your own time and server breakdown. |
| `moonbase.command.playtimetop` | Velocity | Public | View public rankings, including other players' totals. |
| `moonbase.command.seen` | Velocity | Public | Check public presence and last seen for a named player. |
| `moonbase.command.whois` | Velocity | Restricted | View public presence and lifetime time together. This independently exposes playtime. |
| `moonbase.command.list` | Velocity | Public | List visible online players. |
| `moonbase.command.ping` | Velocity | Public | Check your own latency. |
| `moonbase.command.near` | Backend | Public | List nearby visible players. |
| `moonbase.command.getpos` | Backend | Public | See your coordinates and facing. |
| `moonbase.command.depth` | Backend | Public | Check height relative to sea level. |
| `moonbase.command.nethercoords` | Backend | Public | Convert Overworld and Nether coordinates. |
| `moonbase.command.sign` | Backend | Restricted | Open the [sign editor](#sign-formatting) for the sign in sight or the next sign you right-click. |
| `moonbase.command.sit` | Backend | Public | Sit in place or use Click to Sit. |
| `moonbase.command.compass` | Backend | Public | Read your direction and bearing. |
| `moonbase.command.serverinfo` | Backend | Restricted | Inspect backend memory use. |

| Additional permission | Effect |
| --- | --- |
| `moonbase.command.playtime.others` | Query another player's time and allow the profile playtime entry where `playtime` is available. |
| `moonbase.command.ping.others` | Use the player argument to check latency, even when naming yourself. |
| `moonbase.command.getpos.others` | Use the player argument to request a position, even when naming yourself. |

## Settings menu

All nine menu permissions are **on by default**. On a linked network set them on Velocity. On a standalone server set them locally. The main permission is required even if a player has an explicit section grant.

| Permission | Access |
| --- | --- |
| `moonbase.settings` | Personal settings, including native pages, the chat panel and direct `/moonbase settings` changes |
| `moonbase.settings.homes` | Homes and home management |
| `moonbase.settings.friends` | The Friends menu, [`/friends` and `/friend`](commands.md#friends-by-command), friend requests, and request, acceptance, join and leave alerts |
| `moonbase.settings.groups` | Groups, membership and group invitations from a friend’s page |
| `moonbase.settings.chat` | Chat preferences, group voice auto-join (also requires `moonbase.command.group`), group subscriptions, notifications, ignored players, and messaging or mailing friends |
| `moonbase.settings.teleport` | Teleport player list, requests, teleport preferences and per-friend auto-accept |
| `moonbase.settings.gameplay` | Gameplay preferences and sliders |
| `moonbase.settings.stats` | Player Stats and View Stats on a friend’s page |
| `moonbase.settings.leaderboards` | Leaderboards (the `leaders` button in YAML) |

Both `moonbase.settings` and `moonbase.settings.friends` are required for [friend management](commands.md#friends-by-command) through `/friends`, `/friend`, `/moonbase friends` and the **Friends** button in the pause menu and `/moonbase settings`. The same grants control request and alert preferences under `/moonbase settings friends-settings`.

Denying a section preserves saved preferences and access to independently permissioned commands. For example, deny `moonbase.settings.homes` to restrict the menu while keeping `/home` and `/sethome` available to players with those command permissions. Travel confirmations for typed commands and the separate `/moonbase staff` panel keep their own checks. The shared pause menu can still display restricted buttons. The personalized menu hides them and the server checks access again on click.

`/moonbase settings` checks the command behind each control. For example, per-friend auto-accept uses `tpauto`, invitations and group delivery use `group` and unblocking uses `ignore`. Notification switches depend on enabled features. Subscriptions require receive access. The `textmode` command requires only the parent settings permission. The `invite` player list checks the Groups section and `group`, even for an inactive group. Both players must be visible to one another to send a friend request. Online friend actions require the corresponding menu section and permission. Messaging uses `message`, asking to teleport to them uses `tpa`, asking them to teleport to you uses `tpahere`, invitations use `group` and stats use `profile`. Group password and listing controls require group ownership. Offline friend actions check `mail`, `profile` and `seen` separately. Private death coordinates and the coordinates HUD require `getpos` and power tools use `powertooltoggle`. Direction and travel confirmation settings require `tptoggle`, automatic detection and the timeout slider require `afk`, stats use `profile` and leaderboards use `playtimetop`. The current backend checks `homes` and each individual home action. **Teleport to Bed** requires `moonbase.command.bed`.

## Gameplay

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.gamemode` | Backend | Restricted | Set your game mode, including via mode shortcuts. |
| `moonbase.command.fly` | Backend | Restricted | Toggle flight. |
| `moonbase.command.invuln` | Backend | Restricted | Toggle invulnerability, including `/god`. |
| `moonbase.command.speed` | Backend | Restricted | Set walking or flying speed using `/speed`. |
| `moonbase.command.walkspeed` | Backend | Restricted | Set walking speed using `/walkspeed`. |
| `moonbase.command.flyspeed` | Backend | Restricted | Set flying speed using `/flyspeed`. |
| `moonbase.command.heal` | Backend | Restricted | Restore health. |
| `moonbase.command.feed` | Backend | Restricted | Restore hunger. |
| `moonbase.command.rest` | Backend | Restricted | Reset time since rest. |
| `moonbase.command.extinguish` | Backend | Restricted | Put out fire on a player. |
| `moonbase.settings.direction` | Velocity | Public | Show compass direction. |
| `moonbase.settings.biome` | Velocity | Public | Show biome. |
| `moonbase.settings.clock` | Velocity | Public | Show world time. |
| `moonbase.settings.refill` | Velocity | Public | Refill depleted stacks. |
| `moonbase.settings.sitting` | Velocity | Public | Enable Click to Sit. The backend also checks `moonbase.command.sit` when you click. |
| `moonbase.settings.durability` | Velocity | Public | Configure and receive private equipment warnings. |
| `moonbase.settings.personaltime` | Velocity | Public | Choose a personal time of day. |
| `moonbase.settings.personalweather` | Velocity | Public | Choose personal weather. |
| `moonbase.command.fullbright` | Velocity | Restricted | Use client-side Night Vision through the command or personal settings. |
| `moonbase.command.suicide` | Backend | Public | Kill your own character. |
| `moonbase.command.lightning` | Backend | Restricted | Strike a block in sight, potentially starting fires, or use the targeted effect. |
| `moonbase.command.kittycannon` | Backend | Restricted | Launch a harmless kitten. |
| `moonbase.command.time` | Backend | Restricted | Read or change world time. |
| `moonbase.command.day` | Backend | Restricted | Set day even without `/time`. |
| `moonbase.command.night` | Backend | Restricted | Set night even without `/time`. |
| `moonbase.command.weather` | Backend | Restricted | Change weather and duration, including `/sun` and `/rain`. |
| `moonbase.command.powertool` | Velocity | Restricted | Bind, inspect, remove and trigger item commands with current permissions. |
| `moonbase.command.powertooltoggle` | Velocity | Restricted | Pause or resume your bindings. |

## Inventory

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.item` | Backend | Restricted | Spawn items for yourself. |
| `moonbase.command.give` | Backend | Restricted | Give items to a single player, including another player. No `.others` grant needed. |
| `moonbase.command.itemdb` | Backend | Public | Inspect a held item or look up an item ID. |
| `moonbase.command.more` | Backend | Restricted | Fill a held stack. |
| `moonbase.command.hat` | Backend | Restricted | Swap a held item with headgear. |
| `moonbase.command.repair` | Backend | Restricted | Repair a held item within server policy. |
| `moonbase.command.itemname` | Backend | Restricted | Change or clear a custom name. |
| `moonbase.command.itemlore` | Backend | Restricted | Add, replace and clear lore. |
| `moonbase.command.enchant` | Backend | Restricted | Add or remove a compatible enchantment. |
| `moonbase.command.exp` | Backend | Restricted | Read your experience level. Changes require an extra grant. |
| `moonbase.command.clearinventory` | Backend | Restricted | Erase inventory contents. |
| `moonbase.command.invsee` | Backend | Restricted | Inspect another player's inventory read-only. |
| `moonbase.command.unlimited` | Backend | Restricted | Toggle unlimited block placement and manage your selections. |
| `moonbase.command.enderchest` | Backend | Restricted | Open your ender chest. |
| `moonbase.command.workbench` | Backend | Restricted | Open crafting. |
| `moonbase.command.anvil` | Backend | Restricted | Open an anvil. |
| `moonbase.command.grindstone` | Backend | Restricted | Open a grindstone. |
| `moonbase.command.stonecutter` | Backend | Restricted | Open a stonecutter. |
| `moonbase.command.cartographytable` | Backend | Restricted | Open a cartography table. |
| `moonbase.command.smithingtable` | Backend | Restricted | Open a smithing table. |
| `moonbase.command.loom` | Backend | Restricted | Open a loom. |
| `moonbase.command.wastebin` | Backend | Restricted | Open a disposal inventory. |

## Staff and diagnostics

| Permission | Linked check | Default | Grants |
| --- | --- | --- | --- |
| `moonbase.command.doctor` | Velocity | Restricted | Inspect configuration, storage, integrations and link health. |
| `moonbase.command.network` | Velocity | Restricted | Inspect backend reports, versions and settings acknowledgements or confirm standalone mode. |
| `moonbase.command.debug` | Velocity | Restricted | Inspect one visible online player's routing, preferences and selected permissions. |
| `moonbase.command.reload` | Velocity | Restricted | Apply configuration and template edits. |
| `moonbase.command.sudo` | Velocity | Restricted | Dispatch a command as another player using that player's permissions. Treat as highly privileged. |
| `moonbase.command.vanish` | Velocity | Restricted | Hide yourself or reappear. |

`/moonbase staff` appears with access to alerts, any diagnostic, vanish or social spy. The **Alerts** shortcut requires `moonbase.command.alert`. `/moonbase staff vanish <on|off>` needs `moonbase.command.vanish` and `/moonbase staff socialspy <on|off>` needs `moonbase.command.socialspy`. Discord slash commands use [Discord roles](configuration.md#discord) separately from Minecraft permissions.

## Target permissions

Grant the base permission first. The middle column allows a single **other** target. The last allows the literal `*` for all visible players on that backend, including the sender. These utilities check `.all` independently. Tab can suggest `*` even if the sender lacks `.others`. Grant both to staff who need individual names and the wildcard. [`/channel`](#channel-permissions) requires both grants for `*`.

| Command | Single other player | All visible players |
| --- | --- | --- |
| `/clearinventory` | `moonbase.command.clearinventory.others` | `moonbase.command.clearinventory.all` |
| `/exp` | `moonbase.command.exp.others` | `moonbase.command.exp.all` |
| `/extinguish` | `moonbase.command.extinguish.others` | `moonbase.command.extinguish.all` |
| `/feed` | `moonbase.command.feed.others` | `moonbase.command.feed.all` |
| `/fly` | `moonbase.command.fly.others` | `moonbase.command.fly.all` |
| `/flyspeed` | `moonbase.command.flyspeed.others` | `moonbase.command.flyspeed.all` |
| `/gamemode` | `moonbase.command.gamemode.others` | `moonbase.command.gamemode.all` |
| `/heal` | `moonbase.command.heal.others` | `moonbase.command.heal.all` |
| `/invuln` | `moonbase.command.invuln.others` | `moonbase.command.invuln.all` |
| `/lightning` | `moonbase.command.lightning.others` | `moonbase.command.lightning.all` |
| `/rest` | `moonbase.command.rest.others` | `moonbase.command.rest.all` |
| `/speed` | `moonbase.command.speed.others` | `moonbase.command.speed.all` |
| `/walkspeed` | `moonbase.command.walkspeed.others` | `moonbase.command.walkspeed.all` |
| `/give` | Already covered by `moonbase.command.give` | `moonbase.command.give.all` |

`moonbase.command.exp.change` additionally permits `reset`, `set`, `give` and `add`. For example, `/xp give Alex 5` requires `moonbase.command.exp`, `moonbase.command.exp.change` and `moonbase.command.exp.others`. `/xp show Alex` leaves out the change grant.

The `.all` suffix is unrelated to `/tpall` or `/tpaall`. Those are commands with their own base nodes. Similarly, `/tpohere` and `/tphere` already allow moving one named player. Do not rely on a generic `.others` rule for commands that require a recipient.

## Exceptions and bypasses

| Permission | Where to grant on a network | Effect |
| --- | --- | --- |
| `moonbase.vanish.join` | Velocity, no server condition | Start hidden before the first backend connection when vanish is enabled. Grant the command separately to let the player reappear. |
| `moonbase.vanish.see` | Velocity and applicable backends | See hidden players in visibility-filtered operations on the relevant platform. Check both proxy lookups and local visibility. |
| `tab.seevanished` | Velocity with TAB | TAB's own visibility exception, also recognized by the TAB integration. Does not grant Moonbase lookup access. |
| `moonbase.sudo.exempt` | Velocity | Protect the holder against `/sudo`. On standalone mod loaders operators get the normal operator fallback. |
| `moonbase.bypass.combat_log` | Velocity | Exempt the holder from the PvP logout penalty, countdown and combat travel restrictions. The other player still gets their own timer. Grant on the backend for standalone play. |
| `moonbase.bypass.tpa_cooldown` | Velocity | Skip the outgoing request cooldown. |
| `moonbase.bypass.teleport_delay` | Backend | Skip the teleport warmup for the moving player. |
| `moonbase.bypass.teleport_cooldown` | Backend | Skip the movement cooldown. |
| `moonbase.bypass.cross_server` | Velocity | Initiate travel despite disabled crossing, directional blocks or group boundaries. Compatibility checks still apply. |
| `moonbase.bypass.item_blacklist` | Backend | Spawn blacklisted items with `/give` and `/item`. Amount limits remain. |
| `moonbase.bypass.mail_cooldown` | Velocity | Skip the send delay. Mailbox capacity and per-sender limits remain. |
| `moonbase.allow.command.<name>` | Command owner | Exempt the holder from a matching disabled label, e.g. `moonbase.allow.command.help` or `moonbase.allow.command./br` for `//br`. Use the configured entry minus one leading slash, including any namespace. |
| `moonbase.allow.plugin.<id>` | Command owner | Exempt the holder from a disabled plugin or mod, e.g. `moonbase.allow.plugin.worldedit`. All matching blocks must be exempted. |
| `moonbase.bypass.hidden_commands` | Command owner | Restore suggestions for hidden labels. Does not unblock disabled commands. |

Restriction exceptions still require the underlying command permission. `utilities.disabled-commands` has no permission bypass. An administrator-defined alias can require any configured `permission` string in addition to the expanded command's permissions.

### Checking a denial

1. Try the namespaced command with the same player and backend. Check the canonical node in the tables and the extra grant required by that argument.
2. Compare the player's current server context, operator status, explicit denials and bypasses. Test on the side that owns the command. For a linked home or warp, that is the backend.
3. Check utility switches and restriction rules for the label and owner. A hidden command can still run. A visible button can still fail if eligibility changed since the menu opened.
4. For chat, check send and receive separately, plus membership, mute, ignore and preference state. `/moonbase debug <player>` shows the active route and selected permissions. `/moonbase network` shows whether the backend has current settings.

## Sign formatting

Grant `moonbase.command.sign` for the interactive [sign editor](commands.md#sign-formatting). Direct entry in the vanilla editor only needs the relevant formatting nodes. All are **Restricted** and checked on the backend, including on Velocity networks. Chat permissions are independent. With LuckPerms, `moonbase.sign.format.*` grants every sign style.

| Code | Permission | Code | Permission |
| --- | --- | --- | --- |
| `&0` | `moonbase.sign.format.black` | `&8` | `moonbase.sign.format.dark_gray` |
| `&1` | `moonbase.sign.format.dark_blue` | `&9` | `moonbase.sign.format.blue` |
| `&2` | `moonbase.sign.format.dark_green` | `&a` | `moonbase.sign.format.green` |
| `&3` | `moonbase.sign.format.dark_aqua` | `&b` | `moonbase.sign.format.aqua` |
| `&4` | `moonbase.sign.format.dark_red` | `&c` | `moonbase.sign.format.red` |
| `&5` | `moonbase.sign.format.dark_purple` | `&d` | `moonbase.sign.format.light_purple` |
| `&6` | `moonbase.sign.format.gold` | `&e` | `moonbase.sign.format.yellow` |
| `&7` | `moonbase.sign.format.gray` | `&f` | `moonbase.sign.format.white` |

| Permission | Effect |
| --- | --- |
| `moonbase.sign.format.bold` | Bold |
| `moonbase.sign.format.italic` | Italic |
| `moonbase.sign.format.underlined` | Underline |
| `moonbase.sign.format.strikethrough` | Strikethrough |
| `moonbase.sign.format.obfuscated` | Scrambled characters |
| `moonbase.sign.format.reset` | Reset |
| `moonbase.sign.format.hex` | Hex colors |
| `moonbase.sign.format.gradient` | Gradient, also requires the supplied colors |
| `moonbase.sign.format.rainbow` | Rainbow |

Unsupported and denied tags stay literal. Clicks, hover events, selectors, line breaks and custom fonts are unavailable even with all sign permissions.

## Chat formatting

Velocity checks each MiniMessage feature in player text separately. A color node allows its matching tag, e.g. `moonbase.format.red` permits `<red>Hello</red>`. The `color`, `colour` and `c` wrappers check the requested color. `grey` and `dark_grey` use the corresponding `gray` nodes.

| Color tag | Permission | Color tag | Permission |
| --- | --- | --- | --- |
| `<black>` | `moonbase.format.black` | `<dark_gray>` | `moonbase.format.dark_gray` |
| `<dark_blue>` | `moonbase.format.dark_blue` | `<blue>` | `moonbase.format.blue` |
| `<dark_green>` | `moonbase.format.dark_green` | `<green>` | `moonbase.format.green` |
| `<dark_aqua>` | `moonbase.format.dark_aqua` | `<aqua>` | `moonbase.format.aqua` |
| `<dark_red>` | `moonbase.format.dark_red` | `<red>` | `moonbase.format.red` |
| `<dark_purple>` | `moonbase.format.dark_purple` | `<light_purple>` | `moonbase.format.light_purple` |
| `<gold>` | `moonbase.format.gold` | `<yellow>` | `moonbase.format.yellow` |
| `<gray>` | `moonbase.format.gray` | `<white>` | `moonbase.format.white` |

| Node | Allows |
| --- | --- |
| `moonbase.format.bold` | Bold text. |
| `moonbase.format.italic` | Italic text. |
| `moonbase.format.underlined` | Underlining. |
| `moonbase.format.strikethrough` | Struck-out text. |
| `moonbase.format.obfuscated` | Scrambled characters. |
| `moonbase.format.hex` | Arbitrary hexadecimal colors. |
| `moonbase.format.gradient` | A gradient across text. |
| `moonbase.format.transition` | A color selected along a transition. |
| `moonbase.format.rainbow` | Rainbow colors. |
| `moonbase.format.pride` | Pride flag colors. |
| `moonbase.format.shadow` | Text shadow color. |
| `moonbase.format.font` | Select a font resource. |
| `moonbase.format.reset` | Reset formatting. |
| `moonbase.format.newline` | Insert line breaks. Consider chat spoofing before granting. |

Gradient, transition and shadow tags also check their supplied colors. For `<gradient:red:gold>` grant the gradient, red and gold nodes. Player formatting grants do not enable arbitrary click or hover tags.

## External placeholders

With `external-placeholders.enabled` on Velocity and the corresponding provider on a linked backend, grant only keys whose output players may share. The exact key is checked first, then the provider wildcard, then the global wildcard, falling through only when the result is undefined.

| Node | Example or scope |
| --- | --- |
| `moonbase.placeholder.papi.<key>` | PlaceholderAPI, e.g. `%player_name%` uses `moonbase.placeholder.papi.player_name`. |
| `moonbase.placeholder.fabric.<namespace>.<path>` | Fabric placeholder, e.g. `%player:name%` uses `moonbase.placeholder.fabric.player.name`. |
| `moonbase.placeholder.mini.<key>` | MiniPlaceholders, e.g. `<player_name>` uses `moonbase.placeholder.mini.player_name`. |
| `moonbase.placeholder.papi.*` | All PlaceholderAPI keys. |
| `moonbase.placeholder.fabric.*` | All Fabric keys. |
| `moonbase.placeholder.mini.*` | All MiniPlaceholders keys. |
| `moonbase.placeholder.*` | All three providers. |

Keys use lower case. Keep letters a–z, digits, `_` and `-`. Other characters become their hexadecimal code between tildes, e.g. `.` becomes `~2e~` and `/` becomes `~2f~`. Fabric's namespace separator becomes a dot. Separate Fabric space arguments and MiniPlaceholders colon arguments are outside the node. One grant can therefore permit multiple argument values.

## Paper and Purpur vanilla permissions

When deciding whether to expose a bare override name, Moonbase also checks the platform permissions below. The underlying vanilla or Bukkit command still checks its own access when dispatched. These nodes do not grant the Moonbase implementation.

| Platform permission | Bare command checked |
| --- | --- |
| `minecraft.command.gamemode` | `/gamemode` for game modes |
| `minecraft.command.give` | `/give` for items |
| `minecraft.command.time` | `/time` for world time |
| `minecraft.command.weather` | `/weather` for weather changes |
| `minecraft.command.clear` | `/clear` for inventory clearing |
| `minecraft.command.xp`, `minecraft.command.experience` | `/xp` for experience |
| `minecraft.command.enchant` | `/enchant` for enchantments |
| `minecraft.command.tp`, `minecraft.command.teleport` | `/tp` for teleportation. The long label `/teleport` checks `minecraft.command.teleport`. |
| `minecraft.command.list` | `/list` for online players |
| `minecraft.command.help`, `bukkit.command.help` | `/help` for command help. Paper prefers `/bukkit:help` when available. |

## Fabric vanilla permissions

The Fabric jar includes Vanilla Permissions. Set these on the Fabric server through a Fabric Permissions API provider. They control vanilla checks. For a command Moonbase takes over, check the [override list](configuration.md#vanilla-commands) before testing. Undefined command checks retain vanilla behavior.

| Node or option | Meaning |
| --- | --- |
| `minecraft.command.<path>` | Permit or deny a command tree node. Join the root, literals and argument **node names** with dots. Check every parent, e.g. `minecraft.command.gamemode` and `minecraft.command.gamemode.survival`. |
| `minecraft.selector` | Use vanilla entity selector syntax. |
| `minecraft.selector.entity.<selection>` | Permit non-player entity results. |
| `minecraft.selector.player.<selection>` | Permit other player results. |
| `minecraft.selector.self.<selection>` | Permit the command sender as a result. |
| `minecraft.selector.limit.<selection>` | Integer option limiting the number of results. |
| `minecraft.selector.weight.<selection>` | Integer option. If the sender has a weight, targets with a higher weight are protected. |
| `minecraft.adminbroadcast.receive` | Receive vanilla administrative command feedback. |
| `minecraft.bypass.spawn-protection` | Bypass spawn protection. |
| `minecraft.bypass.force-gamemode` | Keep the player's game mode on login despite forced mode. |
| `minecraft.bypass.move-speed.player` | Exempt player movement from the speed check. |
| `minecraft.bypass.move-speed.vehicle.<namespace>.<path>` | Exempt movement of the specified vehicle entity type. |
| `minecraft.bypass.chat-speed` | Bypass vanilla chat speed enforcement. |
| `minecraft.bypass.whitelist` | Join despite the whitelist. |
| `minecraft.bypass.player-limit` | Join despite the player cap. |
| `minecraft.debug_stick.use.<namespace>.<path>` | Use a debug stick on the specified block type. |
| `minecraft.debug_chart` | Access server debug samples. |
| `minecraft.nbt.query.entity` | Query entity NBT data. |
| `minecraft.nbt.query.block` | Query block entity NBT data. |
| `minecraft.nbt.load.entity` | Apply restricted entity data when spawning. |
| `minecraft.nbt.load.block` | Apply restricted block entity data when placing. |
| `minecraft.operator_block.<type>.place` | Place a restricted operator block. |
| `minecraft.operator_block.<type>.view` | Open the relevant operator interface. |
| `minecraft.operator_block.<type>.edit` | Update settings or trigger restricted operations such as jigsaw generation. |
| `minecraft.operator_block.<type>.break` | Break a protected operator block. |

`<selection>` is the root command, the selector argument's name, then the remaining parsed command node names, joined by dots. The three result categories default to allowed after vanilla selector access. Use a denial to narrow them. Limit and weight are numeric provider options. Score-holder argument checks apply the count limit. `<type>` is the registry path, e.g. `command_block`, `structure_block` or `jigsaw`. The command block minecart uses `command_block_minecart` for viewing and editing. The exact paths depend on the installed command tree.
