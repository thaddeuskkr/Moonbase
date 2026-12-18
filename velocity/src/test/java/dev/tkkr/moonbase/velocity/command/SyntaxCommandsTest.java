package dev.tkkr.moonbase.velocity.command;

import com.mojang.brigadier.CommandDispatcher;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SyntaxCommandsTest {
    private final List<String> calls = new ArrayList<>();
    private final SimpleCommand command = new SimpleCommand() {
        @Override
        public void execute(Invocation invocation) {
            calls.add(invocation.alias() + " " + List.of(invocation.arguments()));
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            calls.add("suggest " + List.of(invocation.arguments()));
            return List.of("Alice", "Bob");
        }
    };

    @Test
    void settingsAndTextConfirmationsReachTheDispatcher() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        for (String name : List.of("moonbase", "bed", "back", "tpa")) {
            dispatcher.getRoot().addChild(SyntaxCommands.brigadier(name, name, command).getNode());
        }
        var source = source();
        dispatcher.execute("moonbase settings friends remove Alex confirm", source);
        dispatcher.execute("moonbase settings visits both", source);
        dispatcher.execute("moonbase settings invite Crew send Alex", source);
        dispatcher.execute("bed !confirm", source);
        dispatcher.execute("back !confirm", source);
        dispatcher.execute("tpa !confirm Alex", source);
        assertEquals(List.of("moonbase [settings, friends, remove, Alex, confirm]", "moonbase [settings, visits, both]",
                "moonbase [settings, invite, Crew, send, Alex]", "bed [!confirm]", "back [!confirm]", "tpa [!confirm, Alex]"), calls);
    }

    @Test
    void namesArgumentsAndPassesThemToTheCommand() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("msg", "msg", command).getNode());
        CommandSource source = source();

        assertNotNull(dispatcher.getRoot().getChild("msg").getChild("player").getChild("message"));
        dispatcher.execute("msg Bob hello  there", source);
        dispatcher.execute("msg", source);
        var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("msg b", source)).join();

        assertEquals(List.of("msg [Bob, hello, there]", "msg []", "suggest [b]"), calls);
        assertEquals(List.of("Bob"), suggestions.getList().stream().map(suggestion -> suggestion.getText()).toList());
    }

    @Test
    void discordHasExplicitLinkAndUnlinkActions() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        SimpleCommand discord = invocation -> calls.add(List.of(invocation.arguments()).toString());
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("discord", "discord", discord).getNode());
        var source = source();
        var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("discord ", source)).join();
        assertEquals(List.of("link", "unlink"), suggestions.getList().stream().map(value -> value.getText()).toList());
        dispatcher.execute("discord", source);
        dispatcher.execute("discord link", source);
        dispatcher.execute("discord unlink", source);
        assertEquals(List.of("[]", "[link]", "[unlink]"), calls);
    }

    @Test
    void endsTheChainWhereAPlainWordCannotHoldTheArgument() {
        var tp = SyntaxCommands.brigadier("tp", "tp", command).getNode();

        String rest = "player|x> <player|y> <z> <yaw|world> <pitch> <world";
        assertNotNull(tp.getChild(rest));
        assertEquals(List.of(), List.copyOf(tp.getChild(rest).getChildren()));
        assertNotNull(SyntaxCommands.brigadier("sbc", "sbc", command).getNode().getChild("servers> <message"));
    }

    @Test
    void givesEachGroupActionItsOwnArguments() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("party", "party", command,
                (source, partial) -> partial.startsWith("@") ? List.of("@Alice", "@Bob") : List.of()).getNode());
        CommandSource source = source();
        var party = dispatcher.getRoot().getChild("party");

        assertNotNull(party.getChild("create").getChild("name").getChild("password"));
        assertNotNull(party.getChild("join").getChild("group").getChild("password"));
        assertNotNull(party.getChild("invite").getChild("player"));
        assertNull(party.getChild("invite").getChild("player").getChild("password"));
        assertNotNull(party.getChild("chat").getChild("message"));
        assertEquals(List.of(), List.copyOf(party.getChild("leave").getChildren()));

        dispatcher.execute("party create crew secret", source);
        dispatcher.execute("party leave", source);
        dispatcher.execute("party chat hello  there", source);
        var invite = dispatcher.getCompletionSuggestions(dispatcher.parse("party invite b", source)).join();
        var mention = dispatcher.getCompletionSuggestions(dispatcher.parse("party chat hi @b", source)).join();
        var plain = dispatcher.getCompletionSuggestions(dispatcher.parse("party chat hi b", source)).join();

        assertEquals(List.of("party [create, crew, secret]", "party [leave]", "party [chat, hello, there]",
                "suggest [invite, b]", "suggest [chat, hi, @b]", "suggest [chat, hi, b]"), calls);
        assertEquals(List.of("Bob"), invite.getList().stream().map(suggestion -> suggestion.getText()).toList());
        assertEquals(List.of("@Bob"), mention.getList().stream().map(suggestion -> suggestion.getText()).toList());
        assertEquals("party chat hi ".length(), mention.getRange().getStart());
        assertEquals(List.of("Bob"), plain.getList().stream().map(suggestion -> suggestion.getText()).toList());
    }

    @Test
    void buildsEachSubcommandFromItsOwnSyntaxAndHidesTheOnesASourceCannotUse() throws Exception {
        SimpleCommand quiet = new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
                calls.add(invocation.alias() + " " + List.of(invocation.arguments()));
            }
        };
        var root = SyntaxCommands.brigadier("moonbase",
                new java.util.LinkedHashMap<>(java.util.Map.of("spy", "socialspy", "msg", "msg", "mail", "mail")),
                name -> name.equals("mail") ? source -> false : null, quiet, null).getNode();
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(root);
        CommandSource source = source();

        assertNotNull(root.getChild("msg").getChild("player").getChild("message"));
        assertNotNull(root.getChild("mail").getChild("send").getChild("player"));
        assertEquals(false, root.getChild("mail").canUse(source));
        assertEquals(true, root.getChild("msg").canUse(source));

        dispatcher.execute("moonbase msg Bob hi", source);
        var toggle = dispatcher.getCompletionSuggestions(dispatcher.parse("moonbase spy o", source)).join();

        assertEquals(List.of("moonbase [msg, Bob, hi]"), calls);
        assertEquals(List.of("off", "on"), toggle.getList().stream().map(suggestion -> suggestion.getText()).sorted()
                .toList());
    }

    private static CommandSource source() {
        return (CommandSource) Proxy.newProxyInstance(CommandSource.class.getClassLoader(),
                new Class<?>[]{CommandSource.class}, (ignored, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> true;
                    case "getPermissionValue" -> com.velocitypowered.api.permission.Tristate.TRUE;
                    default -> null;
                });
    }
}
