package dev.dayswork.job.handler;

import dev.dayswork.animation.WorkAnimations;
import dev.dayswork.crystal.MiningTool;
import dev.dayswork.drops.TrackedDrops;
import dev.dayswork.ore.WildOre;
import dev.dayswork.suitability.Suitability;
import dev.dayswork.suitability.SuitabilityDetector;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Mining ore in the world open to the air (see {@link WildOre}): the ore block alone, broken as with
 * the pickaxe the miner's Mining level stands for (see {@link MiningTool}), so it drops what that
 * pickaxe gets from it, with Fortune from level 3. Ore a wooden pickaxe gets nothing from is never
 * handed to a level 1 miner (its job's minimum level, set by the scan).
 */
final class MineOreHandler implements JobHandler {

    private final List<Step> steps = List.of(Step.animated("mine", 20, WorkAnimations.MINE, Step.effect(this::work)));

    @Override
    public List<Step> steps() {
        return steps;
    }

    private void work(JobContext ctx) {
        Level level = ctx.level();
        BlockPos pos = ctx.pos();
        BlockState mined = level.getBlockState(pos);
        if (!WildOre.isMinable(level, pos, mined)) {
            return;
        }
        int miningLevel = SuitabilityDetector.getSuitabilityLevel(ctx.pokemon(), Suitability.MINING);
        ItemStack tool = MiningTool.forLevel(level.registryAccess(), miningLevel);
        // What it drops is the worker's, for transporters to pick up (see TrackedDrops)
        if (TrackedDrops.breaking(
                ctx.pokemon().getUuid(), pos, () -> MiningTool.breakWith(level, pos, ctx.entity(), tool))) {
            ctx.didWork(1, mined, 1);
        }
    }
}
