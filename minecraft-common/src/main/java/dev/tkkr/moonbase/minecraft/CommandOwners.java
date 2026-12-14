package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * Finds the mods that own a command: the mod whose code runs it. Brigadier does not record who registered a command,
 * so this looks at the class of the first command implementation under the root node, following redirects, which for
 * an alias such as WorldEdit's {@code //br} is WorldEdit's own code. Vanilla commands belong to {@code minecraft}.
 */
final class CommandOwners {
    private static volatile CommandDispatcher<CommandSourceStack> tree;
    private static final Map<CommandNode<?>, Set<String>> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    private CommandOwners() {
    }

    /** Records the server's complete command tree, built after every mod has registered its commands. */
    static void tree(CommandDispatcher<CommandSourceStack> dispatcher) {
        tree = dispatcher;
        CACHE.clear();
    }

    static Set<String> of(String name, Function<Class<?>, Collection<String>> modsOf) {
        CommandDispatcher<CommandSourceStack> current = tree;
        CommandNode<CommandSourceStack> node = current == null ? null : current.getRoot().getChild(name);
        if (node == null) {
            return Set.of();
        }
        return CACHE.computeIfAbsent(node, ignored -> {
            Class<?> type = implementation(node, Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
            return type == null ? Set.of() : Set.copyOf(new HashSet<>(modsOf.apply(type)));
        });
    }

    private static Class<?> implementation(CommandNode<?> node, Set<CommandNode<?>> seen) {
        if (node == null || !seen.add(node)) {
            return null;
        }
        if (node.getCommand() != null) {
            return node.getCommand().getClass();
        }
        Class<?> redirected = implementation(node.getRedirect(), seen);
        if (redirected != null) {
            return redirected;
        }
        for (CommandNode<?> child : node.getChildren()) {
            Class<?> type = implementation(child, seen);
            if (type != null) {
                return type;
            }
        }
        return null;
    }
}
