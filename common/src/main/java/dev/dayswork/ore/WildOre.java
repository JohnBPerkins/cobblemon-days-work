package dev.dayswork.ore;

import dev.dayswork.boulder.Boulders;
import dev.dayswork.crystal.MiningTool;
import dev.dayswork.job.JobBlockTags;
import dev.dayswork.suitability.Suitability;
import java.util.EnumSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Ore out in the world that a miner can see: a block of {@code #dayswork:ores} with a side open, in
 * a cave as on a cliff. Only the ore is mined, never the stone round it, and ore still
 * buried isn't work until something opens it up. A boulder's ore is the boulder's, mined from its
 * top down like the rest of it (see {@link Boulders}), never as wild ore.
 */
public final class WildOre {
    private WildOre() {}

    /** Whether this block is an ore a miner takes (see {@link JobBlockTags#ORES}). */
    public static boolean isOre(BlockState state) {
        return state.is(JobBlockTags.ORES);
    }

    /**
     * Whether the ore at {@code pos} is wild ore to mine now: an ore that can be broken, open to the
     * air, no boulder's.
     */
    public static boolean isMinable(Level level, BlockPos pos, BlockState state) {
        return isOre(state)
                && MiningTool.isBreakable(level, pos, state)
                && isExposed(level, pos)
                && !(level instanceof ServerLevel serverLevel
                        && Boulders.get(serverLevel).boulderAt(pos) != null);
    }

    /**
     * Whether any side of the block at {@code pos} is open ({@link #isOpenFace}): in view, as a player
     * sees it. Not under water or lava: a miner doesn't work under them.
     */
    public static boolean isExposed(Level level, BlockPos pos) {
        for (Direction side : Direction.values()) {
            if (isOpenFace(level, pos, side)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the {@code side} face of the ore at {@code ore} is open: what's beside it doesn't cover
     * all of it, so some of it is in view, as a player sees it. Air, or something walked through
     * (glow lichen, a torch, grass, a snow layer), or something that fills only part of the space
     * there: a fence, a wall, a slab beside it, an open trapdoor swung to one side. Not a whole
     * block, or a slab, a carpet or a trapdoor lying flat over it; and not water or lava.
     */
    public static boolean isOpenFace(Level level, BlockPos ore, Direction side) {
        BlockPos pos = ore.relative(side);
        BlockState there = level.getBlockState(pos);
        return there.getFluidState().isEmpty()
                && !Block.isFaceFull(there.getCollisionShape(level, pos), side.getOpposite());
    }

    /** Whether the space at {@code pos} is wholly open: nothing solid in it, and no water or lava. */
    public static boolean isOpen(Level level, BlockPos pos) {
        BlockState there = level.getBlockState(pos);
        return there.getFluidState().isEmpty()
                && there.getCollisionShape(level, pos).isEmpty();
    }

    /** The skills mining this ore takes: Mining, and Nether work too for a Nether ore. */
    public static Set<Suitability> skillsFor(BlockState state) {
        return state.is(JobBlockTags.NETHER_ORES)
                ? EnumSet.of(Suitability.MINING, Suitability.NETHER)
                : EnumSet.of(Suitability.MINING);
    }
}
