package dev.dayswork.gametest;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import dev.dayswork.ai.path.WorkerFlight;
import dev.dayswork.inventory.WorkerInventory;
import dev.dayswork.inventory.WorkerInventoryManager;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LanternBlock;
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
    private static final String WHEAT_IN_CHEST = "wheat in the chest";
    // How high up (in blocks) a slant is measured at: a flight goes this high straight up or down, or across too
    private static final double SLANT_UP = 1.5;
    // How high up (in blocks) a flight across flat ground is well up: it levels off just short of 2
    private static final double CRUISING = 1.7;
    // How high up (in blocks) at most a flight that comes in at a slant is a block across from where it lands
    private static final double LOW_IN = 0.6;

    private static final double BLOCK_OUT = 1;
    // How high up (in blocks) the lamp posts' lanterns hang: lower than their tops, higher than a flight over open
    // ground
    private static final double LAMP_POST = 3;
    // How high up (in blocks) is up on the tree, and how long (ticks) it may sit there with what it picked up
    private static final double PERCHED_UP = 4;
    private static final int PERCHED_TICKS = 40;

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
            helper.assertTrue(flight[0] == 1 && flight[1] >= CRUISING, "it flew there (highest " + flight[1] + ")");
            helper.assertTrue(!pidgey.isFlying(), "it's landed");
        });
    }

    /** A lamp post: a post five blocks up, an arm out from the top of it ({@code armX} blocks east), a lantern hung from that. */
    private static void lampPost(GameTestHelper helper, int x, int z, int armX) {
        helper.setBlock(new BlockPos(x, 1, z), Blocks.STRIPPED_SPRUCE_LOG);
        helper.setBlock(new BlockPos(x, 2, z), Blocks.STRIPPED_SPRUCE_LOG);
        for (int y = 3; y <= 5; y++) {
            helper.setBlock(new BlockPos(x, y, z), Blocks.OAK_FENCE);
        }
        helper.setBlock(new BlockPos(x + armX, 5, z), Blocks.OAK_FENCE);
        helper.setBlock(
                new BlockPos(x + armX, 4, z), Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
        helper.setBlock(new BlockPos(x, 6, z), Blocks.OAK_TRAPDOOR);
        helper.setBlock(new BlockPos(x + armX, 6, z), Blocks.OAK_TRAPDOOR);
    }

    @GameTest(template = Templates.ARENA, batch = "flight_lamp_posts", timeoutTicks = 800)
    public void aWorkerThatFliesGoesRoundLampPostsNotOverThem(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // Two on its way, straight from where it is to the wheat
        lampPost(helper, 5, 5, 1);
        lampPost(helper, 10, 10, -1);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double[] flight = watchFlight(helper, pidgey);
        boolean[] flewInto = {false};
        helper.onEachTick(() -> flewInto[0] |= WorkerFlight.isFlying(pidgey) && pidgey.horizontalCollision);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(flight[0] == 1 && flight[1] >= CRUISING, "it flew there (highest " + flight[1] + ")");
            helper.assertTrue(flight[1] < LAMP_POST, "it flew over the lamp posts (highest " + flight[1] + ")");
            helper.assertTrue(!flewInto[0], "it flew into something");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_beside_lamp_post", timeoutTicks = 800)
    public void aWorkerRightBesideALampPostFliesOffNotUpOverIt(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // The wheat right beside the post: it picks it up from there, and flies back with it
        lampPost(helper, 5, 11, 1);
        BlockPos chest = new BlockPos(1, 1, 4);
        helper.setBlock(chest, Blocks.CHEST);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(5, 1, 12), new ItemStack(Items.WHEAT, 4));
        double[] flight = watchFlight(helper, pidgey);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST);
            helper.assertTrue(flight[0] == 1, "it flew");
            helper.assertTrue(flight[1] < LAMP_POST, "it flew up over the lamp post (highest " + flight[1] + ")");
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
        // How far across it had gone when it first got 1.5 up; where it was when it last was 1.5 up, and where it
        // landed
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
            helper.assertTrue(slant[0] >= 1, "it took off straight up (" + slant[0] + " across at 1.5 up)");
            double landing = Math.hypot(slant[3] - slant[1], slant[4] - slant[2]);
            helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 1.5 up)");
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
        // Where it was when it last was 1.5 up, and where it landed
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
            helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 1.5 up)");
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
        // Where it was when it last was 1.5 up, and where it landed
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
                .thenWaitUntil(() -> helper.assertTrue(
                        WorkerFlight.isFlying(pidgey) && pidgey.getY() - floor >= CRUISING, "cruising"))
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
                    helper.assertTrue(landing >= 1, "it came straight down (" + landing + " across from 1.5 up)");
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
        // A roof over the whole way, and walls round it: it can't go up, or out from under it, so it walks
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                helper.setBlock(new BlockPos(x, 4, z), Blocks.GLASS);
                if (x == 0 || x == 15 || z == 0 || z == 15) {
                    for (int y = 1; y <= 3; y++) {
                        helper.setBlock(new BlockPos(x, y, z), Blocks.GLASS);
                    }
                }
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
        // A wall 12 high on its way, and round the arena so there's no end of it to go round: it
        // climbs well past what it can fall without getting hurt
        for (int y = 1; y <= 12; y++) {
            for (int i = 0; i <= 15; i++) {
                helper.setBlock(new BlockPos(i, y, 8), Blocks.STONE);
                helper.setBlock(new BlockPos(i, y, 0), Blocks.STONE);
                helper.setBlock(new BlockPos(i, y, 15), Blocks.STONE);
                helper.setBlock(new BlockPos(0, y, i), Blocks.STONE);
                helper.setBlock(new BlockPos(15, y, i), Blocks.STONE);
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

    private static int inChest(GameTestHelper helper, BlockPos chest, Item item) {
        var container = (net.minecraft.world.Container) helper.getBlockEntity(chest);
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (container.getItem(slot).is(item)) {
                count += container.getItem(slot).getCount();
            }
        }
        return count;
    }

    @GameTest(template = Templates.ARENA, batch = "flight_touchdown", timeoutTicks = 800)
    public void aFlyingWorkerTouchesDownWhereItLands(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        BlockPos chest = new BlockPos(2, 1, 4);
        helper.setBlock(chest, Blocks.CHEST);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 14), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        // Whether it was flying a tick ago, how many times it's stopped, and the highest up it was when it did
        double[] landings = {0, 0, 0};
        helper.onEachTick(() -> {
            if (landings[0] == 1 && !pidgey.isFlying()) {
                landings[1]++;
                landings[2] = Math.max(landings[2], pidgey.getY() - floor);
            }
            landings[0] = pidgey.isFlying() ? 1 : 0;
        });

        // Out to the wheat, picked up from the air, and back to the chest: down onto its tile there
        helper.succeedWhen(() -> {
            helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST);
            helper.assertTrue(landings[1] >= 1, "it landed");
            helper.assertTrue(landings[2] <= 0.1, "it stopped flying " + landings[2] + " up, and dropped");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_fence", timeoutTicks = 800)
    public void aWorkerComesInBesideAFenceNotDownBehindIt(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        // A fence across its way, just before the chest: straight in, it's over the fence until it's
        // all but over its tile
        for (int z = 6; z <= 15; z++) {
            helper.setBlock(new BlockPos(11, 1, z), Blocks.OAK_FENCE);
        }
        BlockPos chest = new BlockPos(13, 1, 12);
        helper.setBlock(chest, Blocks.CHEST);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(3, 1, 3), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        // Where it's been on its flight, a tick at a time (x, how high up, z)
        List<double[]> flown = new ArrayList<>();
        helper.onEachTick(() -> {
            if (pidgey.isFlying()) {
                flown.add(new double[] {pidgey.getX(), pidgey.getY() - floor, pidgey.getZ()});
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST);
            // How high it was a block across from where it landed: down behind the fence, well up
            double highest = 0;
            for (double[] at : flown) {
                if (Math.hypot(at[0] - pidgey.getX(), at[2] - pidgey.getZ()) <= BLOCK_OUT) {
                    highest = Math.max(highest, at[1]);
                }
            }
            helper.assertTrue(highest <= LOW_IN, "it came down behind the fence (" + highest + " up a block out)");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_chain", timeoutTicks = 800)
    public void aWorkerPickingUpFromTheAirFliesOnToTheNext(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(14, 1, 8), new ItemStack(Items.WHEAT, 4));
        Scenes.dropToPickUp(helper, new BlockPos(12, 1, 13), new ItemStack(Items.WHEAT, 4));
        boolean[] landedBetween = {false};
        helper.onEachTick(() -> {
            if (carried(pidgey, Items.WHEAT) == 4 && pidgey.onGround()) {
                landedBetween[0] = true;
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 8, WHEAT_CARRIED);
            helper.assertTrue(!landedBetween[0], "it came down between the two");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_down", timeoutTicks = 600)
    public void aWorkerFliesDownFromAPerchAtASlant(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        for (int y = 1; y <= 4; y++) {
            helper.setBlock(new BlockPos(4, y, 4), Blocks.STONE);
        }
        // Up on a pillar, wheat on the ground a few blocks off: no walk down, and near enough to walk
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, new BlockPos(4, 5, 4));
        Scenes.dropToPickUp(helper, new BlockPos(10, 1, 4), new ItemStack(Items.WHEAT, 4));
        double startX = pidgey.getX();
        double startY = pidgey.getY();
        double startZ = pidgey.getZ();
        // How far across it had gone when it first was 1.5 down
        double[] across = {-1};
        helper.onEachTick(() -> {
            if (across[0] < 0 && pidgey.getY() <= startY - SLANT_UP) {
                across[0] = Math.hypot(pidgey.getX() - startX, pidgey.getZ() - startZ);
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(carried(pidgey, Items.WHEAT), 4, WHEAT_CARRIED);
            helper.assertTrue(
                    across[0] >= 1, "it came straight down off its perch (" + across[0] + " across at 1.5 down)");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_wall", timeoutTicks = 400)
    public void aWorkerDeliversBackOverAWallFromAPickupInTheAir(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        for (int y = 1; y <= 6; y++) {
            for (int x = 0; x <= 15; x++) {
                helper.setBlock(new BlockPos(x, y, 8), Blocks.STONE);
            }
        }
        BlockPos chest = new BlockPos(2, 1, 4);
        helper.setBlock(chest, Blocks.CHEST);
        Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(8, 1, 14), new ItemStack(Items.WHEAT, 4));

        // Still up when it has the wheat, it's given the chest as one it flies to: asked of its own
        // navigation from up there, the chest was out of reach behind the wall, and it waited
        // minutes to try again
        helper.succeedWhen(() -> helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST));
    }

    /** A fenced field, and by it a hut open to the south with a chest in it, facing out. */
    private static BlockPos fieldAndHut(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        for (int i = 2; i <= 11; i++) {
            helper.setBlock(new BlockPos(i, 1, 2), Blocks.OAK_FENCE);
            helper.setBlock(new BlockPos(i, 1, 11), Blocks.OAK_FENCE);
            helper.setBlock(new BlockPos(2, 1, i), Blocks.OAK_FENCE);
            helper.setBlock(new BlockPos(11, 1, i), Blocks.OAK_FENCE);
        }
        for (int x = 12; x <= 14; x++) {
            for (int z = 2; z <= 5; z++) {
                helper.setBlock(new BlockPos(x, 3, z), Blocks.OAK_PLANKS);
                if (x == 12 || x == 14 || z == 2) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.OAK_PLANKS);
                    helper.setBlock(new BlockPos(x, 2, z), Blocks.OAK_PLANKS);
                }
            }
        }
        BlockPos chest = new BlockPos(13, 1, 3);
        helper.setBlock(chest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH));
        return chest;
    }

    @GameTest(template = Templates.ARENA, batch = "flight_hut", timeoutTicks = 600)
    public void aWorkerUnderARoofWalksOutToFlyAndBackInToDeliver(GameTestHelper helper) {
        BlockPos chest = fieldAndHut(helper);
        // In the hut by the chest, wheat in the field: no walk between them (the fence), and no
        // flying from under the roof, or down to the chest's tile under it
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, new BlockPos(13, 1, 4));
        Scenes.dropToPickUp(helper, new BlockPos(6, 1, 6), new ItemStack(Items.WHEAT, 4));
        BlockPos hutFrom = helper.absolutePos(new BlockPos(12, 1, 2));
        BlockPos hutTo = helper.absolutePos(new BlockPos(14, 2, 5));
        boolean[] flew = new boolean[2]; // at all, and in the hut
        helper.onEachTick(() -> {
            if (pidgey.isFlying() && !pidgey.onGround()) {
                BlockPos at = pidgey.blockPosition();
                flew[0] = true;
                flew[1] |= at.getX() >= hutFrom.getX()
                        && at.getX() <= hutTo.getX()
                        && at.getZ() >= hutFrom.getZ()
                        && at.getZ() <= hutTo.getZ()
                        && at.getY() <= hutTo.getY();
            }
        });

        // It walks out to where there's sky over all of it, flies, comes down outside the hut and
        // walks in. Before, it had no way to the wheat (or, with it, to the chest), and stood there
        helper.succeedWhen(() -> {
            helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST);
            helper.assertTrue(flew[0], "it flew");
            helper.assertTrue(!flew[1], "it didn't fly in the hut");
        });
    }

    @GameTest(template = Templates.ARENA, batch = "flight_treetop_delivery", timeoutTicks = 600)
    public void aWorkerOnATreetopDeliversWhatItPickedUpThere(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.GRASS_BLOCK);
        Scenes.tree(helper, 9, 9, 5, Blocks.OAK_LOG, Scenes.placedLeaves(Blocks.OAK_LEAVES));
        BlockPos chest = new BlockPos(2, 1, 4);
        helper.setBlock(chest, Blocks.CHEST);
        PokemonEntity pidgey = Workers.sendOut(helper, PIDGEY, START);
        Scenes.dropToPickUp(helper, new BlockPos(9, 7, 9), new ItemStack(Items.WHEAT, 4));
        double floor = helper.absolutePos(START).getY();
        // How long it's sat up on the tree with the wheat
        int[] perched = new int[1];
        helper.onEachTick(() -> {
            if (pidgey.onGround() && pidgey.getY() - floor > PERCHED_UP && carried(pidgey, Items.WHEAT) > 0) {
                perched[0]++;
            }
        });

        // The chest is 6 below it up there: further than a walker looks for one, and it sat there
        // with the wheat until it happened to wander down
        helper.succeedWhen(() -> {
            helper.assertValueEqual(inChest(helper, chest, Items.WHEAT), 4, WHEAT_IN_CHEST);
            helper.assertTrue(
                    perched[0] <= PERCHED_TICKS, "it sat on the tree with the wheat " + perched[0] + " ticks");
        });
    }
}
