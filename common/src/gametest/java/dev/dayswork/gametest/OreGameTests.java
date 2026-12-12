package dev.dayswork.gametest;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import dev.dayswork.crystal.MiningTool;
import dev.dayswork.job.JobChecks;
import dev.dayswork.job.JobType;
import dev.dayswork.suitability.Suitability;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Mining ore in the world (see WildOre): only ore open to the air, only the ore block, as with the
 * pickaxe the miner's level stands for; Nether ores Nether work too.
 */
public class OreGameTests {
    private static final String DIGLETT = "diglett level=20"; // Mining 1 (a wooden pickaxe), no Unearthing
    private static final BlockPos START = new BlockPos(1, 1, 1);
    private static final BlockPos ORE = new BlockPos(5, 1, 5);

    private static boolean isWork(GameTestHelper helper, BlockPos rel) {
        return JobChecks.isJobStillThere(helper.getLevel(), JobType.MINE_ORE, helper.absolutePos(rel));
    }

    /** Stone on every side of {@code rel} but {@code open} (none if null), the floor under it included. */
    private static void encase(GameTestHelper helper, BlockPos rel, @Nullable Direction open) {
        for (Direction side : Direction.values()) {
            if (side != open) {
                helper.setBlock(rel.relative(side), Blocks.STONE);
            }
        }
    }

    @GameTest(template = Templates.EMPTY)
    public void buriedOreIsntWorkUntilASideIsOpen(GameTestHelper helper) {
        Scenes.floor(helper, Blocks.STONE);
        helper.setBlock(ORE, Blocks.IRON_ORE);
        encase(helper, ORE, null);
        helper.assertFalse(isWork(helper, ORE), "buried ore");
        helper.setBlock(ORE.north(), Blocks.AIR);
        helper.assertTrue(isWork(helper, ORE), "ore with a side open");
        helper.setBlock(ORE.north(), Blocks.STONE);
        helper.setBlock(ORE.above(), Blocks.CAVE_AIR);
        helper.assertTrue(isWork(helper, ORE), "ore open to a cave");
        // In view under a snow layer (or beside glow lichen, grass, a torch...), but not under water
        helper.setBlock(ORE.above(), Blocks.SNOW);
        helper.assertTrue(isWork(helper, ORE), "ore under a snow layer");
        helper.setBlock(ORE.above(), Blocks.WATER);
        helper.assertFalse(isWork(helper, ORE), "ore under water");
        // In view past something filling only part of the space beside it, as a player sees it; not
        // under something lying flat over all of it
        helper.setBlock(ORE.above(), Blocks.OAK_FENCE);
        helper.assertTrue(isWork(helper, ORE), "ore under a fence post");
        helper.setBlock(
                ORE.above(),
                Blocks.OAK_TRAPDOOR
                        .defaultBlockState()
                        .setValue(TrapDoorBlock.OPEN, true)
                        .setValue(TrapDoorBlock.FACING, Direction.WEST));
        helper.assertTrue(isWork(helper, ORE), "ore under an open trapdoor");
        helper.setBlock(ORE.above(), Blocks.OAK_TRAPDOOR);
        helper.assertFalse(isWork(helper, ORE), "ore under a shut trapdoor lying on it");
        helper.setBlock(ORE.above(), Blocks.WHITE_CARPET);
        helper.assertFalse(isWork(helper, ORE), "ore under a carpet");
        helper.setBlock(ORE.above(), Blocks.STONE);
        helper.setBlock(ORE, Blocks.STONE);
        helper.assertFalse(isWork(helper, ORE), "stone, open or not");
        helper.succeed();
    }

    @GameTest(template = Templates.EMPTY)
    public void aNetherOreIsNetherWorkToo(GameTestHelper helper) {
        BlockState air = Blocks.AIR.defaultBlockState();
        helper.assertValueEqual(
                JobChecks.skillsFor(JobType.MINE_ORE, Blocks.NETHER_QUARTZ_ORE.defaultBlockState(), air),
                EnumSet.of(Suitability.MINING, Suitability.NETHER),
                "nether quartz");
        helper.assertValueEqual(
                JobChecks.skillsFor(JobType.MINE_ORE, Blocks.ANCIENT_DEBRIS.defaultBlockState(), air),
                EnumSet.of(Suitability.MINING, Suitability.NETHER),
                "ancient debris");
        helper.assertValueEqual(
                JobChecks.skillsFor(JobType.MINE_ORE, Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(), air),
                EnumSet.of(Suitability.MINING),
                "deepslate iron");
        helper.succeed();
    }

