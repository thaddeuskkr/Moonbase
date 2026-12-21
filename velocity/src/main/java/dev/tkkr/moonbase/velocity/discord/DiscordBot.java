package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.channel.ChannelDeleteEvent;
import net.dv8tion.jda.api.events.guild.GuildAvailableEvent;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class DiscordBot extends ListenerAdapter implements AutoCloseable {
    private final DiscordCommand.Context context;
    private final VelocityDeliveryService delivery;
    private final Logger logger;
    private volatile DiscordSettings settings;
    private volatile boolean closed;
    private volatile boolean failed;
    private JDA client;
    private volatile JDA ready;

    DiscordBot(VelocityDeliveryService delivery, Logger logger, DiscordSettings settings, DiscordCommand.Context context) {
        this.context = context;
        this.delivery = delivery;
        this.logger = logger;
        this.settings = settings;
        Thread.ofVirtual().name("moonbase-discord-login").start(this::login);
    }

    JDA session() {
        var session = ready;
        return session != null && session.getStatus() == JDA.Status.CONNECTED ? session : null;
    }

    void notifyPlayer(UUID id, String account, String text, BooleanSupplier visible) {
        var session = session();
        if (session == null || closed) return;
        Consumer<Throwable> failure = error ->
                logger.debug("Private Discord notification unavailable ({})", error.getClass().getSimpleName());
        sendPrivate(session, account, text, () -> !closed && session == session() && visible.getAsBoolean()
                && account.equals(context.state().notifications(id)), failure);
    }

    static void sendPrivate(JDA session, String account, String text, BooleanSupplier allowed, Consumer<Throwable> failure) {
        if (!allowed.getAsBoolean()) return;
        session.openPrivateChannelById(account).queue(channel -> {
            // Opening a DM is asynchronous. Unlinking, opting out or changing visibility cancels a pending send.
            if (!allowed.getAsBoolean()) return;
            try {
                String body = text.length() > 1900 ? text.substring(0, 1900) + "…" : text;
                channel.sendMessage(body).setAllowedMentions(Set.of()).setSuppressEmbeds(true).queue(null, failure);
            } catch (RuntimeException error) {
                failure.accept(error);
            }
        }, failure);
    }

    DiscordIntegration.Health health() {
        var session = session();
        if (session != null) {
            return new DiscordIntegration.Health("Connected · " + session.getGuilds().size() + " guilds", true);
        }
        var current = ready;
        if (failed) {
            return new DiscordIntegration.Health("Login failed", false);
        }
        return current == null ? new DiscordIntegration.Health("Connecting", true)
                : new DiscordIntegration.Health(current.getStatus().name(), false);
    }

    private void login() {
        try {
            List<GatewayIntent> intents = settings.talkback().isEmpty() ? List.of()
                    : List.of(GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT);
            JDA session = JDABuilder.createLight(settings.token(), intents).addEventListeners(this).build();
            synchronized (this) {
                if (!closed) {
                    client = session;
                    return;
                }
            }
            session.shutdownNow();
        } catch (RuntimeException | LinkageError error) {
            failed = true;
            logger.warn("Discord bot login failed ({})", error.getClass().getSimpleName());
        }
    }

    boolean reconfigure(DiscordSettings next) {
        if (failed || !next.botEnabled || !next.token().equals(settings.token())
                || next.talkback().isEmpty() != settings.talkback().isEmpty()) {
            return false;
        }
        var previous = settings;
        settings = next;
        var session = ready;
        if (session != null && !previous.commandBackends().keySet().equals(next.commandBackends().keySet())) {
            session.getGuilds().forEach(this::syncCommands);
        }
        return true;
    }

    @Override
    public void onReady(ReadyEvent event) {
        ready = event.getJDA();
        ready.getGuilds().forEach(this::syncCommands);
    }

    @Override
    public void onGuildJoin(GuildJoinEvent event) {
        syncCommands(event.getGuild());
    }

    @Override
    public void onGuildAvailable(GuildAvailableEvent event) {
        syncCommands(event.getGuild());
    }

    @Override
    public void onChannelDelete(ChannelDeleteEvent event) {
        if (event.isFromGuild() && settings.commandBackends().containsKey(event.getChannel().getId())) {
            syncCommands(event.getGuild());
        }
    }

    static Set<String> linkedServers(DiscordSettings config, Guild guild) {
        var servers = new HashSet<String>();
        config.commandBackends().forEach((id, backends) -> {
            if (guild.getGuildChannelById(id) != null) {
                servers.addAll(backends);
            }
        });
        return servers;
    }

    private void syncCommands(Guild guild) {
        if (closed) {
            return;
        }
        if (linkedServers(settings, guild).isEmpty()) {
            // Guild commands persist across restarts. Leave unrelated commands alone.
            guild.retrieveCommands().queue(commands -> {
                if (!closed && linkedServers(settings, guild).isEmpty()) {
                    for (var command : commands) {
                        if (command.getType() == Command.Type.SLASH
                                && DiscordCommand.find(command.getName()) != null) {
                            command.delete().queue(null, error -> logger.warn("Could not remove Discord /{} in {}",
                                    command.getName(), guild.getId()));
                        }
                    }
                }
            }, error -> logger.warn("Could not check Discord commands in {}", guild.getId()));
            return;
        }
        for (var command : DiscordCommand.values()) {
            guild.upsertCommand(command.definition())
                    .queue(null, error -> logger.warn("Could not register Discord /{} in {}", command.key, guild.getId()));
        }
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        var config = settings;
        Message message = event.getMessage();
        if (closed || !accepts(config, message)) {
            return;
        }
        String text = message.getContentDisplay().replaceAll("[\\p{Cntrl}§\\p{Zl}\\p{Zp}]+", " ").strip();
        if (!text.isEmpty()) {
            delivery.deliverDiscord(config.talkback().get(message.getChannelId()), message.getAuthor().getName(), text);
        }
    }

    static boolean accepts(DiscordSettings config, Message message) {
        return message.isFromGuild()
                && config.talkback().containsKey(message.getChannelId())
                && !message.isWebhookMessage() && !message.getAuthor().isBot() && !message.getType().isSystem();
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        var config = settings;
        if (closed || event.getGuild() == null) {
            return;
        }
        var command = DiscordCommand.find(event.getName());
        if (command == null) {
            return;
        }
        event.deferReply(true).queue(hook -> Thread.ofVirtual().name("moonbase-discord-command").start(() -> {
            MessageEmbed reply;
            try {
                reply = closed || config != settings ? DiscordCommand.unavailable() : command.reply(event, config, context);
            } catch (Exception error) {
                logger.warn("Discord /{} failed ({})", command.key, error.getClass().getSimpleName());
                reply = DiscordCommand.unavailable();
            }
            hook.editOriginalEmbeds(reply).setAllowedMentions(Set.of())
                    .queue(null, error -> logger.warn("Discord /{} reply failed ({})", command.key, error.getClass().getSimpleName()));
        }), error -> logger.warn("Discord /{} acknowledgement failed", command.key));
    }

    static MessageEmbed roster(ProxyServer proxy, Set<String> servers, Predicate<Player> hidden, String filter) {
        return roster(proxy, servers, hidden, filter, ignored -> false);
    }

    static MessageEmbed roster(ProxyServer proxy, Set<String> servers, Predicate<Player> hidden, String filter,
                               Predicate<Player> away) {
        Map<String, List<String>> roster = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var server : proxy.getAllServers()) {
            String name = server.getServerInfo().getName();
            if (servers.contains(name.toLowerCase(Locale.ROOT)) && (filter == null || name.equalsIgnoreCase(filter))) {
                roster.put(name, new ArrayList<>());
            }
        }
        for (Player player : proxy.getAllPlayers()) {
            if (!hidden.test(player)) {
                player.getCurrentServer().ifPresent(connection -> {
                    var names = roster.get(connection.getServerInfo().getName());
                    if (names != null) {
                        names.add(player.getUsername() + (away.test(player) ? " [AFK]" : ""));
                    }
                });
            }
        }
        return render(roster);
    }

    static MessageEmbed render(Map<String, List<String>> roster) {
        int total = roster.values().stream().mapToInt(List::size).sum();
        var embed = new EmbedBuilder().setColor(0x5865F2).setTitle("Players online · " + total);
        if (roster.isEmpty()) {
            return embed.setDescription("No matching Minecraft servers.").build();
        }
        for (var entry : roster.entrySet()) {
            String server = entry.getKey();
            if (server.length() > 240) {
                server = server.substring(0, 239) + "…";
            }
            String label = server + " (" + entry.getValue().size() + ")";
            var names = new StringBuilder();
            int listed = 0;
            for (String name : entry.getValue().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()) {
                String player = "`" + name.replace('`', ' ') + "`";
                // Leave room for the count of players omitted from a full field.
                if (names.length() + player.length() + 24 > MessageEmbed.VALUE_MAX_LENGTH) {
                    names.append(" … +").append(entry.getValue().size() - listed).append(" more");
                    break;
                }
                if (listed > 0) {
                    names.append(' ');
                }
                names.append(player);
                listed++;
            }
            String value = names.isEmpty() ? "No players online" : names.toString();
            String hint = "Use /list server to view a specific server.";
            if (embed.getFields().size() >= MessageEmbed.MAX_FIELD_AMOUNT
                    || embed.length() + label.length() + value.length() + hint.length() > MessageEmbed.EMBED_MAX_LENGTH_BOT) {
                embed.setFooter(hint);
                break;
            }
            embed.addField(label, value, false);
        }
        return embed.build();
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (client != null) {
            client.shutdownNow();
        }
    }
}
