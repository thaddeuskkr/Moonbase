package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.SeatPosition;
import dev.tkkr.moonbase.utility.UtilitySettings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.function.DoubleBinaryOperator;

/** A non-living mount lets the client turn the rider's body independently of the seat. */
public final class Seat extends Display.TextDisplay {
    private final BlockPos support;
    private BlockState state;
    private final SeatPosition anchor;
    private final boolean clicked;
    private final java.util.UUID rider;

    private Seat(ServerPlayer player, BlockPos support, SeatPosition anchor, boolean clicked) {
        // The TEXT_DISPLAY constant moved from EntityType to EntityTypes in 26.2.
        super(BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("text_display")), player.level());
        setPos(support.getX() + anchor.x(), support.getY() + anchor.y(), support.getZ() + anchor.z());
        this.anchor = anchor;
        this.clicked = clicked;
        this.support = support;
        this.rider = player.getUUID();
        this.state = level().getBlockState(support);
        setInvisible(true);
        setNoGravity(true);
        setSilent(true);
    }

    public static boolean isFollowUp(ServerPlayer player, ServerboundUseItemOnPacket packet) {
        return player.getVehicle() instanceof Seat seat && seat.clicked
                && PlayerState.offhandUseOn(packet, seat.support)
                && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
    }

    static boolean sit(ServerPlayer player, BlockPos clicked, UtilitySettings settings) {
        if (!player.onGround() || player.isPassenger() || player.isSwimming() || player.isSleeping()
                || player.isSpectator() || !player.isAlive() || MinecraftVanish.concealed(player.getUUID())) return false;
        var level = player.level();
        var position = player.position();
        var support = BlockPos.containing(position.add(0, -0.01, 0));
        SeatPosition anchor;
        if (clicked != null) {
            if (player.isShiftKeyDown() || !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()
                    || position.distanceToSqr(Vec3.atCenterOf(clicked)) > 4) return false;
            anchor = clickedPosition(level, clicked, level.getBlockState(clicked), settings);
            if (anchor == null || MinecraftUtilities.combatBlocked(player)) return false;
            support = clicked;
        } else {
            // A single snow layer has no collision. A fence can support the player in the block above it.
            if (level.getBlockState(support.above()).is(Blocks.SNOW)) support = support.above();
            else if (level.getBlockState(support).getCollisionShape(level, support).isEmpty()
                    && level.getBlockState(support.below()).getCollisionShape(level, support.below()).max(Direction.Axis.Y) > 1) {
                support = support.below();
            }
            var state = level.getBlockState(support);
            if (unsafe(state, position.y - support.getY() < 1)) return false;
            anchor = SeatPosition.atFeet(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),
                    state.getBlock() instanceof StairBlock, position.x - support.getX(), position.y - support.getY(),
                    position.z - support.getZ(), heights(state.getCollisionShape(level, support), player.getBbWidth() / 2),
                    state.getShape(level, support).max(Direction.Axis.Y));
            if (anchor == null) return false;
        }
        if (!headroom(level, support)) return false;
        for (ServerPlayer other : level.players()) {
            if (other.getVehicle() instanceof Seat seat && seat.support.equals(support)) return false;
        }
        var seat = new Seat(player, support, anchor, clicked != null);
        if (!level.addFreshEntity(seat)) return false;
        if (player.startRiding(seat, true, false)) return true;
        seat.discard();
        return false;
    }

    static SeatPosition clickedPosition(BlockGetter level, BlockPos clicked, BlockState state, UtilitySettings settings) {
        var block = state.getBlock();
        boolean stairs = block instanceof StairBlock;
        String id = BuiltInRegistries.BLOCK.getKey(block).toString();
        if (!settings.canSitOn(id, stairs, block instanceof SlabBlock) || unsafe(state, true)) return null;
        return SeatPosition.on(id, stairs, heights(state.getCollisionShape(level, clicked), 0),
                state.getShape(level, clicked).max(Direction.Axis.Y));
    }

    private static DoubleBinaryOperator heights(VoxelShape shape, double radius) {
        // VoxelShape cycles the other axes in Z, X order for a vertical query.
        if (radius == 0) return (x, z) -> shape.max(Direction.Axis.Y, z, x);
        var boxes = shape.toAabbs();
        return (x, z) -> {
            double height = 0;
            for (var box : boxes) {
                if (SeatPosition.overlaps(x, z, radius, box.minX, box.minZ, box.maxX, box.maxZ)) {
                    height = Math.max(height, box.maxY);
                }
            }
            return height;
        };
    }

    private static boolean unsafe(BlockState state, boolean requireDry) {
        if (state.is(Blocks.LAVA_CAULDRON) || requireDry && !state.getFluidState().isEmpty()) return true;
        if (state.getBlock() instanceof CampfireBlock) return state.getValue(CampfireBlock.LIT);
        return MinecraftUtilities.unsafe(state);
    }

    private boolean supported(ServerPlayer player) {
        if (getX() != support.getX() + anchor.x() || getY() != support.getY() + anchor.y()
                || getZ() != support.getZ() + anchor.z()) return false;
        var current = level().getBlockState(support);
        if (current == state) return true;
        if (current.getBlock() != state.getBlock() || unsafe(current, clicked || anchor.y() < 1)) return false;
        var shape = current.getCollisionShape(level(), support);
        if (!anchor.stillSupported(clicked, BuiltInRegistries.BLOCK.getKey(current.getBlock()).toString(),
                current.getBlock() instanceof StairBlock, heights(shape, clicked ? 0 : player.getBbWidth() / 2),
                current.getShape(level(), support).max(Direction.Axis.Y))) return false;
        state = current;
        return true;
    }

    private static boolean headroom(net.minecraft.world.level.Level level, BlockPos support) {
        for (int i = 1; i <= 2; i++) {
            var above = support.above(i);
            var state = level.getBlockState(above);
            if (!state.isAir() && (unsafe(state, true) || !state.getCollisionShape(level, above).isEmpty())) return false;
        }
        return true;
    }

    @Override public void tick() {
        if (!(getFirstPassenger() instanceof ServerPlayer player) || !player.isAlive()
                || !rider.equals(player.getUUID()) || MinecraftVanish.concealed(rider)
                || !supported(player) || !headroom(level(), support)) discard();
    }

    // Forced mounts such as /ride skip canAddPassenger.
    @Override protected boolean couldAcceptPassenger() { return !isVehicle(); }
    @Override public boolean startRiding(Entity vehicle, boolean force, boolean sendEvent) { return false; }
    // A dimension transfer would recreate the mount as an ordinary, persistent display.
    @Override public Entity teleport(TeleportTransition transition) { return null; }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean saveAsPassenger(net.minecraft.world.level.storage.ValueOutput output) { return false; }
    @Override public boolean canUsePortal(boolean allowPassengers) { return false; }
}
