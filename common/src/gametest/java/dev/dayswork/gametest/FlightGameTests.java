package dev.dayswork.gametest;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import dev.dayswork.ai.path.WorkerFlight;
import dev.dayswork.inventory.WorkerInventory;
import dev.dayswork.inventory.WorkerInventoryManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Workers that can fly fly to their jobs (see WorkerFlight): a far one, or one there's no walking
 * to, under open sky. Near ones, and ones under a roof, they walk to.
 */
public class FlightGameTests {
    private static final String PIDGEY = "pidgey level=20"; // Normal/Flying: Transporting, flies
    private static final BlockPos START = new BlockPos(1, 1, 1);
    private static final String WHEAT_CARRIED = "wheat carried";
    // How high up (in blocks) a slant is measured at: a flight goes this high straight up or down, or across too
    private static final double SLANT_UP = 2;

    private static int carried(PokemonEntity worker, Item item) {
        WorkerInventory inventory = WorkerInventoryManager.getOrCreate(worker.getPokemon());
        int count = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (inventory.getItem(i).is(item)) {
                count += inventory.getItem(i).getCount();
            }
        }
        return count;
    }

    /** Whether the worker was ever flying, and the highest it got above the floor, kept each tick. */
    private static double[] watchFlight(GameTestHelper helper, PokemonEntity worker) {
        double[] flight = {0, 0}; // {ever flying (1), highest above the floor}
        double floor = helper.absolutePos(START).getY();
        helper.onEachTick(() -> {
            if (worker.isFlying()) {
                flight[0] = 1;
            }
            flight[1] = Math.max(flight[1], worker.getY() - floor);
        });
        return flight;
    }

    @GameTest(template = Templates.ARENA, batch = "flight_far", timeoutTicks = 800)
    public void aWorkerThatFliesFliesToAFarJob(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double[] flight = watchFlight(helper, pidgey);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(flight[0] == 1 && flight[1] >= 2, "it flew there (highest " + flight[1] + ")");
            helper.assertTrue(!pidgey.isFlying(), "it's landed");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_slant", timeoutTicks = 800)
    public void aWorkerTakesOffAndLandsAtASlant(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        double startX = pidgey.getX();
        double startZ = pidgey.getZ();
        // How far across it had gone when it first got 2 up; where it was when it last was 2 up, and where it landed
        double[] slant = {-1, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        helper.onEachTick(() -> {
            if (pidgey.getY() - floor >= SLANT_UP) {
                if (slant[0] < 0) {
                    slant[0] = Math.hypot(pidgey.getX() - startX, pidgey.getZ() - startZ);
                }
                slant[1] = pidgey.getX();
                slant[2] = pidgey.getZ();
            } else if (slant[0] >= 0 && Double.isNaN(slant[3]) && !pidgey.isFlying()) {
                slant[3] = pidgey.getX();
                slant[4] = pidgey.getZ();
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(slant[0] >= 1, "it took off straight up (" + slant[0] + " across at 2 up)");
            double landing = Math.hypot(slant[3] - slant[1], slant[4] - slant[2]);
            helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 2 up)");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_beside", timeoutTicks = 800)
    public void aWorkerLandsAtASlantBesideSomethingTallOffItsWay(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // Pillars either side of its tile, off the way it comes in on (from the corner, across)
        for (int y = 1; y <= 3; y++) {
            helper.setBlock(new BlockPos(13, y, 15), Blocks.STONE);
            helper.setBlock(new BlockPos(15, y, 13), Blocks.STONE);
        }
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        // Where it was when it last was 2 up, and where it landed
        double[] slant = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        helper.onEachTick(() -> {
            if (pidgey.getY() - floor >= SLANT_UP) {
                slant[0] = pidgey.getX();
                slant[1] = pidgey.getZ();
            } else if (!Double.isNaN(slant[0]) && Double.isNaN(slant[2]) && !pidgey.isFlying()) {
                slant[2] = pidgey.getX();
                slant[3] = pidgey.getZ();
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(!Double.isNaN(slant[2]), "landed");
            double landing = Math.hypot(slant[2] - slant[0], slant[3] - slant[1]);
            helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 2 up)");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_retarget", timeoutTicks = 800)
    public void aWorkerWhoseTileMovesNearItMidFlightFliesOnDownToIt(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        ItemEntity wheat = Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        double floor = helper.absolutePos(START).getY();
        // Where it was when it last was 2 up, and where it landed
        double[] slant = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        boolean[] moved = {false};

        helper.onEachTick(() -> {
            if (!moved[0]) {
                return;
            }
            if (pidgey.getY() - floor >= SLANT_UP) {
                slant[0] = pidgey.getX();
                slant[1] = pidgey.getZ();
            } else if (Double.isNaN(slant[2]) && !pidgey.isFlying()) {
                slant[2] = pidgey.getX();
                slant[3] = pidgey.getZ();
            }
        });
        helper.startSequence()
                .thenWaitUntil(() ->
                        helper.assertTrue(WorkerFlight.isFlying(pidgey) && pidgey.getY() - floor >= 3, "cruising"))
                // The wheat's now a few blocks on from under it: near enough to walk to, from the ground
                .thenExecute(() -> {
                    int x = Math.min(14, pidgey.getBlockX() - origin.getX() + 3);
                    int z = Math.min(14, pidgey.getBlockZ() - origin.getZ() + 3);
                    BlockPos to = helper.absolutePos(new BlockPos(x, 1, z));
                    wheat.setPos(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
                    moved[0] = true;
                })
                .thenWaitUntil(() -> {
                    helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
                    helper.assertTrue(!Double.isNaN(slant[2]), "landed");
                })
                .thenExecute(() -> {
                    double landing = Math.hypot(slant[2] - slant[0], slant[3] - slant[1]);
                    helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 2 up)");
                })
                .thenSucceed();
    }

    @GameTest(template = Templates.EMPTY, batch = "flight_up", timeoutTicks = 600)
    public void aWorkerThatFliesFliesUpToAJobItCantWalkTo(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        // Wheat on top of a pillar, near: no walking up there, so it flies
        for (int y = 1; y <= 3; y++) {
            helper.setBlock(new BlockPos(4, y, 4), Blocks.STONE);
        }
        Scenes.dropToPickUp(helper, new BlockPos(4, 4, 4), new ItemStack(Items.WHEAT, 4));

        helper.succeedWhen(() -> helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED));
    }

    @GameTest(template = Templates.ARENA, batch = "flight_treetop", timeoutTicks = 600)
    public void aWorkerThatFliesFliesUpOntoATreetop(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // A tree's top is higher than Cobblemon flies it over the grass with room to spare: it goes
        // across as high as it gets, still over the leaves, and comes down onto them
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        for (int y = 1; y <= 6; y++) {
            int spread = y >= 4 ? (y == 6 ? 1 : 2) : 0;
            for (int x = -spread; x <= spread; x++) {
                for (int z = -spread; z <= spread; z++) {
                    boolean trunk = x == 0 && z == 0 && y <= 5;
                    helper.setBlock(new BlockPos(8 + x, y, 8 + z), trunk ? Blocks.OAK_LOG.defaultBlockState() : leaves);
                }
            }
        }
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, new BlockPos(3, 1, 8));
        Scenes.dropToPickUp(helper, new BlockPos(8, 7, 8), new ItemStack(Items.WHEAT, 4));

        helper.succeedWhen(() -> helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED));
    }

    @GameTest(template = Templates.EMPTY, batch = "flight_near", timeoutTicks = 400)
    public void aWorkerThatFliesWalksToANearJob(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(5, 1, 4), new ItemStack(Items.WHEAT, 4));
        double[] flight = watchFlight(helper, pidgey);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(flight[0] == 0, "it flew a few blocks");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_roof", timeoutTicks = 800)
    public void aWorkerThatFliesWalksUnderARoof(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // A roof over the whole way: it can't go up, so it walks
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.GLASS);
            }
        }
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double[] flight = watchFlight(helper, pidgey);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(flight[0] == 0, "it flew under the roof");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_job_gone", timeoutTicks = 600)
    public void aFlyingWorkerWhoseJobGoesComesDownUnhurt(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // A wall 12 high on its way, so it climbs well past what it can fall without getting hurt
        for (int y = 1; y <= 12; y++) {
            for (int x = 0; x <= 10; x++) {
                helper.setBlock(new BlockPos(x, y, 8), Blocks.STONE);
            }
        }
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        ItemEntity wheat = Scenes.dropToPickUp(helper, new BlockPos(4, 1, 14), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        float[] health = new float[1];

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(pidgey.isFlying() && pidgey.getY() - floor > 10, "flying high"))
                // Its job goes while it's up there (someone else picked the wheat up)
                .thenExecute(() -> {
                    health[0] = pidgey.getHealth();
                    wheat.discard();
                })
                .thenWaitUntil(() -> helper.assertTrue(pidgey.onGround() && !pidgey.isFlying(), "back on the ground"))
                .thenExecute(() -> helper.assertTrue(
                        pidgey.getHealth() >= health[0],
                        "it came down hurt: health " + pidgey.getHealth() + ", from " + health[0]))
                .thenSucceed();
    }
}
