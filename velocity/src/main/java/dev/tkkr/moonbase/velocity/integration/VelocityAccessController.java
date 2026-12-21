package dev.tkkr.moonbase.velocity.integration;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.core.model.AccessDecision;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.model.SenderContext;
import dev.tkkr.moonbase.core.service.AccessController;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.Context;
import net.luckperms.api.context.MutableContextSet;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryMode;
import net.luckperms.api.query.QueryOptions;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.user.KnownAccount;
import space.arim.omnibus.OmnibusProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

public final class VelocityAccessController implements AccessController {
    private final ProxyServer proxy;
    private final LuckPerms luckPerms;
    private final LibertyBans libertyBans;
    private volatile boolean failClosed;

    public VelocityAccessController(ProxyServer proxy, boolean failClosed) {
        this.proxy = Objects.requireNonNull(proxy, "proxy");
        this.luckPerms = LuckPermsProvider.get();
        this.libertyBans = OmnibusProvider.getOmnibus().getRegistry()
                .getProvider(LibertyBans.class)
                .orElseThrow(() -> new IllegalStateException("LibertyBans API is unavailable"));
        this.failClosed = failClosed;
    }

    public void reconfigure(boolean failClosed) {
        this.failClosed = failClosed;
    }

    @Override
    public CompletionStage<AccessDecision> authorize(
            SenderContext sender,
            String permission,
            String bypassPermission,
            boolean containsLink
    ) {
        User user = luckPerms.getUserManager().getUser(sender.playerId());
        if (user == null) {
            return CompletableFuture.completedFuture(AccessDecision.deny(DenialReason.NOT_READY));
        }
        QueryOptions options = queryOptions(proxy.getPlayer(sender.playerId()).orElse(null),
                sender.serverId(), sender.backendContext());
        var permissionData = user.getCachedData().getPermissionData(options);
        boolean allowed = permission == null || permission.isBlank()
                || permissionData.checkPermission(permission).asBoolean()
                || (bypassPermission != null && !bypassPermission.isBlank()
                && permissionData.checkPermission(bypassPermission).asBoolean());
        if (!allowed) {
            return CompletableFuture.completedFuture(AccessDecision.deny(DenialReason.NO_PERMISSION));
        }
        if (containsLink
                && !permissionData.checkPermission(Permissions.BYPASS_LINKS).asBoolean()) {
            return CompletableFuture.completedFuture(AccessDecision.deny(DenialReason.LINKS_NOT_ALLOWED));
        }
        String prefix = user.getCachedData().getMetaData(options).getPrefix();
        String suffix = user.getCachedData().getMetaData(options).getSuffix();
        return libertyBans.getSelector()
                .getCachedMute(sender.playerId(), NetworkAddress.of(sender.address()))
                .toCompletableFuture()
                .handle((punishment, error) -> {
                    if (error != null) {
                        return failClosed
                                ? AccessDecision.deny(DenialReason.INTERNAL_ERROR)
                                : AccessDecision.allow(prefix, suffix);
                    }
                    return punishment.isPresent()
                            ? AccessDecision.deny(DenialReason.MUTED)
                            : AccessDecision.allow(prefix, suffix);
                });
    }

    /** Called from a Discord interaction worker. Resolve the last real Minecraft address for IP mutes. */
    public SenderContext linkedSender(UUID id, String name, String server, String command,
                                      CommandRestrictions restrictions) {
        Player player = proxy.getPlayer(id).orElse(null);
        var user = player == null
                ? luckPerms.getUserManager().loadUser(id).orTimeout(5, TimeUnit.SECONDS).join()
                : luckPerms.getUserManager().getUser(id);
        if (user == null) return null;
        var data = user.getCachedData().getPermissionData(queryOptions(player, server, Map.of()));
        if (!data.checkPermission(Permissions.command(command)).asBoolean()
                || restrictions.blocks("moonbase:" + command, List.of("moonbase"), node -> data.checkPermission(node).asBoolean())) return null;
        var address = player != null ? player.getRemoteAddress().getAddress()
                : libertyBans.getAccountSupervisor().findAccountsMatching(id).toCompletableFuture()
                .orTimeout(5, TimeUnit.SECONDS).join().stream()
                .filter(account -> id.equals(account.uuid()))
                .max(Comparator.comparing(KnownAccount::recorded))
                .map(account -> account.address().toInetAddress()).orElse(null);
        return address == null ? null : new SenderContext(id, name, server, address, Map.of(), false);
    }

    public boolean hasPermission(Player player, String permission) {
        return hasPermission(player, permission, false);
    }

    public boolean hasPermission(Player player, String permission, boolean fallback) {
        User user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            return false;
        }
        var result = user.getCachedData().getPermissionData(queryOptions(player))
                .checkPermission(permission);
        return result == net.luckperms.api.util.Tristate.UNDEFINED ? fallback : result.asBoolean();
    }

    /** Returns the player's LuckPerms prefix and suffix in their current server context. */
    public Meta meta(Player player) {
        User user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            return Meta.NONE;
        }
        var metaData = user.getCachedData().getMetaData(queryOptions(player));
        return new Meta(metaData.getPrefix(), metaData.getSuffix());
    }

    public record Meta(String prefix, String suffix) {
        public static final Meta NONE = new Meta("", "");

        public Meta {
            prefix = prefix == null ? "" : prefix;
            suffix = suffix == null ? "" : suffix;
        }
    }

    private QueryOptions queryOptions(Player player) {
        String serverId = player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName())
                .orElse("unknown");
        return queryOptions(player, serverId, Map.of());
    }

    /**
     * Builds the contexts Moonbase checks permissions in. They start from the contexts LuckPerms calculates for the
     * player, so contexts registered by other plugins apply to Moonbase's checks too, when the player is connected
     * to this proxy. Moonbase keeps its own convention for {@code server}: the name of the backend the player is on,
     * rather than the proxy's static LuckPerms server name, so existing {@code server=<backend>} rules keep matching.
     * Only the context set is taken from LuckPerms; the query flags stay at their defaults.
     */
    private QueryOptions queryOptions(Player player, String serverId, Map<String, String> backendContexts) {
        List<Map.Entry<String, String>> calculated = new ArrayList<>();
        if (player != null) {
            for (Context context : luckPerms.getContextManager().getContext(player)) {
                calculated.add(Map.entry(context.getKey(), context.getValue()));
            }
        }
        MutableContextSet contexts = MutableContextSet.create();
        PermissionContexts.merge(calculated, serverId, backendContexts)
                .forEach(entry -> contexts.add(entry.getKey(), entry.getValue()));
        return QueryOptions.builder(QueryMode.CONTEXTUAL).context(contexts).build();
    }
}
