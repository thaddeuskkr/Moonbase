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
    void standaloneChatAliasesKeepTheirArgumentPaths() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        var root = SyntaxCommands.brigadier("moonbase", "moonbase", command).getNode();
        dispatcher.getRoot().addChild(root);
        var source = source();
        for (String alias : dev.tkkr.moonbase.utility.ChatCommandNames.COMMANDS) {
            if (!alias.equals("moonbase")) assertNotNull(root.getChild(alias), alias);
        }
        dispatcher.execute("moonbase msg Bob hello", source);
        dispatcher.execute("moonbase party color red", source);
        var input = "moonbase friends accept B";
        var result = dispatcher.getCompletionSuggestions(dispatcher.parse(input, source)).join();
        assertEquals(List.of("moonbase [msg, Bob, hello]", "moonbase [party, color, red]",
                "suggest [friends, accept, B]"), calls);
        assertEquals("moonbase friends accept Bob", result.getList().getFirst().apply(input));
        assertNull(root.getChild("settings").getChild("friends"));
        assertNotNull(root.getChild("friends").getChild("remove")
                .getChild("player").getChild("confirmation"));
    }

    @Test
    void settingsAndTextConfirmationsReachTheDispatcher() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        for (String name : List.of("moonbase", "bed", "back", "tpa")) {
            dispatcher.getRoot().addChild(SyntaxCommands.brigadier(name, name, command).getNode());
        }
        var source = source();
        dispatcher.execute("moonbase friends remove Alex confirm", source);
        dispatcher.execute("moonbase settings visits both", source);
        dispatcher.execute("moonbase settings invite Crew send Alex", source);
        dispatcher.execute("bed !confirm", source);
        dispatcher.execute("back !confirm", source);
        dispatcher.execute("tpa !confirm Alex", source);
        assertEquals(List.of("moonbase [friends, remove, Alex, confirm]", "moonbase [settings, visits, both]",
                "moonbase [settings, invite, Crew, send, Alex]", "bed [!confirm]", "back [!confirm]", "tpa [!confirm, Alex]"), calls);
    }

    @Test
    void friendsAliasesAndRootExposeTheSameActionsAndConfirmation() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        for (String name : List.of("friends", "friend", "moonbase")) {
            dispatcher.getRoot().addChild(SyntaxCommands.brigadier(name, name, command).getNode());
        }
        var source = source();
        dispatcher.execute("friends", source);
        dispatcher.execute("friend add Bob", source);
        dispatcher.execute("moonbase friends online 2", source);
        dispatcher.execute("friends remove Bob confirm", source);
        assertEquals(List.of("friends []", "friend [add, Bob]", "moonbase [friends, online, 2]",
                "friends [remove, Bob, confirm]"), calls);
        var players = dispatcher.getCompletionSuggestions(dispatcher.parse("friend accept B", source)).join();
        assertEquals(List.of("Bob"), players.getList().stream().map(value -> value.getText()).toList());
        var confirm = dispatcher.getCompletionSuggestions(dispatcher.parse("moonbase friends remove Bob c", source)).join();
        assertEquals(List.of("confirm"), confirm.getList().stream().map(value -> value.getText()).toList());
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
    void chatCompletionsReplaceOnlyTheLastWordAndStayOutOfUnformattedText() {
        var dispatcher = new CommandDispatcher<CommandSource>();
        SimpleCommand quiet = invocation -> {};
        for (String label : List.of("msg", "group", "moonbase", "mail", "alert", "sudo")) {
            dispatcher.getRoot().addChild(SyntaxCommands.brigadier(label, label, quiet).getNode());
        }
        var source = source();
        for (String prefix : List.of("msg Alex ", "group send Crew ", "moonbase message Alex ")) {
            for (String token : List.of(":skull:", "[ping]")) {
                String input = prefix + "hello " + token.substring(0, 4);
                var results = dispatcher.getCompletionSuggestions(dispatcher.parse(input, source)).join();
                assertEquals(List.of(prefix + "hello " + token),
                        results.getList().stream().map(s -> s.apply(input)).toList(), input);
            }
        }
        for (String prefix : List.of("mail send Alex ", "alert show 5 green chat ", "sudo Alex ")) {
            var results = dispatcher.getCompletionSuggestions(dispatcher.parse(prefix + ":sku", source)).join();
            assertEquals(List.of(), results.getList(), prefix);
        }
    }

    @Test
    void discordHasExplicitLinkAndUnlinkActions() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        SimpleCommand discord = invocation -> calls.add(List.of(invocation.arguments()).toString());
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("discord", "discord", discord).getNode());
        var source = source();
        var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("discord ", source)).join();
        assertEquals(List.of("link", "notifications", "unlink"), suggestions.getList().stream().map(value -> value.getText()).toList());
        dispatcher.execute("discord", source);
        dispatcher.execute("discord link", source);
        dispatcher.execute("discord unlink", source);
        assertEquals(List.of("[]", "[link]", "[unlink]"), calls);
    }

    @Test
    void alertsKeepAllFourArgumentsAndAcceptEverySuggestedOutput() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        SimpleCommand alert = invocation -> calls.add(String.join(" ", invocation.arguments()));
        for (String label : List.of("alert", "moonbase:alert", "moonbase")) {
            dispatcher.getRoot().addChild(SyntaxCommands.brigadier(label, label.replace("moonbase:", ""), alert).getNode());
        }
        for (String prefix : List.of("alert ", "moonbase:alert ", "moonbase alert ")) {
            String draft = "menu countdown * yellow bar,chat 3m10s";
            dispatcher.execute(prefix + draft, source());
            assertEquals(prefix.equals("moonbase alert ") ? "alert " + draft : draft, calls.getLast());
            for (String action : List.of("show", "countdown")) {
                String path = prefix + action + " ";
                var node = dispatcher.findNode(List.of(path.strip().split(" ")));
                for (String field : List.of("duration", "colour", "outputs", "message")) {
                    node = node.getChild(field);
                    assertNotNull(node, path + field);
                }
                String input = path + "30 red bar,c";
                var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse(input, source())).join();
                assertEquals(List.of(path + "30 red bar,chat"),
                        suggestions.getList().stream().map(value -> value.apply(input)).toList());
                for (String outputs : dev.tkkr.moonbase.utility.Alert.OUTPUTS) {
                    String args = action + " 30 red " + outputs + " Dragon fight";
                    dispatcher.execute(prefix + args, source());
                    assertEquals(prefix.equals("moonbase alert ") ? "alert " + args : args, calls.getLast());
                }
            }
        }
    }

    @Test
    void proxyAlertServerBranchKeepsCommaSeparatedNamesAndCompletions() throws Exception {
        String syntax = dev.tkkr.moonbase.utility.CommandSyntax.NETWORK_ALERT;
        var dispatcher = new CommandDispatcher<CommandSource>();
        SimpleCommand alert = invocation -> calls.add(String.join(" ", invocation.arguments()));
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("alert", syntax, alert).getNode());
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("moonbase", java.util.Map.of("alert", syntax),
                ignored -> source -> true, alert, null).getNode());
        assertNull(SyntaxCommands.brigadier("alert", "alert", alert).getNode().getChild("server"));
        for (String prefix : List.of("alert ", "moonbase alert ")) {
            String path = prefix + "server lobby,smp countdown 3m10s blue ";
            String input = path + "bar,c";
            var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse(input, source())).join();
            assertEquals(List.of(path + "bar,chat"),
                    suggestions.getList().stream().map(value -> value.apply(input)).toList());
            String command = path + "bar,chat Get ready";
            dispatcher.execute(command, source());
            assertEquals(command.substring(command.indexOf(' ') + 1), calls.getLast());
            dispatcher.execute(prefix + "stop abcdef123456", source());
            assertEquals(prefix.startsWith("moonbase") ? "alert stop abcdef123456" : "stop abcdef123456", calls.getLast());
        }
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
        SimpleCommand quiet = invocation -> calls.add(invocation.alias() + " " + List.of(invocation.arguments()));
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
