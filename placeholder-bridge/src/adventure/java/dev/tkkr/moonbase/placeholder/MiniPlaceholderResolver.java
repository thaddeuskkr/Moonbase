package dev.tkkr.moonbase.placeholder;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

import java.lang.reflect.Method;
import java.util.Locale;

public final class MiniPlaceholderResolver {
    private static final MiniMessage MINI = MiniMessage.builder().tags(TagResolver.empty()).build();
    private final Method audienceGlobal;
    private final boolean needsAudience;

    public MiniPlaceholderResolver(ClassLoader pluginLoader) throws ReflectiveOperationException {
        Class<?> api = Class.forName("io.github.miniplaceholders.api.MiniPlaceholders", true, pluginLoader);
        Method factory;
        boolean legacy;
        try {
            factory = api.getMethod("audienceGlobalPlaceholders");
            legacy = false;
        } catch (NoSuchMethodException v2) {
            factory = api.getMethod("getAudienceGlobalPlaceholders", Audience.class);
            legacy = true;
        }
        this.audienceGlobal = factory;
        this.needsAudience = legacy;
    }

    public String resolve(PlaceholderToken token, Audience sender) {
        try {
            TagResolver tags = (TagResolver) (needsAudience
                    ? audienceGlobal.invoke(null, sender) : audienceGlobal.invoke(null));
            String name = token.name().toLowerCase(Locale.ROOT);
            if (!tags.has(name)) {
                return null;
            }
            // The token grammar excludes nested tags. Expose only the selected expansion tag.
            TagResolver selected = TagResolver.resolver(name,
                    (arguments, context) -> tags.resolve(name, arguments, context));
            Component resolved = MINI.deserialize(token.text(), sender, selected);
            return resolved.equals(Component.text(token.text()))
                    ? null : GsonComponentSerializer.gson().serialize(resolved);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }
}
