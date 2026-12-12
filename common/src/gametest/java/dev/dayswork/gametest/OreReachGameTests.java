package dev.dayswork.gametest;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import dev.dayswork.ai.WorkPositions;
import dev.dayswork.job.JobType;
import dev.dayswork.job.handler.JobHandlerRegistry;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Which ore miners of every size take, and from where (see WorkPositions.againstOre): ore is struck
 * with the body (Pound), so a miner takes ore its body touches from the open space beside it, from
 * half a block below its feet to the top of its head, and never strikes it from anywhere else.
 *
 * <p>The cast, by Cobblemon's hitboxes (height x width): Diglett 0.56 x 0.40, Machop 1.12 x 0.56,
 * Orthworm 0.50 x 1.30, Machamp 2.16 x 1.20, Hippowdon 1.90 x 2.20, Steelix 3.20 x 2.00, Copperajah
 * 4.20 x 3.50; and two nearly a block wide, Graveler 0.99 and Throh 0.975. All mine coal, whatever
 * their level.
 */
public class OreReachGameTests {
    private static final String DIGLETT = "diglett level=20";
    private static final String MACHOP = "machop level=20";
    private static final String ORTHWORM = "orthworm level=30";
    private static final String MACHAMP = "machamp level=40";
    private static final String HIPPOWDON = "hippowdon level=40";
    private static final String STEELIX = "steelix level=40";
    private static final String COPPERAJAH = "copperajah level=40";
    private static final String GRAVELER = "graveler level=40";
    private static final String THROH = "throh level=40";

    // Batches: each scenario's sizes run side by side
    private static final String FLOOR = "ore_reach_floor";
    private static final String WALL = "ore_reach_wall";
    private static final String HIGH = "ore_reach_high";
    private static final String VEIN = "ore_reach_vein";
    private static final String HOLE = "ore_reach_hole";
    private static final String TUNNEL = "ore_reach_tunnel";
    private static final String NETHER = "ore_reach_nether";
    private static final String WIDE = "ore_reach_wide";
    private static final String BARRIER = "ore_reach_barrier";

    private static final BlockPos START = new BlockPos(1, 1, 1);
    /** Where the ore is in most scenes, near the middle of the area. */
    private static final BlockPos ORE = new BlockPos(5, 0, 4);
    /** Coal in the open floor, for a miner to show it's working where it leaves some other ore. */
    private static final BlockPos CONTROL = new BlockPos(1, 0, 6);
    /** How long a miner gets, after mining the control, to have tried the ore it leaves. */
    private static final int TRIES_FOR = 300;

    // ---- Checks ----

