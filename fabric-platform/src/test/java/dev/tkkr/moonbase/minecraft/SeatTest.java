package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.SeatPosition;
import dev.tkkr.moonbase.utility.UtilitySettings;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class SeatTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void allDefaultSeatsUseTheExposedSurface() {
        var level = EmptyBlockGetter.INSTANCE;
        var pos = BlockPos.ZERO;
        for (var block : BuiltInRegistries.BLOCK) {
            boolean stairs = block instanceof StairBlock;
            boolean slab = block instanceof SlabBlock;
            if (!stairs && !slab && !BuiltInRegistries.BLOCK.getKey(block).toString().endsWith("_carpet")) continue;
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var seat = Seat.clickedPosition(level, pos, state, UtilitySettings.DEFAULTS);
                var shape = state.getCollisionShape(level, pos);
                if (!state.getFluidState().isEmpty() || shape.isEmpty()) {
                    assertNull(seat, state::toString);
                } else if (stairs && state.getValue(StairBlock.HALF) == Half.BOTTOM) {
                    assertNotNull(seat, state::toString);
                    assertEquals(0.53125, seat.y(), state::toString);
                    assertEquals(0.5, shape.max(Direction.Axis.Y, seat.z(), seat.x()), state::toString);
                } else {
                    double surface = 1;
                    if (slab && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM) surface = 0.5;
                    if (!stairs && !slab) surface = 0.0625;
                    assertEquals(new SeatPosition(0.5, surface + 0.0625, 0.5), seat, state::toString);
                }
            }
        }
    }

    @Test
    void configuredSeatsStillRejectHazards() {
        var values = new Properties();
        values.setProperty("sit-blocks", "campfire,soul_campfire,lava_cauldron,magma_block,cactus");
        var settings = UtilitySettings.read(values);
        for (var block : List.of(Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.LAVA_CAULDRON,
                Blocks.MAGMA_BLOCK, Blocks.CACTUS)) {
            assertNull(Seat.clickedPosition(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, block.defaultBlockState(), settings));
        }
        var unlit = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false);
        assertNotNull(Seat.clickedPosition(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, unlit, settings));
    }

    @Test
    void customSeatsIncludeSingleSnowLayersAndSkipOpenTrapdoors() {
        var values = new Properties();
        values.setProperty("sit-blocks", "snow,oak_trapdoor");
        var settings = UtilitySettings.read(values);
        for (var state : Blocks.SNOW.getStateDefinition().getPossibleStates()) {
            var seat = Seat.clickedPosition(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, state, settings);
            assertEquals(new SeatPosition(0.5, state.getValue(SnowLayerBlock.LAYERS) / 8.0 + 0.0625, 0.5), seat);
        }
        var open = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true);
        assertNull(Seat.clickedPosition(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, open, settings));
    }
}
