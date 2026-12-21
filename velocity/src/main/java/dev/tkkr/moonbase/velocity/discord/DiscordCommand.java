package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.utility.ActivityCommands;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.SlashCommandInteraction;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Registration, role configuration and dispatch all use the same command name. */
public enum DiscordCommand {
    LIST("list", "List online Minecraft players by server"),
    PROFILE("profile", "View a Minecraft player on this Discord server's linked backends"),
    PLAYTIME("playtime", "Show playtime on this Discord server's linked backends"),
    SEEN("seen", "Show when a Minecraft player was last seen on a linked server"),
    WHISPER("whisper", "Send a private Minecraft message from your linked account"),
    MAIL("mail", "Send Minecraft mail from your linked account"),
    STATUS("status", "Check Minecraft server availability and player counts"),
    LINK("link", "Link your account using a private code from /discord link in Minecraft"),
    UNLINK("unlink", "Disconnect your own Minecraft account");

    record Context(ProxyServer proxy, Predicate<Player> hidden, NetworkUtilities network, ActivityStore activity,
                   DiscordState state, DiscordStatus monitor, BiConsumer<Player, String> linked,
                   Supplier<DiscordMessages> messaging) {}

    final String key;
    private final String description;

    DiscordCommand(String key, String description) {
        this.key = key;
        this.description = description;
    }

    public static DiscordCommand find(String name) {
        for (var command : values()) {
            if (command.key.equals(name)) {
                return command;
            }
        }
        return null;
    }

    SlashCommandData definition() {
        var command = Commands.slash(key, description);
        return switch (this) {
            case LIST -> command.addOption(OptionType.STRING, "server", "Limit the list to one backend");
            case WHISPER, MAIL -> command
                    .addOption(OptionType.STRING, "player", "Minecraft player name", true)
                    .addOption(OptionType.STRING, "message", "Private message", true);
            case PROFILE, PLAYTIME, SEEN -> command.addOption(OptionType.STRING, "player", "Leave blank for your linked account");
            case LINK -> command.addOption(OptionType.STRING, "code", "Private code from /discord link in Minecraft", true);
            case STATUS, UNLINK -> command;
        };
    }

    MessageEmbed reply(SlashCommandInteraction interaction, DiscordSettings config, Context context) throws IOException {
        var guild = interaction.getGuild();
        var servers = guild == null ? Set.<String>of() : DiscordBot.linkedServers(config, guild);
        if (servers.isEmpty()) {
            return error("Access denied", "This Discord server is not linked to Moonbase.");
        }
        var allowed = config.commandRoles.get(key);
        if (allowed != null) {
            var member = interaction.getMember();
            if (member == null || member.getRoles().stream().noneMatch(role -> allowed.contains(role.getId()))) {
                return error("Access denied", "You need an allowed Discord role to use `/" + key + "`.");
            }
        }
        return switch (this) {
            case LIST -> {
                var option = interaction.getOption("server");
                yield DiscordBot.roster(context.proxy(), servers, context.hidden(),
                        option == null ? null : option.getAsString().strip(),
                        player -> context.network() != null && context.network().away(player));
            }
            case STATUS -> context.monitor().embed(servers);
            case PROFILE, PLAYTIME, SEEN -> activity(interaction, servers, context);
            case WHISPER, MAIL -> {
                var service = context.messaging().get();
                if (context.state() == null || service == null) yield unavailable();
                String account = interaction.getUser().getId();
                var id = context.state().minecraft(account);
                if (id == null) yield error("Link required", "Use /discord link in Minecraft first.");
                var player = interaction.getOption("player");
                var message = interaction.getOption("message");
                if (player == null || message == null) yield unavailable();
                boolean sent = service.send(context, servers, id, account, player.getAsString().strip(),
                        message.getAsString(), this == MAIL);
                yield sent ? success(this == MAIL ? "Mail sent" : "Whisper sent", "Sent to Minecraft.")
                        : error("Not sent", "Check the player name, linked servers, permissions and message limits.");
            }
            case LINK, UNLINK -> account(interaction, servers, context);
        };
    }

    private MessageEmbed account(SlashCommandInteraction interaction, Set<String> servers, Context context) throws IOException {
        DiscordState state = context.state();
        if (state == null) {
            return unavailable();
        }
        String id = interaction.getUser().getId();
        if (this == UNLINK) {
            state.unlink(id);
            return success("Account disconnected", "You can relink using `/discord link` in Minecraft.");
        }
        if (state.minecraft(id) != null) {
            return error("Already linked", "Use `/unlink` before connecting another Minecraft account.");
        }
        var code = interaction.getOption("code");
        Player player = code == null ? null : state.link(code.getAsString(), id,
                candidate -> !context.hidden().test(candidate) && present(candidate, servers));
        if (player == null) {
            if (state.limited(id)) {
                return error("Too many attempts", "Wait a minute before trying `/link` again.");
            }
            return error("Could not link", "Check your code and stay online and visible on a linked server. "
                    + "Use `/discord link` in Minecraft for a new code.");
        }
        context.linked().accept(player, id);
        return success("Account linked", "Connected to `" + player.getUsername().replace('`', ' ') + "`. Try `/profile`.");
    }

