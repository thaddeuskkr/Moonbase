package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.format.SignFormatting;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class SignFormattingTest {
    private static SignFormatting allow(String... names) {
        var granted = Set.of(names);
        return new SignFormatting(node -> node.startsWith("moonbase.sign.format.")
                && granted.contains(node.substring("moonbase.sign.format.".length())));
    }

    private static String plain(SignFormatting format, String input) {
        return format.spans(input).stream().map(SignFormatting.Span::text).collect(Collectors.joining());
    }

    @Test
    void mixesLegacyCodesWithNestedMiniMessageAndResets() {
        var format = allow("green", "red", "bold", "italic", "reset", "hex");
        var spans = format.spans("&a<b>Shop</b> &lX&cY&rZ");
        assertEquals("Shop XYZ", plain(format, "&a<b>Shop</b> &lX&cY&rZ"));
        assertEquals(0x55ff55, spans.getFirst().color());
        assertTrue(spans.getFirst().bold());
        assertFalse(spans.get(1).bold());
        assertTrue(spans.get(2).bold());
        assertFalse(spans.get(3).bold());
        assertEquals(0xff5555, spans.get(3).color());
        assertNull(spans.getLast().color());
        var hex = format.spans("&#1234Ab<i>Old & new</i>").getFirst();
        assertEquals(0x1234ab, hex.color());
        assertTrue(hex.italic());
        assertEquals("Old & new", hex.text());
    }

    @Test
    void deniedAndInteractiveTagsAreLiteralEvenAlongsidePermittedText() {
        var format = new SignFormatting(node -> !node.endsWith(".red") && !node.endsWith(".hex"));
        for (String literal : new String[]{"&cRed", "<red>Red</red>", "&#abc123Hex", "<#abcdef>Hex",
                "<click:run_command:'/op @s'>Test</click>", "<hover:show_text:'text'>Hi</hover>",
                "<newline><font:minecraft:default><selector:@a>", "<gradient:red:gold>Test</gradient>",
                "<gradient:#123456:blue>Test</gradient>", "<color:red>Red</color>"}) {
            assertEquals(literal, plain(format, "&a" + literal));
        }
        assertEquals("&l<b>Hi", plain(allow(), "&l<b>Hi"));
    }

    @Test
    void gradientsAndRainbowSurviveFlatteningForNativeSigns() {
        var format = allow("gradient", "red", "gold", "bold", "rainbow");
        var spans = format.spans("<gradient:red:gold>&lABC");
        assertEquals(3, spans.size());
        assertTrue(spans.stream().allMatch(SignFormatting.Span::bold));
        assertEquals(0xff5555, spans.getFirst().color());
        assertEquals(0xffaa00, spans.getLast().color());
        assertTrue(format.spans("<rainbow>Town").stream().map(SignFormatting.Span::color).distinct().count() > 1);
    }

    @Test
    void savedStylesReopenAsEditableCodesAndReproduceTheLine() {
        var format = new SignFormatting(node -> true);
        assertEquals("&a&lShop", format.editable(format.spans("&a<b>Shop")));
        assertEquals("&#1234ab&oGate", format.editable(format.spans("<#1234AB><i>Gate")));
        assertEquals("<gradient:red:gold>&lTown", format.editable(format.spans("<gradient:red:gold><bold>Town")));
        assertEquals("<rainbow>Port", format.editable(format.spans("<rainbow>Port")));
        for (String line : List.of("", "No styling", "&a<b>Shop</b> &lX&cY&rZ", "<i>A<u>B</u>C</i>D",
                "&k&n&mX&rY", "&#1234abX&lY", "<gradient:red:blue:gold>Harbor", "<rainbow>Port")) {
            var saved = format.spans(line);
            assertEquals(saved, format.spans(format.editable(saved)), line);
        }
    }

    @Test
    void reopenedTextEscapesLiteralCodesAndOnlyOffersPermittedFormatting() {
        var format = allow("green", "bold", "gold");
        var literal = List.of(new SignFormatting.Span("R&D &a<green>Shop", null, true, false, false, false, false));
        assertEquals(literal, format.spans(format.editable(literal)));
        var path = List.of(new SignFormatting.Span("Shop\\", null, true, false, false, false, false),
                new SignFormatting.Span("East", 0x55ff55, false, false, false, false, false));
        var all = new SignFormatting(node -> true);
        assertEquals(path, all.spans(all.editable(path)));
        assertEquals("&lShop", format.editable(new SignFormatting(node -> true).spans("&c&lShop")));
        var saved = format.spans("<green><b>A</b></green><gold>B</gold>C");
        assertEquals(saved, format.spans(format.editable(saved)));
    }
}