    @GameTest(template = Templates.EMPTY, batch = "ore_miner_2", timeoutTicks = 900)
    public void aMinerMinesOreOpenToTheAirAndLeavesTheStone(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        // Iron in a wall of stone, open on the side facing the worker
        helper.setBlock(ORE, Blocks.IRON_ORE);
        encase(helper, ORE, Direction.WEST);
        Workers.sendOut(helper, "dugtrio level=30", START); // Mining 2 (a diamond pickaxe), and no Unearthing

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, ORE);
            helper.assertValueEqual(Scenes.itemsOnGround(helper, Items.RAW_IRON), 1, "raw iron");
            for (Direction side : Direction.values()) {
                if (side != Direction.WEST) {
                    helper.assertBlockPresent(Blocks.STONE, ORE.relative(side));
                }
            }
        });
    }

    @GameTest(template = Templates.EMPTY, batch = "ore_miner_1", timeoutTicks = 1200)
    public void aMinerDigsDownAVein(GameTestHelper helper) {
        Workers.isolate(helper);
        // Ground four blocks deep, with a vein of coal two blocks down from its top, the top one
        // open to the sky: once that's mined, the one under it is at the bottom of a hole a block
        // wide, with nowhere beside it to stand, so it's mined from on top of it
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                for (int y = 0; y < 4; y++) {
                    helper.setBlock(x, y, z, Blocks.STONE);
                }
            }
        }
        BlockPos top = new BlockPos(5, 3, 5);
        helper.setBlock(top, Blocks.COAL_ORE);
        helper.setBlock(top.below(), Blocks.COAL_ORE);
        Workers.sendOut(helper, DIGLETT, new BlockPos(1, 4, 1));

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, top);
            helper.assertBlockPresent(Blocks.AIR, top.below());
            helper.assertBlockPresent(Blocks.STONE, top.below(2));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                helper.assertBlockPresent(Blocks.STONE, top.relative(side));
                helper.assertBlockPresent(Blocks.STONE, top.below().relative(side));
            }
        });
    }

    @GameTest(template = Templates.EMPTY, batch = "ore_miner_2", timeoutTicks = 600)
    public void aMinerOnOreMinesItFromUnderItsFeet(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        // Coal in the floor, the miner sent out on top of it: there's room beside it, but it digs
        // it out from where it stands, and drops into the hole
        BlockPos coal = new BlockPos(5, 0, 5);
        helper.setBlock(coal, Blocks.COAL_ORE);
        PokemonEntity miner = Workers.sendOut(helper, DIGLETT, coal.above());

        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.AIR, coal);
            helper.assertTrue(
                    miner.blockPosition().equals(helper.absolutePos(coal)),
                    "the miner dropped into the hole, at " + helper.relativePos(miner.blockPosition()));
        });
    }

    @GameTest(template = Templates.EMPTY, batch = "ore_miner_1", timeoutTicks = 900)
    public void aSmallMinerLeavesOreOverItsHead(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        // Coal on a pillar of stone, a block over the ground, and coal at its feet
        BlockPos high = ORE.above();
        helper.setBlock(ORE, Blocks.STONE);
        helper.setBlock(high, Blocks.COAL_ORE);
        BlockPos low = ORE.west(3);
        helper.setBlock(low, Blocks.COAL_ORE);
        PokemonEntity diglett = Workers.sendOut(helper, DIGLETT, START);
        helper.assertTrue(diglett.getBbHeight() < 1, "Diglett is under a block tall");

        helper.runAfterDelay(700, () -> {
            helper.assertBlockPresent(Blocks.AIR, low);
            helper.assertBlockPresent(Blocks.COAL_ORE, high);
            helper.succeed();
        });
    }

    @GameTest(template = Templates.EMPTY)
    public void nothingUnbreakableIsMined(GameTestHelper helper) {
        BlockPos abs = helper.absolutePos(ORE);
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        helper.setBlock(ORE, Blocks.BEDROCK);
        helper.assertFalse(MiningTool.breakWith(helper.getLevel(), abs, null, pickaxe), "broke bedrock");
        helper.assertBlockPresent(Blocks.BEDROCK, ORE);
        helper.setBlock(ORE, Blocks.IRON_ORE);
        helper.assertTrue(MiningTool.breakWith(helper.getLevel(), abs, null, pickaxe), "iron ore");
        helper.assertBlockPresent(Blocks.AIR, ORE);
        helper.succeed();
    }

    @GameTest(template = Templates.EMPTY, batch = "ore_miner_1", timeoutTicks = 900)
    public void aLevelOneMinerTakesCoalAndLeavesIron(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        BlockPos coal = ORE;
        BlockPos iron = ORE.west(3);
        helper.setBlock(coal, Blocks.COAL_ORE);
        helper.setBlock(iron, Blocks.IRON_ORE);
        Workers.sendOut(helper, DIGLETT, START);

        helper.runAfterDelay(700, () -> {
            helper.assertBlockPresent(Blocks.AIR, coal);
            helper.assertValueEqual(Scenes.itemsOnGround(helper, Items.COAL), 1, "coal, as with a wooden pickaxe");
            helper.assertBlockPresent(Blocks.IRON_ORE, iron);
            helper.assertBlockPresent(Blocks.STONE, coal.below());
            helper.succeed();
        });
    }
}