    private MessageEmbed activity(SlashCommandInteraction interaction, Set<String> servers, Context context) {
        var option = interaction.getOption("player");
        var store = context.activity();
        var id = option != null || context.state() == null ? null : context.state().minecraft(interaction.getUser().getId());
        if (option == null && id == null) {
            return error("Choose a player", "Specify a Minecraft name or link using `/discord link` in Minecraft.");
        }
        var lookup = (id == null ? store.find(option.getAsString().strip()) : store.find(id))
                .toCompletableFuture().orTimeout(5, TimeUnit.SECONDS).join();
        PlayerActivity.View view = lookup == null ? null : lookup.view();
        if (view != null && view.hidden()) {
            view = view.offline();
        }
        if (view == null) {
            return unknown();
        }
        var player = context.proxy().getPlayer(view.id()).orElse(null);
        if (player != null && context.hidden().test(player)) {
            // A lookup can race a visibility change. Only a frozen logout view is safe in that case.
            if (view.online()) {
                return unknown();
            }
            player = null;
        }
        return describe(view, servers, player, context.network());
    }

    MessageEmbed describe(PlayerActivity.View view, Set<String> servers, Player player, NetworkUtilities network) {
        if (this == SEEN) {
            if (player != null) {
                String server = player.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("");
                return servers.contains(server.toLowerCase(Locale.ROOT)) ? success(view.name(), "Online on " + server) : unknown();
            }
            if (view.online() || view.lastSeen() == null || !servers.contains(view.server().toLowerCase(Locale.ROOT))) return unknown();
            long epoch = view.lastSeen().getEpochSecond();
            return success(view.name(), "Last seen on " + view.server() + " <t:" + epoch + ":R> (<t:" + epoch + ":f>).");
        }
        var times = view.serverTotals().entrySet().stream()
                .filter(entry -> servers.contains(entry.getKey().toLowerCase(Locale.ROOT)))
                .toList();
        if (times.isEmpty()) {
            return unknown();
        }
        var embed = new EmbedBuilder().setColor(0x5865F2).setTitle(
                (this == PROFILE ? "Profile" : "Playtime") + " · " + view.name());
        long millis = times.stream().mapToLong(Map.Entry::getValue).sum();
        embed.addField("Linked servers", ActivityCommands.format(millis), true);
        if (this == PROFILE) {
            if (player != null) {
                var connection = player.getCurrentServer().orElse(null);
                if (connection != null && servers.contains(connection.getServerInfo().getName().toLowerCase(Locale.ROOT))) {
                    var name = connection.getServerInfo().getName();
                    boolean away = network != null && network.away(player);
                    embed.addField(away ? "AFK" : "Online", name, true);
                    var stats = network == null ? null : network.stats(player);
                    if (stats != null && player.getCurrentServer().orElse(null) == connection) {
                        embed.addField("Current server", "Deaths **" + stats.deaths() + "** · Player kills **" + stats.kills()
                                + "** · Mob kills **" + stats.mobs() + "**\nDistance **" + stats.metres()
                                + " m** · Jumps **" + stats.jumps() + "**", false);
                    }
                }
            } else if (!view.online() && view.lastSeen() != null && servers.contains(view.server().toLowerCase(Locale.ROOT))) {
                embed.addField("Last seen", view.server() + " · <t:" + view.lastSeen().getEpochSecond() + ":R>", true);
            }
        } else {
            var list = new StringBuilder();
            for (var entry : times) {
                String line = "`" + entry.getKey().replace('`', ' ') + "` · " + ActivityCommands.format(entry.getValue()) + "\n";
                if (list.length() + line.length() >= MessageEmbed.DESCRIPTION_MAX_LENGTH) {
                    list.append("…");
                    break;
                }
                list.append(line);
            }
            embed.setDescription(list);
        }
        return embed.build();
    }

    private static boolean present(Player player, Set<String> servers) {
        return player.getCurrentServer()
                .map(connection -> servers.contains(connection.getServerInfo().getName().toLowerCase(Locale.ROOT)))
                .orElse(false);
    }

    private static MessageEmbed unknown() {
        return error("Player unavailable", "No public activity for this player on the linked servers.");
    }

    static MessageEmbed unavailable() {
        return error("Unavailable", "Moonbase could not complete this request. Please try again later.");
    }

    private static MessageEmbed error(String title, String text) {
        return new EmbedBuilder().setColor(0xED4245).setTitle(title).setDescription(text).build();
    }

    private static MessageEmbed success(String title, String text) {
        return new EmbedBuilder().setColor(0x57F287).setTitle(title).setDescription(text).build();
    }
}
