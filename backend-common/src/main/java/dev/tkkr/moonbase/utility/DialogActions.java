package dev.tkkr.moonbase.utility;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.tkkr.moonbase.core.service.GroupPasswords;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** Only navigation and dismissal are public. Each personal page replaces the previous set of buttons. */
public final class DialogActions {
    public static final String PREFIX = "moonbase:menu/";
    static final String CLOSE = PREFIX + "close";
    static final String OPEN = PREFIX + "open/";
    private static final Pattern FIELD = Pattern.compile("\\$\\(([a-z]+)\\)");
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Clock clock;

    DialogActions(Clock clock) {
        this.clock = clock;
    }

    private static final class Session {
        final Map<String, String> buttons = new HashMap<>();
        long expires, window;
        int clicks;
    }

    /** Routes stay on the server and its authenticated link. No client can supply a route or a template. */
    public record Selection(String name, List<String> arguments, String input) {
        Selection(String name, List<String> arguments) {
            this(name, arguments, null);
        }

        public Selection {
            arguments = List.copyOf(arguments);
        }

        /** Private text travels as a separate field on the authenticated link, never a command argument. */
        public static Selection parse(String value) {
            int separator = value.indexOf('\n');
            String route = separator < 0 ? value : value.substring(0, separator);
            String input = separator < 0 ? null : value.substring(separator + 1);
            if (route.isBlank() || route.length() > 512 || route.chars().anyMatch(Character::isISOControl)) return null;
            var parts = List.of(route.split(" "));
            boolean message = parts.size() == 6 && route.startsWith("settings ui friends list ")
                    && (parts.get(4).equals("send") || parts.get(4).equals("mail"));
            if (message ? !messageValid(input)
                    : input != null && (!route.startsWith("settings ui groups ") || !passwordValid(input))) return null;
            String name = parts.getFirst();
            boolean valid = switch (name) {
                case "settings" -> parts.size() == 1 || parts.get(1).equals("ui");
                case "group" -> parts.size() == 4 && parts.get(1).equals("home") && parts.get(3).startsWith("!confirm-");
                case "channel", "tpahere", "sethome", "delhome" -> parts.size() == 2;
                case "renamehome" -> parts.size() == 3;
                case "bed" -> parts.size() == 1 || parts.size() == 2 && parts.get(1).equals("!confirm");
                case "tpa", "tpaccept", "back", "home", "sharedhome", "warp", "spawn" -> parts.size() >= 2;
                default -> false;
            };
            return valid ? new Selection(name, parts.subList(1, parts.size()), input) : null;
        }

        public String encode() {
            String route = arguments.isEmpty() ? name : name + " " + String.join(" ", arguments);
            return input == null ? route : route + "\n" + input;
        }

        @Override public String toString() {
            return "Selection[" + name + ", " + arguments + "]";
        }

        public String label() {
            return name.equals("settings") ? "moonbase" : "moonbase:" + name;
        }

        /** Menu buttons that finish by calling a command handler. Travel confirmations can also
         * originate from typed commands, so they need only the ordinary command checks. */
        public String terminalSection() {
            if ((name.equals("home") || name.equals("tpa")) && arguments.getFirst().equals("!confirm")) return null;
            return switch (name) {
                case "home", "sethome", "renamehome", "delhome" -> "homes";
                case "bed" -> arguments.isEmpty() ? "homes" : null;
                case "tpa", "tpahere" -> "teleport";
                case "channel" -> "chat";
                default -> null;
            };
        }

        public boolean proxy() {
            return chat() || UtilityCommands.PROXY_COMMANDS.contains(name) || "homes".equals(terminalSection());
        }

        public boolean chat() {
            return name.equals("settings") || name.equals("group") || name.equals("channel");
        }
    }

    static JsonObject custom(String id) {
        var action = new JsonObject();
        action.addProperty("type", "minecraft:dynamic/custom");
        action.addProperty("id", id);
        return action;
    }

    String bind(UUID player, String json) {
        var page = JsonParser.parseString(json).getAsJsonObject();
        Session session = sessions.computeIfAbsent(player, unused -> new Session());
        session.buttons.clear();
        session.expires = clock.millis() + 300_000;
        for (var button : page.getAsJsonArray("actions")) bind(session, button.getAsJsonObject());
        return page.toString();
    }

