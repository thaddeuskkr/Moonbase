package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.UtilityCommands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.feline.Cat;

import java.util.List;

/** Uses vanilla cat tracking and block collision shapes, but never saves a projectile as a pet. */
final class CannonKitten extends Cat {
    @SuppressWarnings("unchecked") // The vanilla cat type moved from EntityType to EntityTypes in 26.2.
    private CannonKitten(ServerLevel level) {
        super((EntityType<Cat>) BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("cat")), level);
        level.registryAccess().lookupOrThrow(Registries.CAT_VARIANT).getRandom(getRandom())
                .ifPresent(variant -> setComponent(DataComponents.CAT_VARIANT, variant));
        setTame(true, false);
        setBaby(true);
    }

    static boolean launch(ServerPlayer player) {
        var kitten = new CannonKitten(player.level());
        kitten.snapTo(player.getEyePosition());
        kitten.setDeltaMovement(player.getLookAngle().scale(UtilityCommands.KITTEN_SPEED));
        return player.level().addFreshEntity(kitten);
    }

    @Override
    public void tick() {
        // Clip the flight against solid blocks without invoking stepOn or fallOn (e.g. turtle eggs).
        var motion = collideBoundingBox(this, getDeltaMovement(), getBoundingBox(), level(), List.of());
        setPos(position().add(motion));
        setDeltaMovement(motion.multiply(0.91, 0.98, 0.91));
        applyGravity();
        if (tickCount >= UtilityCommands.KITTEN_FLIGHT_TICKS && level() instanceof ServerLevel level) {
            discard();
            level.sendParticles(ParticleTypes.EXPLOSION, getX(), getY(), getZ(), 1, 0, 0, 0, 0);
            level.playSound(null, getX(), getY(), getZ(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1f, 1f);
        }
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
    @Override public boolean canInteractWithLevel() { return false; }
    @Override public boolean isIgnoringBlockTriggers() { return true; }
    @Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) { return false; }
}
