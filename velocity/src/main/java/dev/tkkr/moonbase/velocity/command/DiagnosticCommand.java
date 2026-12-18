package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.ChatPage;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.utility.Diagnostics;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.discord.DiscordIntegration;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.link.ConfigAuthority;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.storage.FileSocialRepository;
import dev.tkkr.moonbase.velocity.storage.MariaDbSocialRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

record DiagnosticCommand(String name, ProxyServer proxy, String version, ResponseService responses,
                         PlayerStateService states, SocialRepository repository, VelocityAccessController access,
                         Supplier<NetworkUtilities> network, Supplier<ConfigAuthority> authority,
                         Supplier<DiscordIntegration.Health> discord, Path directory) implements SimpleCommand {
    @Override
    public void execute(Invocation invocation) {
        CommandSource source = invocation.source();
        String[] args = invocation.arguments();
        Dashboard.Output out = responses.dashboard(source::sendMessage);
        if (name.equals("debug")) {
            if (args.length != 1) {
                source.sendMessage(responses.backend("debug-usage", "<red>Usage: /moonbase debug [online player]</red>"));
                return;
            }
            Player target = proxy.getPlayer(args[0]).filter(p -> visible(source, p)).orElse(null);
            if (target == null) {
                source.sendMessage(responses.message(ResponseKey.DIRECT_OFFLINE));
                return;
            }
            var report = new Diagnostics(out, target.getUsername());
            report.row("Server", target.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("Connecting"));
            var id = target.getUniqueId();
            if (!states.ready(id)) {
                report.check("Player settings", "Still loading", false);
                return;
            }
            NetworkUtilities utilities = network.get();
            String route = GroupChannels.groupId(states.activeChannel(id)).isPresent()
                    ? "Group chat" : states.activeDisplayName(id);
            report.player(route, states.directEnabled(id), utilities != null && utilities.hidden(target),
                    node -> node.equals("moonbase.command.tpa") || node.equals("moonbase.command.vanish")
                            ? utilities != null && utilities.offers(target, node.substring("moonbase.command.".length()))
                            : access.hasPermission(target, node));
            if (utilities != null) {
                report.row("Teleport requests", utilities.teleportStatus(target));
                report.row("Activity", utilities.away(target) ? "AFK" : "Active");
            }
            return;
        }
        ConfigAuthority link = authority.get();
        var servers = proxy.getAllServers().stream().map(server -> server.getServerInfo().getName())
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        if (name.equals("network")) {
            var page = ChatPage.of(servers, args.length == 0 ? "1" : args[0]);
            var report = new Diagnostics(out, "Network · " + servers.size() + " servers");
            if (link == null) {
                report.row("Backend link", "Disabled");
            } else {
                for (String server : page.entries()) {
                    backend(report, server, link, true);
                }
                page.controls(out, "/moonbase network");
            }
            return;
        }
        long start = System.nanoTime();
        boolean sql = repository instanceof MariaDbSocialRepository;
        var probe = repository instanceof MariaDbSocialRepository db ? db.probe()
                : CompletableFuture.supplyAsync(() -> directory != null && Files.isWritable(directory));
        probe.whenComplete((ok, error) -> {
            if (source instanceof Player viewer && (!viewer.isActive() || !viewer.hasPermission("moonbase.command.doctor"))) {
                return;
            }
            var report = new Diagnostics(out, "Network diagnostics");
            report.check("Velocity", "Moonbase " + version + " · configuration loaded", true);
            boolean healthy = error == null && Boolean.TRUE.equals(ok);
            report.check(sql ? "MariaDB" : "Data directory", healthy
                    ? sql ? "Connected · " + (System.nanoTime() - start) / 1_000_000 + " ms" : "Writable"
                    : sql ? "Connection failed" : "Not writable", healthy);
            if (!sql && !(repository instanceof FileSocialRepository)) {
                report.check("MariaDB", "Unavailable · temporary in-memory social data", false);
            }
            for (String plugin : List.of("LuckPerms", "LibertyBans", "TAB")) {
                report.row(plugin, proxy.getPluginManager().isLoaded(plugin.toLowerCase(Locale.ROOT)) ? "Available" : "Not installed");
            }
            var status = discord.get();
            report.check("Discord", status == null ? "Unavailable" : status.description(), status != null && status.healthy());
            if (link == null) {
                report.row("Backend link", "Disabled");
            } else {
                for (String server : servers) {
                    backend(report, server, link, false);
                }
            }
            report.finish();
        });
    }

    private void backend(Diagnostics report, String server, ConfigAuthority link, boolean details) {
        if (link.limbo(server)) {
            report.row(server, "Limbo · proxy-only vanish");
        } else {
            backend(report, server, link.health(server), version, details);
        }
    }

    static void backend(Diagnostics report, String server, ConfigAuthority.Health health, String version, boolean details) {
        if (health == null || health.report() == null) {
            report.check(server, "No compatibility report", false);
            return;
        }
        var info = health.report();
        String state = health.stale() ? "No recent contact" : health.current() ? "Linked" : "Settings pending";
        boolean mismatch = !version.equals(info.moonbaseVersion());
        String extra = details ? " · " + info.content().size() + " mod namespaces" : "";
        if (details || mismatch) {
            extra += " · Moonbase " + (info.moonbaseVersion().isBlank() ? "unknown" : info.moonbaseVersion());
        }
        if (mismatch) {
            extra += " · check versions";
        }
        if (details || health.stale()) {
            extra += " · " + health.secondsAgo() + "s ago";
        }
        report.check(server, info.platform() + " " + info.minecraftVersion() + " · " + state + extra,
                !health.stale() && health.current() && !mismatch);
    }

    private boolean visible(CommandSource source, Player target) {
        var utilities = network.get();
        return !(source instanceof Player viewer) || utilities == null || utilities.canSee(viewer, target);
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (!name.equals("debug") || args.length > 1) {
            return List.of();
        }
        return PlayerLookup.suggestions(proxy, args.length == 0 ? "" : args[0],
                target -> visible(invocation.source(), target));
    }
}
