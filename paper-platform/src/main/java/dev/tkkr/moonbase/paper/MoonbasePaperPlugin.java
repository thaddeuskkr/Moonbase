package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.placeholder.PlaceholderProtocol;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.link.SignedCommands;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

public final class MoonbasePaperPlugin extends JavaPlugin implements Listener, PluginMessageListener {
    private static final String ITEM_CHANNEL = "moonbase:item";
    private static final String COORDINATE_CHANNEL = "moonbase:coords";
    private PaperPlaceholders placeholders;
    private BackendLink link;
    private SignedCommands signedCommands;
    private BackendActions actions;
    private PaperUtilities utilities;
    private MoonbaseLog log;

    @Override
    public void onEnable() {
        try {
            log = new MoonbaseLog(getSLF4JLogger()::info, getSLF4JLogger()::warn);
            link = BackendLink.start(UtilityDefaults.standalone(getDataPath()), log);
            if (link.networked()) {
                // Plugins cannot add blocks, items, or entities, so vanilla clients can join any Paper server.
                link.report(new dev.tkkr.moonbase.link.BackendCompatibility(getServer().getName(),
                        getServer().getMinecraftVersion(), java.util.Map.of()));
            }
            initializeUtilities(link);
        } catch (IOException error) {
            throw new IllegalStateException("Could not initialize Moonbase backend utilities", error);
        }
        signedCommands = link.networked() ? new SignedCommands() : null;
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getMessenger().registerIncomingPluginChannel(this, ITEM_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ITEM_CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(
                this, COORDINATE_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, COORDINATE_CHANNEL);
        placeholders = new PaperPlaceholders(getServer().getPluginManager(), getSLF4JLogger());
        if (signedCommands != null) {
            actions = new BackendActions(LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET")), log);
            getServer().getMessenger().registerIncomingPluginChannel(this, BackendActions.CHANNEL, this);
            getServer().getMessenger().registerOutgoingPluginChannel(this, BackendActions.CHANNEL);
        }
        getSLF4JLogger().info("Moonbase Paper bridge enabled");
    }

    void initializeUtilities(BackendLink backendLink) throws IOException {
        utilities = new PaperUtilities(this, backendLink);
    }

    @Override
    public void onDisable() {
        if (utilities != null) {
            utilities.close();
        }
        if (link != null) {
            link.close();
        }
    }

    @Override
    public void onPluginMessageReceived(
            String channel,
            Player player,
            byte[] data
    ) {
        if (channel.equals(BackendActions.CHANNEL)) {
            if (actions != null) {
                byte[] reply = actions.executeWithReply(player.getUniqueId(), data,
                        (type, value) -> type == BackendActions.Type.SIGNED_INPUT
                                ? (signedCommands.arm(player.getUniqueId(), value) ? "" : null) : utilities.action(player, type, value));
                if (reply != null) {
                    player.sendPluginMessage(this, BackendActions.CHANNEL, reply);
                }
            }
            return;
        }
        if (!channel.equals(ITEM_CHANNEL) && !channel.equals(COORDINATE_CHANNEL)) {
            return;
        }
        try {
            if (channel.equals(COORDINATE_CHANNEL) && PlaceholderProtocol.matches(data)) {
                byte[] response = PlaceholderProtocol.resolve(data, token -> placeholders.resolve(player, token));
                player.sendPluginMessage(this, COORDINATE_CHANNEL, response);
                return;
            }
            UUID requestId = requestId(data);
            if (channel.equals(COORDINATE_CHANNEL)) {
                sendCoordinates(player, requestId);
                return;
            }
            var item = player.getInventory().getItemInMainHand();
            boolean present = !item.getType().isAir();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeByte(1);
                output.writeByte(1);
                output.writeLong(requestId.getMostSignificantBits());
                output.writeLong(requestId.getLeastSignificantBits());
                output.writeBoolean(present);
                if (present) {
                    output.writeUTF(item.getType().getKey().toString());
                    output.writeInt(item.getAmount());
                    output.writeUTF(PlainTextComponentSerializer.plainText()
                            .serialize(item.displayName()));
                }
            }
            player.sendPluginMessage(this, ITEM_CHANNEL, bytes.toByteArray());
        } catch (IOException malformedRequest) {
            getSLF4JLogger().warn("Ignored a malformed Moonbase placeholder request");
        }
    }

    private void sendCoordinates(Player player, UUID requestId) throws IOException {
        var location = player.getLocation();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(1);
            output.writeByte(1);
            output.writeLong(requestId.getMostSignificantBits());
            output.writeLong(requestId.getLeastSignificantBits());
            output.writeInt(location.getBlockX());
            output.writeInt(location.getBlockY());
            output.writeInt(location.getBlockZ());
            output.writeUTF(player.getWorld().getKey().toString());
        }
        player.sendPluginMessage(this, COORDINATE_CHANNEL, bytes.toByteArray());
    }

    private static UUID requestId(byte[] data) throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(data))) {
            if (input.readUnsignedByte() != 1 || input.readUnsignedByte() != 0) {
                throw new IOException("Unsupported placeholder request");
            }
            return new UUID(input.readLong(), input.readLong());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void suppressBackendChat(AsyncChatEvent event) {
        // Velocity has already validated, enriched, and delivered the server-authored Moonbase copy.
        // Cancelling here prevents Paper from also sending the original player-chat packet. This
        // remains a safe fallback when SignedVelocity cannot recognize Paper's current call stack.
        if (link.networked()) {
            event.setCancelled(true);
        } else if (!event.isCancelled() && utilities.handlesStandaloneChat()) {
            event.setCancelled(true);
            Player player = event.getPlayer();
            String message = PlainTextComponentSerializer.plainText().serialize(event.message());
            getServer().getScheduler().runTask(this, () -> utilities.standaloneChat(player, message));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void suppressBackendJoinMessage(PlayerJoinEvent event) {
        if (link.networked()) {
            event.joinMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void suppressBackendQuitMessage(PlayerQuitEvent event) {
        if (signedCommands != null) {
            signedCommands.forget(event.getPlayer().getUniqueId());
        }
        if (link.networked()) {
            event.quitMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void applyProxyCommand(PlayerCommandPreprocessEvent event) {
        if (signedCommands == null || !event.getMessage().startsWith("/")) {
            return;
        }
        var decision = signedCommands.take(event.getPlayer().getUniqueId(), event.getMessage().substring(1));
        if (decision != null) {
            if (decision.replacement() == null) {
                event.setCancelled(true);
            } else {
                event.setMessage("/" + decision.replacement());
            }
        }
    }
}
