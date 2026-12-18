package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.SettingsPanel;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

record SettingsCommand(boolean staff, Supplier<NetworkUtilities> network, SocialRepository repository,
                       PlayerStateService states, SocialSpyService spies, VelocityAccessController access,
                       AppConfig config, ResponseService responses, MailService mail) implements SimpleCommand {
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
        return !staff || SettingsPanel.staffAvailable(key -> offers(player, key));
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
        String command = key.equals("invites") ? "group" : key;
        if (config.commandRestrictions.settings().hides(command, List.of("moonbase"), player::hasPermission)) {
            return false;
        }
        return switch (command) {
            case "doctor", "network", "debug" -> player.hasPermission(Permissions.command(command));
            case "playtime", "profile" -> config.utilities.enabled && !config.utilities.settings().disabled(command)
                    && access.hasPermission(player, Permissions.command(command), true);
            case "tptoggle", "tpauto", "vanish", "fullbright" -> network.get() != null && network.get().offers(player, command);
            default -> access.hasPermission(player, Permissions.command(command));
        };
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!states.isLoaded(id)) {
            player.sendMessage(responses.denial(DenialReason.NOT_READY));
            return;
        }
        var controls = new SettingsPanel.Controls() {
            public boolean available(String key) {
                return offers(player, key);
            }

            public boolean enabled(String key) {
                return switch (key) {
                    case "dmtoggle" -> states.directEnabled(id);
                    case "socialspy" -> spies.enabled(id);
                    case "vanish", "tptoggle", "tpauto" -> network.get().setting(player, key);
                    default -> states.enabled(id, key);
                };
            }

            public CompletionStage<Void> set(String key, boolean on) {
                return switch (key) {
                    case "fullbright" -> states.fullbright(id, on).thenAccept(saved -> {});
                    case "dmtoggle" -> states.directMessages(id, on).thenAccept(saved -> {});
                    case "socialspy" -> {
                        spies.set(id, on);
                        yield CompletableFuture.completedFuture(null);
                    }
                    case "vanish", "tptoggle", "tpauto" -> network.get().setting(player, key, on);
                    default -> states.setPreference(id, key, on);
                };
            }

            public CompletionStage<Void> unblock(UUID target) {
                return states.setIgnoring(id, target, false).thenAccept(saved -> {});
            }

            public UUID visibleVisitor(String name) {
                return network.get().visibleVisitor(player, name);
            }

            public java.util.Set<UUID> trusted() {
                return network.get().trusted(player);
            }

            public CompletionStage<Void> trust(UUID visitor, boolean allow) {
                return network.get().trust(player, visitor, allow);
            }

            public String channel() {
                return states.activeDisplayName(id);
            }
        };
        new SettingsPanel(id, repository, controls, responses.dashboard(player::sendMessage))
                .open(staff, invocation.arguments()).exceptionally(error -> {
                    player.sendMessage(responses.denial(DenialReason.STORAGE_UNAVAILABLE));
                    return null;
                });
    }
}