    /**
     * Succeed once the coal at {@code ore} is mined, by a miner that struck it from against it (as
     * the moment it broke): never from out of reach, round a corner, or through a block.
     */
    private static void succeedWhenMinedFromAgainst(GameTestHelper helper, PokemonEntity miner, BlockPos ore) {
        Map<BlockPos, Boolean> struckFromAgainst = new HashMap<>();
        BlockPos abs = helper.absolutePos(ore);
        helper.onEachTick(() -> {
            if (!struckFromAgainst.containsKey(ore) && helper.getBlockState(ore).isAir()) {
                struckFromAgainst.put(
                        ore,
                        WorkPositions.inStance(
                                helper.getLevel(),
                                miner,
                                abs,
                                JobType.MINE_ORE,
                                JobHandlerRegistry.stanceFor(JobType.MINE_ORE, miner)));
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(struckFromAgainst.containsKey(ore), "the coal at " + ore + " isn't mined yet");
            helper.assertTrue(struckFromAgainst.get(ore), "the coal at " + ore + " was struck from out of reach");
        });
    }

    /** Succeed once the miner has mined the control coal and had time to try {@code ore}, still there. */
    private static void succeedWhenLeft(GameTestHelper helper, BlockPos ore) {
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.AIR, CONTROL))
                .thenIdle(TRIES_FOR)
                .thenExecute(() -> helper.assertBlockPresent(Blocks.COAL_ORE, ore))
                .thenSucceed();
    }

    // ---- Scenes ----

    /** Fill the box from {@code from} to {@code to}, both included, with stone. */
    private static void stone(GameTestHelper helper, BlockPos from, BlockPos to) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
            helper.setBlock(pos, Blocks.STONE);
        }
    }

    /** Coal in a flat stone floor, open on top only. */
    private static void floorScene(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        helper.setBlock(ORE, Blocks.COAL_ORE);
    }

    /**
     * A stone wall six high along the east side of the area, open to the west, with coal in its
     * face {@code up} blocks above the floor (1: at a miner's feet). The rest of the floor is open.
     */
    private static BlockPos wallScene(GameTestHelper helper, int up) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        stone(helper, new BlockPos(5, 1, 0), new BlockPos(7, 6, 7));
        BlockPos coal = new BlockPos(5, up, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        return coal;
    }

    /**
     * Ground three blocks deep with coal at the bottom of a hole a block wide and a block deep: there's
     * nowhere beside it to stand, only on top of it, in the hole.
     */
    private static BlockPos holeScene(GameTestHelper helper) {
        Workers.isolate(helper);
        stone(helper, new BlockPos(0, 0, 0), new BlockPos(7, 2, 7));
        BlockPos coal = new BlockPos(5, 1, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        helper.setBlock(coal.above(), Blocks.AIR);
        return coal;
    }

    // ---- Coal in the floor: every size takes it from beside it ----

    private static void minesFloorOre(GameTestHelper helper, String miner) {
        floorScene(helper);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, miner, START), ORE);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void diglettMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, DIGLETT);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void machopMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, MACHOP);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void orthwormMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, ORTHWORM);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void machampMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, MACHAMP);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void hippowdonMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, HIPPOWDON);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void steelixMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, STEELIX);
    }

    @GameTest(template = Templates.EMPTY, batch = FLOOR, timeoutTicks = 900)
    public void copperajahMinesOreInTheFloor(GameTestHelper helper) {
        minesFloorOre(helper, COPPERAJAH);
    }

    // ---- Coal in a wall at its feet: every size, the tall ones too (it's at their feet, not their eyes) ----

    private static void minesWallOreAtItsFeet(GameTestHelper helper, String miner) {
        BlockPos coal = wallScene(helper, 1);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, miner, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = WALL, timeoutTicks = 900)
    public void diglettMinesOreInAWallAtItsFeet(GameTestHelper helper) {
        minesWallOreAtItsFeet(helper, DIGLETT);
    }

    @GameTest(template = Templates.EMPTY, batch = WALL, timeoutTicks = 900)
    public void machampMinesOreInAWallAtItsFeet(GameTestHelper helper) {
        minesWallOreAtItsFeet(helper, MACHAMP);
    }

    @GameTest(template = Templates.EMPTY, batch = WALL, timeoutTicks = 900)
    public void hippowdonMinesOreInAWallAtItsFeet(GameTestHelper helper) {
        minesWallOreAtItsFeet(helper, HIPPOWDON);
    }

    @GameTest(template = Templates.EMPTY, batch = WALL, timeoutTicks = 900)
    public void steelixMinesOreInAWallAtItsFeet(GameTestHelper helper) {
        minesWallOreAtItsFeet(helper, STEELIX);
    }

    @GameTest(template = Templates.EMPTY, batch = WALL, timeoutTicks = 900)
    public void copperajahMinesOreInAWallAtItsFeet(GameTestHelper helper) {
        minesWallOreAtItsFeet(helper, COPPERAJAH);
    }

    // ---- Coal higher up a wall: up to the top of its head, and no higher ----

    @GameTest(template = Templates.EMPTY, batch = HIGH, timeoutTicks = 1200)
    public void diglettLeavesOreABlockUpAWall(GameTestHelper helper) {
        BlockPos coal = wallScene(helper, 2); // a block over its feet: over its head
        helper.setBlock(CONTROL, Blocks.COAL_ORE);
        Workers.sendOut(helper, DIGLETT, START);
        succeedWhenLeft(helper, coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HIGH, timeoutTicks = 900)
    public void machopMinesOreABlockUpAWall(GameTestHelper helper) {
        BlockPos coal = wallScene(helper, 2); // its head is just over it
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHOP, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HIGH, timeoutTicks = 1200)
    public void machampLeavesOreThreeBlocksUpAWall(GameTestHelper helper) {
        BlockPos coal = wallScene(helper, 4); // three over its feet: over its head
        helper.setBlock(CONTROL, Blocks.COAL_ORE);
        Workers.sendOut(helper, MACHAMP, START);
        succeedWhenLeft(helper, coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HIGH, timeoutTicks = 900)
    public void steelixMinesOreThreeBlocksUpAWall(GameTestHelper helper) {
        BlockPos coal = wallScene(helper, 4);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, STEELIX, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HIGH, timeoutTicks = 900)
    public void copperajahMinesOreFourBlocksUpAWall(GameTestHelper helper) {
        BlockPos coal = wallScene(helper, 5);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, COPPERAJAH, START), coal);
    }

    // ---- A vein: every block in reach mined in turn, the rest left ----

    @GameTest(template = Templates.EMPTY, batch = VEIN, timeoutTicks = 1800)
    public void machampMinesAVeinUpAWallAsHighAsItsHead(GameTestHelper helper) {
        // Coal stacked four high in the wall's face, from its feet up: its head (2.16 up) is in the
        // third, so it mines three and leaves the top one
        wallScene(helper, 1);
        for (int up = 2; up <= 4; up++) {
            helper.setBlock(new BlockPos(5, up, 4), Blocks.COAL_ORE);
        }
        Workers.sendOut(helper, MACHAMP, START);
        helper.startSequence()
                .thenWaitUntil(() -> {
                    for (int up = 1; up <= 3; up++) {
                        helper.assertBlockPresent(Blocks.AIR, new BlockPos(5, up, 4));
                    }
                })
                .thenIdle(TRIES_FOR)
                .thenExecute(() -> helper.assertBlockPresent(Blocks.COAL_ORE, new BlockPos(5, 4, 4)))
                .thenExecute(() -> helper.assertBlockPresent(Blocks.STONE, new BlockPos(5, 1, 3)))
                .thenSucceed();
    }

    @GameTest(template = Templates.EMPTY, batch = VEIN, timeoutTicks = 1800)
    public void machopMinesAVeinAlongTheFloor(GameTestHelper helper) {
        floorScene(helper);
        for (int x = 2; x <= 5; x++) {
            helper.setBlock(new BlockPos(x, 0, 4), Blocks.COAL_ORE);
        }
        Workers.sendOut(helper, MACHOP, START);
        helper.succeedWhen(() -> {
            for (int x = 2; x <= 5; x++) {
                helper.assertBlockPresent(Blocks.AIR, new BlockPos(x, 0, 4));
                helper.assertBlockPresent(Blocks.STONE, new BlockPos(x, 0, 3));
                helper.assertBlockPresent(Blocks.STONE, new BlockPos(x, 0, 5));
            }
        });
    }

    @GameTest(template = Templates.EMPTY, batch = VEIN, timeoutTicks = 900)
    public void machopMinesOreUnderASnowLayer(GameTestHelper helper) {
        floorScene(helper);
        helper.setBlock(ORE.above(), Blocks.SNOW);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHOP, START), ORE);
    }

    // ---- Room as wide as the body needs, not a block more ----

    /**
     * A tunnel two blocks wide and three high into a block of stone, coal in its floor at the far
     * end: room for a body up to two wide, if it stands across the two.
     */
    private static BlockPos wideTunnelScene(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        stone(helper, new BlockPos(2, 1, 1), new BlockPos(7, 4, 7));
        for (int x = 2; x <= 7; x++) {
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 4), Blocks.AIR);
                helper.setBlock(new BlockPos(x, y, 5), Blocks.AIR);
            }
        }
        BlockPos coal = new BlockPos(7, 0, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        return coal;
    }

    @GameTest(template = Templates.EMPTY, batch = WIDE, timeoutTicks = 900)
    public void machampMinesOreAtTheEndOfATunnelTwoWide(GameTestHelper helper) {
        BlockPos coal = wideTunnelScene(helper); // Machamp is 1.2 wide
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHAMP, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = WIDE, timeoutTicks = 900)
    public void orthwormMinesOreAtTheBottomOfAHoleTwoWide(GameTestHelper helper) {
        // A hole two by two and a block deep, coal in one corner of its floor: Orthworm (1.3 wide,
        // 0.5 high) fits in it standing across the four blocks
        Workers.isolate(helper);
        stone(helper, new BlockPos(0, 0, 0), new BlockPos(7, 2, 7));
        BlockPos coal = new BlockPos(5, 1, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        for (BlockPos hole : BlockPos.betweenClosed(new BlockPos(4, 2, 4), new BlockPos(5, 2, 5))) {
            helper.setBlock(hole, Blocks.AIR);
        }
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, ORTHWORM, new BlockPos(1, 3, 1)), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = WIDE, timeoutTicks = 900)
    public void copperajahMinesOreAtTheEndOfATunnelFourWide(GameTestHelper helper) {
        // A tunnel four blocks wide and five high, coal in its floor at the far end: Copperajah (3.5
        // wide, 4.2 tall) fits standing across the blocks, not in the middle of any (that's five wide)
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        stone(helper, new BlockPos(2, 1, 0), new BlockPos(7, 6, 7));
        for (BlockPos air : BlockPos.betweenClosed(new BlockPos(2, 1, 2), new BlockPos(6, 5, 5))) {
            helper.setBlock(air, Blocks.AIR);
        }
        BlockPos coal = new BlockPos(6, 0, 3);
        helper.setBlock(coal, Blocks.COAL_ORE);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, COPPERAJAH, new BlockPos(-3, 1, 4)), coal);
    }

    // ---- Something beside or before it: mined if it's in view, as a player would ----

    /**
     * Coal in the floor at the back of a pocket a block high, walled with stone on three sides and
     * roofed, open only to the west, where {@code between} goes (the block in front of its mouth).
     * The only way to the coal is straight in through that block.
     */
    private static BlockPos pocketScene(GameTestHelper helper, BlockState between) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        BlockPos coal = new BlockPos(4, 0, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        helper.setBlock(new BlockPos(4, 1, 3), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 5), Blocks.STONE);
        helper.setBlock(new BlockPos(5, 1, 4), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 2, 4), Blocks.STONE);
        helper.setBlock(new BlockPos(3, 1, 4), between);
        return coal;
    }

    /** An open trapdoor across the pocket's mouth, flat against it: it fills the way in. */
    private static BlockState trapdoorAcross() {
        return Blocks.OAK_TRAPDOOR
                .defaultBlockState()
                .setValue(TrapDoorBlock.OPEN, true)
                .setValue(TrapDoorBlock.FACING, Direction.WEST);
    }

    @GameTest(template = Templates.EMPTY, batch = BARRIER, timeoutTicks = 900)
    public void machopMinesWallOreWithAFenceTouchingIt(GameTestHelper helper) {
        // A fence post against the coal's only open face: it strikes past it, as a player mines past it
        BlockPos coal = wallScene(helper, 1);
        helper.setBlock(coal.west(), Blocks.OAK_FENCE);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHOP, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = BARRIER, timeoutTicks = 900)
    public void diglettMinesFloorOreWithAnOpenTrapdoorOnIt(GameTestHelper helper) {
        // An open trapdoor in the space over the coal, swung up against one side of it
        floorScene(helper);
        helper.setBlock(
                ORE.above(),
                Blocks.OAK_TRAPDOOR
                        .defaultBlockState()
                        .setValue(TrapDoorBlock.OPEN, true)
                        .setValue(TrapDoorBlock.FACING, Direction.WEST));
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, DIGLETT, START), ORE);
    }

    @GameTest(template = Templates.EMPTY, batch = BARRIER, timeoutTicks = 1200)
    public void machampLeavesOreBehindATrapdoorAcrossTheWayIn(GameTestHelper helper) {
        // The pocket's only way in shut by the trapdoor: no more in view than it is to a player
        BlockPos coal = pocketScene(helper, trapdoorAcross());
        helper.setBlock(CONTROL, Blocks.COAL_ORE);
        Workers.sendOut(helper, MACHAMP, START);
        succeedWhenLeft(helper, coal);
    }

    @GameTest(template = Templates.EMPTY, batch = BARRIER, timeoutTicks = 900)
    public void machampMinesOreRoundAFencePost(GameTestHelper helper) {
        // A lone post fills only the middle of the way in: it reaches round it
        BlockPos coal = pocketScene(helper, Blocks.OAK_FENCE.defaultBlockState());
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHAMP, START), coal);
    }

    // ---- Nether ore: Nether work as well as Mining ----

    @GameTest(template = Templates.EMPTY, batch = NETHER, timeoutTicks = 900)
    public void golettMinesNetherQuartz(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.NETHERRACK);
        helper.setBlock(ORE, Blocks.NETHER_QUARTZ_ORE);
        Workers.sendOut(helper, "golett level=20", START); // Ground/Ghost: Mining 1, Nether 1
        helper.succeedWhen(() -> helper.assertBlockPresent(Blocks.AIR, ORE));
    }

    @GameTest(template = Templates.EMPTY, batch = NETHER, timeoutTicks = 1200)
    public void machopLeavesNetherQuartz(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.NETHERRACK);
        helper.setBlock(ORE, Blocks.NETHER_QUARTZ_ORE);
        helper.setBlock(CONTROL, Blocks.COAL_ORE);
        Workers.sendOut(helper, MACHOP, START); // Mining, no Nether work
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.AIR, CONTROL))
                .thenIdle(TRIES_FOR)
                .thenExecute(() -> helper.assertBlockPresent(Blocks.NETHER_QUARTZ_ORE, ORE))
                .thenSucceed();
    }

    // ---- Coal at the bottom of a narrow hole: dug out from on top by a miner that fits in it ----

    @GameTest(template = Templates.EMPTY, batch = HOLE, timeoutTicks = 900)
    public void diglettDigsOreOutOfANarrowHole(GameTestHelper helper) {
        BlockPos coal = holeScene(helper);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, DIGLETT, new BlockPos(1, 3, 1)), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HOLE, timeoutTicks = 900)
    public void gravelerDigsOreOutOfAHoleJustWideEnough(GameTestHelper helper) {
        // Graveler is 0.99 wide: it has to line up with the hole to a hundredth of a block to drop in
        BlockPos coal = holeScene(helper);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, GRAVELER, new BlockPos(1, 3, 1)), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HOLE, timeoutTicks = 900)
    public void throhDigsOreOutOfAHoleJustWideEnough(GameTestHelper helper) {
        BlockPos coal = holeScene(helper); // Throh is 0.975 wide
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, THROH, new BlockPos(1, 3, 1)), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = HOLE, timeoutTicks = 1200)
    public void orthwormLeavesOreInAHoleItDoesntFit(GameTestHelper helper) {
        BlockPos coal = holeScene(helper);
        // Its control on the ground, three blocks up: it's too wide for the hole, and from the
        // hole's edge the coal is two below its feet
        helper.setBlock(CONTROL.above(2), Blocks.COAL_ORE);
        Workers.sendOut(helper, ORTHWORM, new BlockPos(1, 3, 1));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.AIR, CONTROL.above(2)))
                .thenIdle(TRIES_FOR)
                .thenExecute(() -> helper.assertBlockPresent(Blocks.COAL_ORE, coal))
                .thenSucceed();
    }

    // ---- Coal at the end of a narrow tunnel: in reach of a miner that fits, left by one that doesn't ----

    /** A tunnel a block wide and two high into a block of stone, coal in its floor at the far end. */
    private static BlockPos tunnelScene(GameTestHelper helper) {
        Workers.isolate(helper);
        Scenes.floor(helper, Blocks.STONE);
        stone(helper, new BlockPos(3, 1, 2), new BlockPos(7, 3, 6));
        for (int x = 3; x <= 7; x++) {
            helper.setBlock(new BlockPos(x, 1, 4), Blocks.AIR);
            helper.setBlock(new BlockPos(x, 2, 4), Blocks.AIR);
        }
        BlockPos coal = new BlockPos(7, 0, 4);
        helper.setBlock(coal, Blocks.COAL_ORE);
        return coal;
    }

    @GameTest(template = Templates.EMPTY, batch = TUNNEL, timeoutTicks = 900)
    public void machopMinesOreAtTheEndOfANarrowTunnel(GameTestHelper helper) {
        BlockPos coal = tunnelScene(helper);
        succeedWhenMinedFromAgainst(helper, Workers.sendOut(helper, MACHOP, START), coal);
    }

    @GameTest(template = Templates.EMPTY, batch = TUNNEL, timeoutTicks = 1200)
    public void hippowdonLeavesOreAtTheEndOfATunnelItDoesntFit(GameTestHelper helper) {
        BlockPos coal = tunnelScene(helper);
        helper.setBlock(CONTROL, Blocks.COAL_ORE);
        Workers.sendOut(helper, HIPPOWDON, START);
        succeedWhenLeft(helper, coal);
    }
}
