package dev.tkkr.moonbase.minecraft.mixin;

import net.minecraft.world.entity.decoration.ArmorStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ArmorStand.class)
public interface SeatMarker {
    @Invoker("setMarker") void moonbase$marker(boolean marker);
}
