package dev.tkkr.moonbase.velocity.service;

import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.utility.ClickArguments;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.config.ResponseMessages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Renders administrator-controlled feedback while keeping dynamic values literal. */
public final class ResponseService {
    private record State(Component prefix, ResponseMessages messages) {
    }

    /** A literal placeholder whose value can also fill a quoted {@code <click>} argument. */
    private record Text(String name, String value, TagResolver delegate) implements TagResolver {
        @Override
        public Tag resolve(String name, ArgumentQueue arguments, Context context) throws ParsingException {
            return delegate.resolve(name, arguments, context);
        }

        @Override
        public boolean has(String name) {
            return delegate.has(name);
        }
    }

    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private volatile State state;

    public ResponseService(String responsePrefix, ResponseMessages messages) {
        reconfigure(responsePrefix, messages);
    }

    public void reconfigure(String responsePrefix, ResponseMessages messages) {
        Objects.requireNonNull(responsePrefix, "responsePrefix");
        state = new State(miniMessage.deserialize(responsePrefix),
                Objects.requireNonNull(messages, "messages"));
    }

    public Component deliveryFailure(Throwable error, ResponseKey fallback) {
        return message(switch (AsyncFailures.unwrap(error)) {
            case ItemLinkService.ItemLinkException ignored -> ResponseKey.FEEDBACK_ITEM_LINK_FAILED;
            case CoordinateService.CoordinateException ignored -> ResponseKey.FEEDBACK_COORDINATE_FAILED;
            default -> fallback;
        });
    }

    public Component message(ResponseKey key, TagResolver... placeholders) {
        State current = state;
        return current.prefix().append(render(current, key, placeholders));
    }

    public Dashboard.Output dashboard(java.util.function.Consumer<Component> send) {
        return (key, fallback, values) -> {
            State current = state;
            String template = Dashboard.template(key, current.messages().templates().get("backend." + key), fallback, values);
            Component rendered = deserialize(template, values.entrySet().stream()
                    .map(entry -> text(entry.getKey(), entry.getValue())).toArray(TagResolver[]::new));
            send.accept(Dashboard.continuation(key) ? rendered : current.prefix().append(rendered));
        };
    }

    public Component backend(String key, String fallback, TagResolver... placeholders) {
        State current = state;
        String template = current.messages().templates().getOrDefault("backend." + key, fallback);
        return current.prefix().append(deserialize(template, placeholders));
    }

    public Component content(ResponseKey key, TagResolver... placeholders) {
        return render(state, key, placeholders);
    }

    public Component denial(DenialReason reason) {
        return message(switch (reason) {
            case NOT_READY -> ResponseKey.DENIAL_NOT_READY;
            case UNKNOWN_CHANNEL -> ResponseKey.DENIAL_UNKNOWN_CHANNEL;
            case NO_PERMISSION -> ResponseKey.DENIAL_NO_PERMISSION;
            case MUTED -> ResponseKey.DENIAL_MUTED;
            case LINKS_NOT_ALLOWED -> ResponseKey.DENIAL_LINKS_NOT_ALLOWED;
            case RATE_LIMITED -> ResponseKey.DENIAL_RATE_LIMITED;
            case CHAT_BACKLOG_FULL -> ResponseKey.DENIAL_BACKLOG_FULL;
            case MESSAGE_EXPIRED -> ResponseKey.DENIAL_MESSAGE_EXPIRED;
            case INVALID_MESSAGE -> ResponseKey.DENIAL_INVALID_MESSAGE;
            case DIRECT_MESSAGES_DISABLED -> ResponseKey.DENIAL_DIRECT_DISABLED;
            case IGNORED -> ResponseKey.DENIAL_IGNORED;
            case NOT_IN_GROUP -> ResponseKey.DENIAL_NOT_IN_GROUP;
            case STORAGE_UNAVAILABLE -> ResponseKey.DENIAL_STORAGE_UNAVAILABLE;
            case INTERNAL_ERROR -> ResponseKey.DENIAL_INTERNAL_ERROR;
        });
    }

    public static TagResolver text(String name, Object value) {
        String text = String.valueOf(value);
        return new Text(name, text, Placeholder.unparsed(name, text));
    }

    public static TagResolver component(String name, Component value) {
        return Placeholder.component(name, value);
    }

    private Component render(State current, ResponseKey key, TagResolver... placeholders) {
        return deserialize(current.messages().template(key), placeholders);
    }

    private Component deserialize(String template, TagResolver... placeholders) {
        Map<String, String> values = new HashMap<>();
        for (TagResolver placeholder : placeholders) {
            if (placeholder instanceof Text text) {
                values.put(text.name(), text.value());
            }
        }
        return miniMessage.deserialize(ClickArguments.inline(template, values), placeholders);
    }
}
