package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClickArgumentsTest {
    @Test
    void fillsPlaceholdersOnlyInsideQuotedClickArguments() {
        assertEquals("<click:run_command:\"/tpaccept Alice\"><player></click>",
                ClickArguments.inline("<click:run_command:\"/tpaccept <player>\"><player></click>",
                        Map.of("player", "Alice")));
        assertEquals("<click:run_command:'/mail read 2'>x</click>",
                ClickArguments.inline("<click:run_command:'<command>'>x</click>", Map.of("command", "/mail read 2")));
    }

    @Test
    void escapesValuesForTheirQuoteAndLeavesUnknownPlaceholders() {
        assertEquals("<click:run_command:'/a it\\'s \\\\ <other>'>",
                ClickArguments.inline("<click:run_command:'/a <value> <other>'>", Map.of("value", "it's \\")));
        assertEquals("it's \\", ClickArguments.unquote("'it\\'s \\\\'"));
        assertEquals("/plain", ClickArguments.unquote("/plain"));
    }

    @Test
    void buildsQuotedArgumentsOnlyWhenNeeded() {
        assertEquals("<click:run_command:/dmtoggle><hover:show_text:\"Click to run /dmtoggle\"><green>/dmtoggle</green>"
                + "</hover></click>", ClickArguments.run("/dmtoggle", "green"));
        assertEquals("<click:run_command:\"/tpaccept <player>\"><hover:show_text:\"Click to run /tpaccept\">"
                + "<green>/tpaccept</green></hover></click>", ClickArguments.run("/tpaccept <player>", "/tpaccept", "green"));
    }

    @Test
    void suggestionsStopBeforeTheFirstArgument() {
        assertEquals("/msg ", ClickArguments.suggestion("/msg [player] [message]"));
        assertEquals("/group create ", ClickArguments.suggestion("/group create [name] [password]"));
        assertEquals("/group ", ClickArguments.suggestion("/group [create|list|join|invite|accept|leave|chat]"));
        assertEquals("/moonbase help", ClickArguments.suggestion("/moonbase help"));
        assertEquals("<click:suggest_command:\"/delhome \"><hover:show_text:\"Click to fill in /delhome\">"
                + "<white>/delhome</white></hover></click>", ClickArguments.suggest("/delhome ", "/delhome", "white"));
    }
}
