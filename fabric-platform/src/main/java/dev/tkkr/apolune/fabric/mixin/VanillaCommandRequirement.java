package dev.tkkr.apolune.fabric.mixin;

import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.Predicate;

@Mixin(value = CommandNode.class, remap = false)
public interface VanillaCommandRequirement {
    @Mutable
    @Accessor("requirement")
    void apolune$requirement(Predicate<CommandSourceStack> requirement);
}
