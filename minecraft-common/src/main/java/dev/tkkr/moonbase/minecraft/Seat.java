package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.minecraft.mixin.SeatMarker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;

final class Seat extends ArmorStand {
    private final BlockPos support;
    private final BlockState state;
    private final java.util.UUID rider;

    private Seat(ServerPlayer player, Vec3 position, BlockPos support) {
        super(player.level(), position.x, position.y - 0.2, position.z);
        this.support = support;
        this.rider = player.getUUID();
        this.state = level().getBlockState(support);
        ((SeatMarker) (Object) this).moonbase$marker(true);
        setInvisible(true);
        setNoGravity(true);
        setSilent(true);
    }

    static boolean sit(ServerPlayer player, BlockPos clicked) {
        if (!player.onGround() || player.isPassenger() || player.isSwimming() || player.isSleeping()
                || player.isSpectator() || !player.isAlive() || MinecraftVanish.concealed(player.getUUID())) return false;
        var level = player.level();
        var position = player.position();
        var support = BlockPos.containing(position.add(0, -0.01, 0));
        if (clicked != null) {
            if (player.isShiftKeyDown() || !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()
                    || position.distanceToSqr(Vec3.atCenterOf(clicked)) > 4) return false;
            var shape = level.getBlockState(clicked);
            if (!(shape.getBlock() instanceof SlabBlock && shape.getValue(SlabBlock.TYPE) == SlabType.BOTTOM
                    || shape.getBlock() instanceof StairBlock && shape.getValue(StairBlock.HALF) == Half.BOTTOM)
                    || !shape.getFluidState().isEmpty()) return false;
            if (MinecraftUtilities.combatBlocked(player)) return false;
            position = Vec3.atCenterOf(clicked);
            support = clicked;
        }
        if (level.getBlockState(support).getCollisionShape(level, support).isEmpty()) return false;
        if (!headroom(level, support)) return false;
        for (ServerPlayer other : level.players()) {
            if (other.getVehicle() instanceof Seat seat && seat.support.equals(support)) return false;
        }
        var seat = new Seat(player, position, support);
        if (!level.addFreshEntity(seat)) return false;
        if (player.startRiding(seat, true, false)) return true;
        seat.discard();
        return false;
    }

    private static boolean headroom(net.minecraft.world.level.Level level, BlockPos support) {
        for (int i = 1; i <= 2; i++) {
            var above = support.above(i);
            if (!level.getBlockState(above).getCollisionShape(level, above).isEmpty()) return false;
        }
        return true;
    }

    @Override public void tick() {
        if (!(getFirstPassenger() instanceof ServerPlayer player) || !player.isAlive()
                || !rider.equals(player.getUUID()) || MinecraftVanish.concealed(rider)
                || level().getBlockState(support) != state || !headroom(level(), support)) discard();
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean saveAsPassenger(net.minecraft.world.level.storage.ValueOutput output) { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
    @Override public boolean isIgnoringBlockTriggers() { return true; }
    @Override public boolean hurtServer(net.minecraft.server.level.ServerLevel level,
                                        net.minecraft.world.damagesource.DamageSource source, float amount) { return false; }
}