    private static void bind(Session session, JsonObject button) {
        var route = button.remove("route");
        if (route == null) return;
        String id = PREFIX + UUID.randomUUID();
        session.buttons.put(id, route.getAsString());
        button.add("action", custom(id));
    }

    void forget(UUID player) {
        sessions.remove(player);
    }

    Selection take(UUID player, String id, DialogSettings menu, BiFunction<String, String, String> input) {
        if (!menu.enabled() || !id.startsWith(PREFIX) || id.length() > 64) return null;
        Session session = sessions.computeIfAbsent(player, unused -> new Session());
        long now = clock.millis();
        if (now >= session.window) {
            session.window = now + 1000;
            session.clicks = 0;
        }
        if (++session.clicks > 16) return null;
        if (id.equals(CLOSE)) {
            session.buttons.clear();
            return new Selection("close", List.of());
        }
        if (id.startsWith(OPEN)) {
            String section = id.substring(OPEN.length());
            if (menu.label(section) == null) return null;
            session.buttons.clear();
            return new Selection("settings", List.of("ui", section));
        }
        String route = session.buttons.get(id);
        if (route == null) return null;
        if (now >= session.expires) {
            session.buttons.clear();
            return new Selection("expired", List.of());
        }
        // Sign text stays on this backend. Never parse it as a route or accept it over the link.
        if (route.startsWith("sign ")) {
            session.buttons.clear();
            return new Selection("sign", List.of(route.substring(5).split(" ")));
        }
        // Read only fields referenced by this button. For example, Back ignores incomplete text fields.
        String text = null;
        if (route.endsWith(" $(password)")) {
            route = route.substring(0, route.length() - " $(password)".length());
            text = input.apply("password", "text");
            if (!passwordValid(text)) return new Selection("invalid-password", List.of());
        } else if (route.endsWith(" $(message)")) {
            route = route.substring(0, route.length() - " $(message)".length());
            text = input.apply("message", "text");
            if (!messageValid(text)) return new Selection("invalid-message", List.of());
        }
        var fields = FIELD.matcher(route);
        var resolved = new StringBuilder();
        while (fields.find()) {
            String key = fields.group(1);
            String kind = switch (key) {
                case "timeout", "threshold" -> "number";
                default -> "text";
            };
            String value = input.apply(key, kind);
            if (value == null || !valid(key, value)) return new Selection("invalid", List.of());
            fields.appendReplacement(resolved, value);
        }
        fields.appendTail(resolved);
        if (text != null) resolved.append('\n').append(text);
        var selection = Selection.parse(resolved.toString());
        if (selection != null) session.buttons.clear();
        return selection;
    }

    static boolean messageValid(String value) {
        return value != null && !value.isBlank() && value.length() <= 256 && value.chars().noneMatch(Character::isISOControl);
    }

    private static boolean passwordValid(String value) {
        try {
            GroupPasswords.validate(value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static final Pattern PAGE = Pattern.compile("[1-9][0-9]{0,5}");
    private static final Pattern SLIDER = Pattern.compile("([1-9][0-9]?)(?:[.]0+)?");

    static boolean pageNumber(String value) {
        return PAGE.matcher(value).matches();
    }

    // Minecraft may send a whole slider value as a decimal. Zero is reserved for the reset button.
    static int slider(String value, int max) {
        var match = SLIDER.matcher(value);
        if (!match.matches()) return 0;
        int number = Integer.parseInt(match.group(1));
        return number <= max ? number : 0;
    }

    private static boolean valid(String key, String value) {
        return switch (key) {
            case "name" -> value.length() <= 32 && value.matches("[a-zA-Z0-9_.-]+");
            case "timeout", "threshold" -> slider(value, key.equals("timeout") ? 60 : 50) > 0;
            case "period" -> List.of("all", "-today", "-week", "-month").contains(value);
            case "access" -> List.of("public", "invite-only", "password").contains(value);
            default -> false;
        };
    }
}
