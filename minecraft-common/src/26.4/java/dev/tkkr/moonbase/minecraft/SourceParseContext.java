package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.arguments.ValidationWrapper;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.util.context.ContextKeySet;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.storage.loot.Validatable;

/** A vanilla parse context that remembers the command source it was created for. */
public record SourceParseContext(ParseContext context, CommandSourceStack source) implements ParseContext {
    @Override
    public PermissionSet permissions() {
        return context.permissions();
    }

    @Override
    public boolean allowsSelectors() {
        return context.allowsSelectors();
    }

    @Override
    public HolderGetter.Provider holderGetters() {
        return context.holderGetters();
    }

    @Override
    public FeatureFlagSet enabledFeatures() {
        return context.enabledFeatures();
    }

    @Override
    public <T extends Validatable> ValidationWrapper<T> getOrCreateValidationWrapper(Holder<T> holder,
                                                                                    ContextKeySet keys)
            throws CommandSyntaxException {
        return context.getOrCreateValidationWrapper(holder, keys);
    }
}
