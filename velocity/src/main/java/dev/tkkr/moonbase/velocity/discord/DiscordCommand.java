package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.SlashCommandInteraction;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.util.Set;
import java.util.function.Predicate;

/** Registration, role configuration and dispatch all use the same command name. */
public enum DiscordCommand {
    LIST("list") {
        @Override
        SlashCommandData definition() {
            return Commands.slash(key, "List online Minecraft players by server")
                    .addOption(OptionType.STRING, "server", "Limit the list to one backend");
        }

        @Override
        MessageEmbed execute(SlashCommandInteraction interaction, Set<String> servers,
                             ProxyServer proxy, Predicate<Player> hidden) {
            var option = interaction.getOption("server");
            String filter = option == null ? null : option.getAsString().strip();
            return DiscordBot.roster(proxy, servers, hidden, filter);
        }
    };

    final String key;

    DiscordCommand(String key) {
        this.key = key;
    }

    public static DiscordCommand find(String name) {
        for (var command : values()) {
            if (command.key.equals(name)) {
                return command;
            }
        }
        return null;
    }

    abstract SlashCommandData definition();

    abstract MessageEmbed execute(SlashCommandInteraction interaction, Set<String> servers,
                                  ProxyServer proxy, Predicate<Player> hidden);

    final MessageEmbed reply(SlashCommandInteraction interaction, DiscordSettings config,
                             ProxyServer proxy, Predicate<Player> hidden) {
        var guild = interaction.getGuild();
        var servers = guild == null ? Set.<String>of() : DiscordBot.linkedServers(config, guild);
        if (servers.isEmpty()) {
            return new EmbedBuilder().setColor(0xED4245).setTitle("Access denied")
                    .setDescription("This Discord server is not linked to Moonbase.").build();
        }
        var allowed = config.commandRoles.get(key);
        if (allowed != null) {
            var member = interaction.getMember();
            if (member == null || member.getRoles().stream().noneMatch(role -> allowed.contains(role.getId()))) {
                return new EmbedBuilder().setColor(0xED4245).setTitle("Access denied")
                        .setDescription("You need an allowed Discord role to use `/" + key + "`.").build();
            }
        }
        return execute(interaction, servers, proxy, hidden);
    }
}
