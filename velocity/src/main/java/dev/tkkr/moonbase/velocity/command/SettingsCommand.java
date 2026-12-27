package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.utility.Gameplay;
import dev.tkkr.moonbase.utility.GroupVoice;
import dev.tkkr.moonbase.utility.TeleportMenu;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.SettingsPanel;
import dev.tkkr.moonbase.utility.MailCommands;
import dev.tkkr.moonbase.utility.DialogSettings;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

record SettingsCommand(boolean staff, ProxyServer proxy, Supplier<NetworkUtilities> network, SocialRepository repository,
                       PlayerStateService states, SocialSpyService spies, VelocityAccessController access,
                       AppConfig config, ResponseService responses, MailService mail, GroupCommand groupCommand,
                       VelocityChatService chat) implements SimpleCommand {
    void menu(Player player, java.util.function.BiConsumer<List<String>, Dashboard.Summary> show) {
        UUID id = player.getUniqueId();
        var connection = player.getCurrentServer().orElse(null);
        var invitations = repository.invitations(id, java.time.Instant.now()).thenApply(List::size).exceptionally(error -> 0);
        var unread = mail.unread(id).exceptionally(error -> 0);
        var actions = new CompletableFuture<List<String>>();
        var utilities = network.get();
        if (utilities == null) {
            actions.complete(List.of());
        } else {
            utilities.menu(player, actions::complete);
        }
        record Counts(int invitations, int unread) {}
        invitations.thenCombine(unread, Counts::new).thenAcceptBoth(actions, (counts, travel) -> {
            if (player.isActive() && player.getCurrentServer().orElse(null) == connection) {
                String preview = travel.stream().filter(s -> s.startsWith("preview:"))
                        .map(s -> s.substring("preview:".length())).findFirst().orElse("None");
                show.accept(travel, new Dashboard.Summary(states.group(id).map(group -> group.name()).orElse("None"),
                        states.activeDisplayName(id), preview, counts.invitations(), counts.unread()));
            }
        });
    }

    boolean available(Player player) {
        return staff ? SettingsPanel.staffAvailable(key -> offers(player, key))
                : access.hasPermission(player, DialogSettings.PERMISSION, true);
    }

    boolean offersArgument(Player player, String key) {
        return SettingsPanel.offersArgument(key, node -> access.hasPermission(player, node, true),
                option -> offers(player, option));
    }

    boolean offers(Player player, String key) {
        if (SettingsPanel.NOTICES.contains(key)) {
            return switch (key) {
                case "sounds" -> config.mentions.enabled && config.mentions.playSound;
                case "highlights" -> config.mentions.enabled;
                case "deaths", "advancements" -> network.get() != null && config.utilities.enabled;
                default -> true;
            };
        }
        if (key.equals("combattimer")) return network.get() != null && config.utilities.enabled
                && config.utilities.settings().combatLogSeconds() > 0 && !access.hasPermission(player, Gameplay.COMBAT_BYPASS);
        if (Gameplay.PERMISSIONS.contains(key)) {
            return network.get() != null && config.utilities.enabled && access.hasPermission(player, Gameplay.permission(key), true)
                    && (!key.equals("sitting") || !config.utilities.settings().disabled("sit")
                    && !config.commandRestrictions.settings().hides("moonbase:sit", List.of("moonbase"), player::hasPermission));
        }
        if (key.equals("autoafk") && config.utilities.settings().afkSeconds() == 0) return false;
        if (key.equals(GroupVoice.AUTO_JOIN) && !groupCommand.voiceAvailable()) return false;
        String command = SettingsPanel.command(key);
        if (config.commandRestrictions.settings().hides("moonbase:" + command, List.of("moonbase"), player::hasPermission)) {
            return false;
        }
        return switch (command) {
            case "msg" -> access.hasPermission(player, Permissions.command("message"));
            case "doctor", "network", "debug", "alert" -> player.hasPermission(Permissions.command(command));
            case "playtime", "profile", "playtimetop", "seen" -> config.utilities.enabled && !config.utilities.settings().disabled(command)
                    && access.hasPermission(player, Permissions.command(command), true);
            case "tpa", "tpahere", "afk", "powertooltoggle", "getpos", "tptoggle", "tpauto", "vanish", "fullbright" -> network.get() != null && network.get().offers(player, command);
            default -> access.hasPermission(player, Permissions.command(command));
        };
    }

    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        String[] args = invocation.arguments();
        if (staff || args.length < 2 || !(invocation.source() instanceof Player player)
                || !available(player) || !states.isLoaded(player.getUniqueId())) {
            return CompletableFuture.completedFuture(List.of());
        }
        return panel(player).suggestions(java.util.Arrays.asList(args).subList(0, args.length - 1))
                .exceptionally(error -> List.of()).toCompletableFuture();
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            return;
        }
        open(player, invocation.arguments(), null);
    }

    void open(Player player, String[] args, String input) {
        run(player, panel -> {
            var utilities = network.get();
            return panel.open(staff, args, utilities != null && utilities.supportsDialogs(player)
                    ? config.utilities.settings().menu() : DialogSettings.DISABLED, input);
        });
    }

    void run(Player player, java.util.function.Function<SettingsPanel, CompletionStage<Void>> action) {
        if (!states.isLoaded(player.getUniqueId())) {
            player.sendMessage(responses.denial(DenialReason.NOT_READY));
            return;
        }
        action.apply(panel(player)).exceptionally(error -> {
            player.sendMessage(responses.denial(DenialReason.STORAGE_UNAVAILABLE));
            return null;
        });
    }

    SettingsPanel panel(Player player) {
        UUID id = player.getUniqueId();
        var connection = player.getCurrentServer().orElse(null);
        var utilities = network.get();
        var controls = new SettingsPanel.Controls() {
            public boolean menuPermission(String node) {
                return player.isActive() && player.getCurrentServer().orElse(null) == connection
                        && access.hasPermission(player, node, true);
            }

            public boolean available(String key) {
                return player.isActive() && player.getCurrentServer().orElse(null) == connection
                        && (key.equals("friends") || SettingsPanel.FRIEND_SETTINGS.contains(key) ? canOpen("friends") : offers(player, key));
            }

            public boolean enabled(String key) {
                return switch (key) {
                    case "dmtoggle" -> states.directEnabled(id);
                    case "socialspy" -> spies.enabled(id);
                    case "vanish", "tptoggle", "tpauto", "powertooltoggle" -> network.get().setting(player, key);
                    default -> states.enabled(id, key);
                };
            }

            public Map<String, Boolean> preferences() {
                return states.preferences(id);
            }

            public int serverAfkSeconds() {
                return config.utilities.settings().afkSeconds();
            }

            public CompletionStage<Void> setValues(Map<String, Boolean> changes) {
                return states.setPreferences(id, changes);
            }

            public CompletionStage<Void> setAudience(String key, dev.tkkr.moonbase.core.service.RequestAudience audience) {
                return states.setAudience(id, key, audience);
            }

            public CompletionStage<Void> set(String key, boolean on) {
                return switch (key) {
                    case "fullbright" -> states.fullbright(id, on).thenAccept(saved -> {});
                    case "dmtoggle" -> states.directMessages(id, on).thenAccept(saved -> {});
                    case "socialspy" -> {
                        spies.set(id, on);
                        yield CompletableFuture.completedFuture(null);
                    }
                    case "vanish", "tptoggle", "tpauto", "powertooltoggle" -> network.get().setting(player, key, on);
                    default -> states.setPreference(id, key, on);
                };
            }

            public CompletionStage<Void> unblock(UUID target) {
                return states.setIgnoring(id, target, false).thenAccept(saved -> {});
            }

            public UUID visibleVisitor(String name) {
                return network.get().visibleVisitor(player, name);
            }

            private java.util.Optional<Player> visible(UUID target) {
                return proxy.getPlayer(target).filter(other -> other.isActive() && chat.canSee(player, other));
            }

            public String onlineName(UUID target) {
                return visible(target).map(Player::getUsername).orElse(null);
            }

            public CompletionStage<Void> message(UUID target, String text) {
                return visible(target).map(other -> chat.direct(player, other, text))
                        .orElseGet(() -> CompletableFuture.completedFuture(null));
            }

            public CompletionStage<Void> mail(MailCommands.Recipient recipient, String text) {
                return mail.send(player, recipient, text);
            }

            public CompletionStage<String> lastSeen(UUID target) {
                return utilities == null ? CompletableFuture.completedFuture("Offline") : utilities.lastSeen(target);
            }

            public CompletionStage<List<TeleportMenu.Target>> teleportTargets(UUID only, boolean visit, boolean summon) {
                return utilities.teleportTargets(player, only, visit, summon);
            }

            public void teleportRequest(UUID target, boolean here) {
                utilities.requestTeleportToPlayer(player, target, here);
            }

            public java.util.Set<UUID> onlinePlayers() {
                return proxy.getAllPlayers().stream().map(Player::getUniqueId)
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
            }

            public String requestTargetName(UUID target) {
                if (utilities != null) return utilities.requestTargetName(player, target);
                return visible(target).filter(other -> other != player && other.getCurrentServer().isPresent()
                        && states.isLoaded(target) && chat.canSee(other, player)).map(Player::getUsername).orElse(null);
            }

            public void friendChanged(UUID target, Friendship action) {
                states.friendChanged(id, target, action);
                visible(target).filter(other -> chat.canSee(other, player))
                        .ifPresent(other -> SettingsPanel.friendNotice(responses.dashboard(other::sendMessage), player.getUsername(), action, key -> states.enabled(target, key)));
            }

            public java.util.Set<UUID> trusted() {
                return network.get().trusted(player);
            }

            public CompletionStage<Void> trust(UUID visitor, boolean allow) {
                return network.get().trust(player, visitor, allow);
            }

            public CompletionStage<Void> clearFriendTrust(UUID target) {
                return utilities == null ? CompletableFuture.completedFuture(null) : utilities.clearFriendTrust(id, target);
            }

            public Map<String, String> channels(boolean sending) {
                var result = new java.util.LinkedHashMap<String, String>();
                for (var channel : config.channelDefinitions()) {
                    String permission = sending ? channel.sendPermission() : channel.receivePermission();
                    if (access.hasPermission(player, permission) || access.hasPermission(player, channel.bypassPermission())) {
                        result.put(channel.id(), channel.displayName());
                    }
                }
                if (sending && (access.hasPermission(player, Permissions.channelSend("group"))
                        || access.hasPermission(player, Permissions.BYPASS_CHANNEL_RESTRICTIONS))) {
                    states.groups(id).forEach(group -> result.putIfAbsent(group.normalizedName(), group.name()));
                }
                return result;
            }

            public CompletionStage<Void> show(String json) {
                return utilities.dialog(connection, Type.DIALOG, json);
            }

            public CompletionStage<Void> homes(String action) {
                return utilities.dialog(connection, Type.HOME_MENU, action);
            }

            public CompletionStage<Void> profile(String name, UUID friend) {
                return utilities.profileDialog(player, name, friend, this::available).thenCompose(this::show);
            }

            public CompletionStage<PlayerActivity.Ranking> ranking(String filter, int offset, int limit) {
                return utilities.ranking(player, filter, offset, limit);
            }

            public dev.tkkr.moonbase.utility.GroupDialogs.Actions groups() {
                return groupCommand.dialogs(player);
            }

            public String channel() {
                return states.activeDisplayName(id);
            }
        };
        return new SettingsPanel(id, repository, controls, responses.dashboard(player::sendMessage));
    }
}
