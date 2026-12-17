package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

final class DiscordBot extends ListenerAdapter implements AutoCloseable {
    private final ProxyServer proxy;
    private final VelocityDeliveryService delivery;
    private final Predicate<Player> hidden;
    private final Logger logger;
    private volatile DiscordSettings settings;
    private volatile boolean closed;
    private volatile boolean failed;
    private JDA client;

    DiscordBot(ProxyServer proxy, VelocityDeliveryService delivery, Predicate<Player> hidden, Logger logger, DiscordSettings settings) {
        this.proxy = proxy;
        this.delivery = delivery;
        this.hidden = hidden;
        this.logger = logger;
        this.settings = settings;
        Thread.ofVirtual().name("moonbase-discord-login").start(this::login);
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
        if (failed || !next.botEnabled || !next.token().equals(settings.token()) || !next.guildId.equals(settings.guildId)
                || next.talkback().isEmpty() != settings.talkback().isEmpty()) {
            return false;
        }
        settings = next;
        return true;
    }

    @Override
    public void onReady(ReadyEvent event) {
        if (closed) {
            return;
        }
        var guild = event.getJDA().getGuildById(settings.guildId);
        if (guild == null) {
            failed = true;
            logger.warn("Discord bot cannot find the configured guild. Check the server ID and bot installation.");
            return;
        }
        for (var command : DiscordCommand.values()) {
            guild.upsertCommand(command.definition())
                    .queue(null, error -> logger.warn("Could not register Discord /{}", command.key));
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
        return message.isFromGuild() && config.guildId.equals(message.getGuild().getId())
                && config.talkback().containsKey(message.getChannelId())
                && !message.isWebhookMessage() && !message.getAuthor().isBot() && !message.getType().isSystem();
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        var config = settings;
        if (closed || event.getGuild() == null || !event.getGuild().getId().equals(config.guildId)) {
            return;
        }
        var command = DiscordCommand.find(event.getName());
        if (command == null) {
            return;
        }
        event.replyEmbeds(command.reply(event, config, proxy, hidden)).setEphemeral(true)
                .setAllowedMentions(Set.of()).queue(null, error -> logger.warn("Discord /{} reply failed", command.key));
    }

    static MessageEmbed roster(ProxyServer proxy, DiscordSettings config, Predicate<Player> hidden, String filter) {
        Map<String, List<String>> roster = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var server : proxy.getAllServers()) {
            String name = server.getServerInfo().getName();
            if (config.includes(name) && (filter == null || name.equalsIgnoreCase(filter))) {
                roster.put(name, new ArrayList<>());
            }
        }
        for (Player player : proxy.getAllPlayers()) {
            if (!hidden.test(player)) {
                player.getCurrentServer().ifPresent(connection -> {
                    var names = roster.get(connection.getServerInfo().getName());
                    if (names != null) {
                        names.add(player.getUsername());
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
