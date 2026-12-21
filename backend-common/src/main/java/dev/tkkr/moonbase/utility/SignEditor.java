package dev.tkkr.moonbase.utility;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.tkkr.moonbase.format.PlayerFormats;
import dev.tkkr.moonbase.format.SignFormatting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** A direct selection and the next-click fallback share the same dialog and save checks. */
public final class SignEditor<P> extends UtilityContext<P> {
    private static final int LIMIT = 256;
    private static final Pattern LEADING_COLOR = Pattern.compile("^(&#[0-9a-f]{6}|&[0-9a-f]|<gradient:[^>]+>|<rainbow>)");

    /** A backend snapshot and a save bound to its original sign and side. */
    public record Target(List<String> lines, IntFunction<List<SignFormatting.Span>> styles, Predicate<List<String>> submit) {
        public static final Target BLOCKED = new Target(List.of(), ignored -> List.of(), ignored -> false);

        public Target {
            lines = List.copyOf(lines);
        }
    }

    private record Edit(long until, Target target, List<String> inputs) {}
    private record Draft(String text, String color, String end, String style) {
        static Draft read(BiFunction<String, String, String> input) {
            return new Draft(input.apply("line", "text"), option(input, "color"), option(input, "end"), option(input, "style"));
        }

        private static String option(BiFunction<String, String, String> input, String key) {
            String value = input.apply(key, "text");
            return value == null ? "none" : value;
        }
    }

    private final Map<UUID, Long> waiting = new HashMap<>();
    private final Map<UUID, Edit> edits = new HashMap<>();

    SignEditor(UtilityContext<P> context) {
        super(context);
    }

    void select(P player) {
        if (!utilities().menu().enabled()) {
            respond(player, "sign-disabled", "<red>Sign dialogs are disabled. Use the normal sign editor.</red>");
            return;
        }
        UUID id = platform.id(player);
        forget(id);
        Target target = platform.signTarget(player);
        if (target != null) {
            if (target == Target.BLOCKED || !show(player, target)) {
                respond(player, "sign-blocked", "<red>You cannot edit that sign.</red>");
            }
            return;
        }
        waiting.put(id, clock.millis() + 30_000);
        respond(player, "sign-select", "<green>Right-click a sign within 30 seconds to edit that side.</green>");
    }

    public SignFormatting formatting(P player) {
        boolean enabled = settings.get().utilitiesEnabled() && !utilities().disabled("sign");
        return new SignFormatting(node -> enabled && platform.allowed(player, node));
    }

    private boolean available(P player) {
        return utilities().menu().enabled() && accessible(player, "sign");
    }

    public boolean open(P player, Target target) {
        Long until = waiting.remove(platform.id(player));
        return until != null && clock.millis() < until && show(player, target);
    }

    private boolean show(P player, Target target) {
        if (!available(player) || target.lines().size() != 4) return false;
        var format = formatting(player);
        List<String> inputs = new ArrayList<>();
        for (int i = 0; i < 4; i++) inputs.add(format.editable(target.styles.apply(i)));
        var edit = new Edit(clock.millis() + 120_000, target, inputs);
        if (!overview(player, edit)) return false;
        edits.put(platform.id(player), edit);
        return true;
    }

    private boolean overview(P player, Edit edit) {
        var page = new DialogPage("Edit Sign", 1, null).line("Choose a line to change on this side.");
        for (int i = 0; i < 4; i++) {
            String line = edit.target.lines.get(i);
            String label = line.length() > 30 ? line.substring(0, 29) + "…" : line;
            page.action("Line " + (i + 1) + " · " + (line.isEmpty() ? "Empty" : label), line, "sign line " + i);
        }
        return showDialog(player, page.json());
    }

    private static String[] options(List<String> names, SignFormatting format) {
        List<String> choices = new ArrayList<>(List.of("none", "None"));
        for (String name : names) {
            if (format.allows(name)) {
                choices.add(name);
                choices.add(Character.toUpperCase(name.charAt(0)) + name.substring(1).replace('_', ' '));
            }
        }
        return choices.toArray(String[]::new);
    }

    /** Only literal text and visual styles reach the dialog, even for a sign created by another plugin. */
    private static JsonObject preview(List<SignFormatting.Span> spans) {
        var line = new JsonObject();
        if (spans.isEmpty()) {
            line.addProperty("text", "Empty line");
            line.addProperty("color", "gray");
            line.addProperty("italic", true);
            return line;
        }
        var parts = new JsonArray();
        for (var span : spans) {
            var part = new JsonObject();
            part.addProperty("text", span.text());
            if (span.color() != null) part.addProperty("color", "#%06x".formatted(span.color()));
            if (span.bold()) part.addProperty("bold", true);
            if (span.italic()) part.addProperty("italic", true);
            if (span.underline()) part.addProperty("underlined", true);
            if (span.strike()) part.addProperty("strikethrough", true);
            if (span.obfuscated()) part.addProperty("obfuscated", true);
            parts.add(part);
        }
        line.addProperty("text", "");
        line.add("extra", parts);
        return line;
    }

    private void line(P player, Edit edit, int index, SignFormatting format, Draft draft, String value) {
        var page = new DialogPage("Sign · Line " + (index + 1), 1, "sign back");
        String plain = edit.target.lines.get(index);
        if (plain.length() > LIMIT) {
            showDialog(player, page.line("This line is too long to edit in the dialog.").json());
            return;
        }
        page.component(preview(value.equals(plain) ? edit.target.styles.apply(index) : format.spans(value)));
        if (edit.inputs.get(index).length() > LIMIT) {
            page.line("The formatting is too long to show. Replacing this text will clear its previous styles.");
        } else {
            page.line("Select Preview to refresh after edits. Leave the field empty to clear this line.");
        }
        page.text("line", "Text", LIMIT, draft.text);
        String[] colors = options(PlayerFormats.NAMED_COLORS, format);
        if (colors.length > 2) page.choice("color", "Color", draft.color, colors);
        if (colors.length > 4 && format.allows("gradient")) {
            page.choice("end", "Gradient end", draft.end, colors);
        }
        var styles = new ArrayList<>(PlayerFormats.DECORATIONS);
        styles.add("rainbow");
        String[] decorations = options(styles, format);
        if (decorations.length > 2) page.choice("style", "Style", draft.style, decorations);
        page.action("Save", "Change only this line.", "sign save " + index);
        page.action("Preview", "Refresh the formatted line without saving.", "sign preview " + index);
        showDialog(player, page.json());
    }

    void click(P player, List<String> args, BiFunction<String, String, String> input) {
        UUID id = platform.id(player);
        var edit = edits.get(id);
        if (edit != null && clock.millis() < edit.until && available(player)) {
            if (args.getFirst().equals("back")) {
                overview(player, edit);
                return;
            }
            int index = Integer.parseInt(args.getLast()); // Only server-bound buttons supply the index.
            String plain = edit.target.lines.get(index);
            String initial = edit.inputs.get(index);
            var format = formatting(player);
            if (args.getFirst().equals("line")) {
                String text = initial.length() > LIMIT ? plain : initial;
                line(player, edit, index, format, new Draft(text, "none", "none", "none"), plain);
                return;
            }
            var draft = Draft.read(input);
            String value = styled(draft, format, initial);
            if (value != null) {
                // Other lines travel as plain text so the backend keeps their original components.
                if (value.equals(initial)) value = plain;
                else if (value.equals(plain) && !plain.isEmpty() && initial.length() <= LIMIT && format.allows("reset")) {
                    value = "&r" + plain; // Removing just the codes is an intentional style change.
                }
                if (args.getFirst().equals("preview")) {
                    line(player, edit, index, format, draft, value);
                    return;
                }
                var updated = new ArrayList<>(edit.target.lines);
                updated.set(index, value);
                edits.remove(id);
                platform.closeDialog(player);
                if (!edit.target.submit.test(updated)) failed(player);
                return;
            }
        }
        edits.remove(id);
        platform.closeDialog(player);
        failed(player);
    }

    private void failed(P player) {
        respond(player, "sign-failed", "<red>Could not edit that sign. Check your choices and reopen it with /sign.</red>");
    }

    private static String styled(Draft draft, SignFormatting format, String initial) {
        String text = draft.text;
        if (text == null || text.length() > LIMIT || text.indexOf('§') >= 0
                || text.chars().anyMatch(Character::isISOControl)) return null;
        String color = draft.color;
        String end = draft.end;
        String style = draft.style;
        String prefix = "";
        if (!color.equals("none")) {
            if (!PlayerFormats.NAMED_COLORS.contains(color) || !format.allows(color)) return null;
            prefix = "<" + color + ">";
        }
        if (!end.equals("none")) {
            if (prefix.isEmpty() || !format.allows("gradient")
                    || !PlayerFormats.NAMED_COLORS.contains(end) || !format.allows(end)) return null;
            prefix = "<gradient:" + color + ":" + end + ">";
        }
        if (!prefix.isEmpty() || "rainbow".equals(style)) {
            // An existing leading color would override the picker. Preserve intentional inline changes.
            var previous = LEADING_COLOR.matcher(initial);
            if (previous.find() && text.startsWith(previous.group())) text = text.substring(previous.end());
        }
        if (!style.equals("none")) {
            if (!(PlayerFormats.DECORATIONS.contains(style) || style.equals("rainbow")) || !format.allows(style)) return null;
            prefix += "<" + style + ">";
        }
        return draft.text.isEmpty() ? "" : prefix + text;
    }

    void expire() {
        long now = clock.millis();
        waiting.values().removeIf(until -> now >= until);
        edits.values().removeIf(edit -> now >= edit.until);
    }

    void forget(UUID id) {
        waiting.remove(id);
        edits.remove(id);
    }
}
