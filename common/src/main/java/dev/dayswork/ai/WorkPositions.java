package dev.dayswork.ai;

import dev.dayswork.ai.path.WorkerPathfinder;
import dev.dayswork.block.WorkerBedBlock;
import dev.dayswork.crop.CropAdapter;
import dev.dayswork.job.JobChecks;
import dev.dayswork.job.JobType;
import dev.dayswork.job.handler.JobHandlerRegistry;
import dev.dayswork.ore.WildOre;
import dev.dayswork.sleep.Beds;
import dev.dayswork.tree.TreeDetector;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves the exact tile a worker should stand on to perform a job, separate from the block the
 * job acts on, from the job's {@link WorkStance} (how far from the block, for this size of
 * Pokémon). For a directional station (furnace, smoker, blast furnace, chest) that's a tile in
 * front of its facing, so the worker is correctly positioned for interaction animations/effects.
 * For non-directional targets (crops, ore) it's the nearest tile it fits on that far away; for a
 * tree, that far round the trunk, clearing leaves to get there. {@link #inStance} says whether
 * it's there yet.
 *
 * <p>Stateless: callers (JobManager at assignment, WorkerAI each tick) recompute the same position
 * from the world + the entity, so nothing is persisted. WorkerAI asks through {@link StandMemo},
 * which only works it out again when something it depends on has changed.
 */
public final class WorkPositions {
    private WorkPositions() {}

    /**
     * The tile the worker should stand on for this job, in the job's stance for it (see
     * {@link JobHandlerRegistry#stanceFor}), or {@code null} if there's no valid spot. Whether that tile is
     * actually reachable is confirmed separately by the caller's path check.
     */
    @Nullable
    public static BlockPos standingPosFor(Level level, BlockPos targetPos, JobType jobType, Mob entity) {
        return standingPosFor(level, targetPos, jobType, entity, JobHandlerRegistry.stanceFor(jobType, entity));
    }

    /** The tile the worker should stand on for this job, in this stance: see {@link #standingPosFor}. */
    @Nullable
    public static BlockPos standingPosFor(
            Level level, BlockPos targetPos, JobType jobType, Mob entity, WorkStance stance) {
        if (jobType == JobType.CHOP_TREE) {
            TreeStand stand = treeStandFor(level, targetPos, entity, stance);
            return stand == null ? null : stand.stand();
        }
        if (jobType == JobType.SLEEP) {
            // On the bed itself (it's solid, 4px high: it stands on top), if its body fits there
            // with the space round it
            return level.getBlockState(targetPos).getBlock() instanceof WorkerBedBlock bed
                            && Beds.fits(level, targetPos, bed, entity)
                    ? Beds.standTile(targetPos, bed)
                    : null;
        }
        if (jobType == JobType.COLLECT_DROPS) {
            return pickupStand(level, targetPos, entity);
        }
        int distance = stance.ringFor(entity);

        if (jobType == JobType.MINE_ORE) {
            return oreStand(level, targetPos, entity, stance);
        }

        if (CropAdapter.isHangingFruit(level.getBlockState(targetPos))) {
            return hangingFruitStand(level, targetPos, entity, distance, JobHandlerRegistry.aimFor(jobType, entity));
        }

        Direction facing = stationFacing(level, targetPos);
        if (facing != null) {
            // Directional station: prefer its stance's distance back from the face, but fall back
            // closer if that's blocked. Try the ideal distance down to the stance's nearest ring,
            // requiring a clear lane to the block and a standable tile; if none work, use the tile
            // directly in front (distance 1) and let the caller's path check validate it.
            for (int d = distance; d >= stance.minRing(); d--) {
                boolean laneClear = true;
                for (int i = 1; i < d; i++) {
                    if (!isPassable(level, targetPos.relative(facing, i))) {
                        laneClear = false;
                        break;
                    }
                }
                if (laneClear && isStandable(level, targetPos.relative(facing, d))) {
                    return targetPos.relative(facing, d);
                }
            }
            return targetPos.relative(facing, 1);
        }

        // Non-directional (crops, ore, brewing stand, ...; trees are handled above): the nearest
        // ring, from `distance` out, that has a tile the worker fits on; in that ring, the tile
        // nearest the worker. Rings are square (cardinal and diagonal tiles), and each tile is also
        // tried one block up and down so slopes work (and, for a crystal, two down: see
        // CRYSTAL_STEPS; for a boulder, as far down as the worker reaches: see boulderReach). A worker eating from a
        // trough stands square to one of its sides if it can,
        // so its head is over the food, not at a corner. Only tiles it can see its target from
        // count (see seesFrom), so its animation doesn't go through a wall or the ground.
        Predicate<BlockPos> fitsThere = WorkerPathfinder.fitsOn(entity);
        Double aimY = JobHandlerRegistry.aimFor(jobType, entity);
        boolean squareOn = jobType == JobType.EAT_FOOD;
        int[] heights = stepsFor(jobType, entity);
        for (int d = distance; d <= distance + EXTRA_RINGS; d++) {
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            BlockPos bestSquare = null;
            double bestSquareDistSq = Double.MAX_VALUE;
            for (BlockPos candidate : ring(targetPos, d)) {
                // One height per tile: the first that works, level ground first
                BlockPos spot = firstHeight(candidate, heights, fitsThere);
                if (spot == null) {
                    continue;
                }
                // Ties keep ring order (a fixed direction order), so the choice doesn't flip
                // between equally near tiles as the worker walks (this is recomputed each tick)
                double distSq = entity.distanceToSqr(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
                boolean square = candidate.getX() == targetPos.getX() || candidate.getZ() == targetPos.getZ();
                boolean nearer = distSq < bestDistSq - 1e-6;
                boolean squareNearer = squareOn && square && distSq < bestSquareDistSq - 1e-6;
                // Sight last: it's a ray through the level, so only for a tile that would win
                if ((!nearer && !squareNearer) || !seesFrom(level, entity, spot, targetPos, aimY)) {
                    continue;
                }
                if (nearer) {
                    best = spot;
                    bestDistSq = distSq;
                }
                if (squareNearer) {
                    bestSquare = spot;
                    bestSquareDistSq = distSq;
                }
            }
            if (bestSquare != null) {
                return bestSquare;
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /**
     * Where a miner stands to mine ore: anywhere its body is against it ({@link #againstOre}).
     * Where it is already, if it's against it there (walked up to it, or standing on it, however
     * tight the spot). Else the nearest tile it fits on, from its stance's ring out, at each height
     * its body could touch the ore from. Else on top of it, to dig it out from under its feet as a
     * player digs down (the bottom of a hole a block wide): it drops into the hole, and may not
     * climb out of a deep one (the user's choice).
     */
    @Nullable
    private static BlockPos oreStand(Level level, BlockPos ore, Mob entity, WorkStance stance) {
        double reach = oreReach(entity, stance);
        if (entity.onGround() && againstOre(level, ore, entity.getBoundingBox(), reach)) {
            return entity.blockPosition();
        }
        Predicate<BlockPos> works = spot -> {
            Vec3 at = WorkerPathfinder.standPointOn(entity, spot);
            return at != null && againstOre(level, ore, bodyAt(entity, at), reach);
        };
        int[] heights = oreSteps(entity);
        // From the ring touching it: a body wider than a block can't stand in the middle of one of
        // its tiles, but can across two of them, its edge up against the ore (see standPointOn)
        int distance = stance.ringFor(entity);
        for (int d = 1; d <= distance + EXTRA_RINGS; d++) {
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            for (BlockPos tile : ring(ore, d)) {
                BlockPos spot = firstHeight(tile, heights, works);
                if (spot == null) {
                    continue;
                }
                // Ties keep ring order, so the choice doesn't flip as the worker walks
                double distSq = entity.distanceToSqr(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
                if (distSq < bestDistSq - 1e-6) {
                    best = spot;
                    bestDistSq = distSq;
                }
            }
            if (best != null) {
                return best;
            }
        }
        BlockPos top = ore.above();
        return works.test(top) ? top : null;
    }

    /**
     * Whether a miner's body, {@code body}, is against the ore at {@code ore}, to strike it with a
     * contact move (Pound), as a player mining it would need to be: in reach of it, and with some of
     * it in view ({@link #seesOre}). In reach is its body touching the ore, or touching the space
     * beside one of its open faces ({@link WildOre#isOpenFace}) where something stands that fills
     * only part of it, a fence or an open trapdoor: it strikes past that, as a player mines past it.
     * Touching allows {@code reach} across (its stance's gap: a worker just off its tile's middle),
     * and half a block below its feet (ore in the floor beside the slab it stands on), but nothing
     * over its head. What its eyes see doesn't come into it: a tall miner strikes ore at its feet.
     */
    public static boolean againstOre(Level level, BlockPos ore, AABB body, double reach) {
        AABB near = new AABB(
                body.minX - reach,
                body.minY - ORE_FEET_REACH,
                body.minZ - reach,
                body.maxX + reach,
                body.maxY,
                body.maxZ + reach);
        boolean inReach = near.intersects(new AABB(ore));
        List<Direction> open = new ArrayList<>();
        for (Direction side : Direction.values()) {
            if (WildOre.isOpenFace(level, ore, side)) {
                open.add(side);
                BlockPos beside = ore.relative(side);
                inReach = inReach || (near.intersects(new AABB(beside)) && !WildOre.isOpen(level, beside));
            }
        }
        return inReach && seesOre(level, ore, open, body);
    }

    /**
     * Whether some of the ore at {@code ore} is in view from {@code body}: a straight line from
     * somewhere on the body to somewhere on one of its open faces ({@code open}) passes through
     * nothing solid on the way, as a player sees a block to mine it. Past a fence post, over a slab,
     * beside an open trapdoor; not through a whole block, a pane, or a trapdoor across the way. A
     * few spots on each face (its middle and near its corners), each from the nearest spot on the
     * body and from the nearest at the body's bottom, middle and top.
     */
    private static boolean seesOre(Level level, BlockPos ore, List<Direction> open, AABB body) {
        AABB from = body.deflate(SIGHT_INSET);
        double[] heights = {from.minY, (from.minY + from.maxY) / 2.0, from.maxY};
        for (Direction side : open) {
            for (double[] spot : FACE_SPOTS) {
                Vec3 onFace = faceSpot(ore, side, spot[0], spot[1]);
                Vec3 nearest = new Vec3(
                        Mth.clamp(onFace.x, from.minX, from.maxX),
                        Mth.clamp(onFace.y, from.minY, from.maxY),
                        Mth.clamp(onFace.z, from.minZ, from.maxZ));
                if (clearTo(level, ore, nearest, onFace)) {
                    return true;
                }
                for (double y : heights) {
                    if (clearTo(level, ore, new Vec3(nearest.x, y, nearest.z), onFace)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a line from {@code from} to {@code onFace}, just inside the ore, meets nothing before
     * the ore (or nothing at all: the ore just mined).
     */
    private static boolean clearTo(Level level, BlockPos ore, Vec3 from, Vec3 onFace) {
        BlockHitResult hit = level.clip(new ClipContext(
                from, onFace, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(ore);
    }

    /**
     * A spot on the {@code side} face of the ore block at {@code ore}, at ({@code u}, {@code v}) across
     * it (0 to 1 each way), a hair inside the block, so a line to it ends in the ore.
     */
    private static Vec3 faceSpot(BlockPos ore, Direction side, double u, double v) {
        double out = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0 - FACE_DEPTH : FACE_DEPTH;
        double x;
        double y;
        double z;
        switch (side.getAxis()) {
            case X -> {
                x = out;
                y = u;
                z = v;
            }
            case Y -> {
                x = u;
                y = out;
                z = v;
            }
            default -> {
                x = u;
                y = v;
                z = out;
            }
        }
        return new Vec3(ore.getX() + x, ore.getY() + y, ore.getZ() + z);
    }

    /** The spots across an ore face {@link #seesOre} looks for: its middle, then near its corners. */
    private static final double[][] FACE_SPOTS = {{0.5, 0.5}, {0.2, 0.2}, {0.8, 0.2}, {0.2, 0.8}, {0.8, 0.8}};

    /** How far inside the ore block a spot on its face is taken, so a line to it ends in the ore. */
    private static final double FACE_DEPTH = 0.01;

    /** How far in from the body's edges the spots lines are seen from are taken, to start in the open. */
    private static final double SIGHT_INSET = 0.02;

    /** How far below its feet a miner's body reaches ore: half a block (see {@link #againstOre}). */
    private static final double ORE_FEET_REACH = 0.5;

    /** How far across a miner's body may be from ore and still be against it: its stance's gap. */
    private static double oreReach(Mob entity, WorkStance stance) {
        return stance.maxGap(entity.getBbWidth() / 2.0) + 1e-3;
    }

    /** The worker's body standing at {@code at} (its middle, on the floor). */
    private static AABB bodyAt(Mob entity, Vec3 at) {
        double half = entity.getBbWidth() / 2.0;
        return new AABB(at.x - half, at.y, at.z - half, at.x + half, at.y + entity.getBbHeight(), at.z + half);
    }

    /**
     * How far below a hanging fruit a worker may stand to pick it. Cocoa grows on a jungle trunk's
     * lowest three logs, so up to 2 blocks above the ground; apricorns hang 2 or 3 blocks up.
     */
    private static final int HANGING_FRUIT_REACH_DOWN = 3;

    /** The heights tried under a hanging fruit, lowest first: see {@link #hangingFruitStand}. */
    private static final int[] HANGING_FRUIT_STEPS =
            IntStream.rangeClosed(-HANGING_FRUIT_REACH_DOWN, 1).toArray();

    /**
     * Where to stand to pick a hanging fruit (a cocoa pod, an apricorn): on the ground beneath it,
     * a ring or more out, like any crop. Each tile is tried from {@link #HANGING_FRUIT_REACH_DOWN}
     * below the fruit up to one above, and the lowest spot the worker fits on is the one: the fruit
     * is usually above head height, so a spot level with it is in the air, or up on the leaves.
     * Never on top of leaves (the canopy an apricorn hangs in): workers can't get up there. And
     * only where it can see the fruit: the nearest tile is often under the canopy, and picked from
     * there its animation went up through the leaves.
     */
    @Nullable
    private static BlockPos hangingFruitStand(
            Level level, BlockPos fruit, Mob entity, int distance, @Nullable Double aimY) {
        Predicate<BlockPos> fitsThere = WorkerPathfinder.fitsOn(entity);
        for (int d = distance; d <= distance + EXTRA_RINGS; d++) {
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            for (BlockPos tile : ring(fruit, d)) {
                // One height per tile: the lowest it fits on
                BlockPos spot = firstHeight(tile, HANGING_FRUIT_STEPS, fitsThere);
                if (spot == null || level.getBlockState(spot.below()).is(BlockTags.LEAVES)) {
                    continue;
                }
                double distSq = distSqTo(entity, spot);
                if (distSq < bestDistSq - 1e-6 && seesFrom(level, entity, spot, fruit, aimY)) {
                    best = spot;
                    bestDistSq = distSq;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /**
     * Whether a worker standing on {@code spot} could see the point its animation aims at in
     * {@code target}: {@link #canSee} from where its eyes would be there. Always, for a job that
     * plays no animation ({@code aimY} null): there's nothing to go through anything.
     */
    private static boolean seesFrom(Level level, Mob entity, BlockPos spot, BlockPos target, @Nullable Double aimY) {
        if (aimY == null) {
            return true;
        }
        Vec3 eyes = new Vec3(spot.getX() + 0.5, spot.getY() + entity.getEyeHeight(), spot.getZ() + 0.5);
        return canSee(level, entity, eyes, target, aimY);
    }

    /** How far inside a target block's top its top is looked at, in blocks. */
    private static final double TOP_INSET = 0.05;

    /**
     * Whether {@code target} is in sight from {@code eyes}, for a work animation aiming at it: a
     * straight line reaches where the animation aims (its middle across, {@code aimY} up: see
     * WorkAnimator), or the middle of its top, without going through another block, so the move's
     * effect doesn't go through one either. Its top as well, for what's worked from above it: kelp
     * at a pool's surface is in view from the shore, but its middle is just below the shore's edge.
     * Blocks are what an entity collides with (leaves, a wall, the ground), so a crop or tall
     * grass in between doesn't hide it, and the line may end on the target itself (an apricorn, a
     * crystal).
     */
    public static boolean canSee(Level level, Mob entity, Vec3 eyes, BlockPos target, double aimY) {
        double x = target.getX() + 0.5;
        double z = target.getZ() + 0.5;
        return lineReaches(level, entity, eyes, new Vec3(x, target.getY() + aimY, z), target)
                || lineReaches(level, entity, eyes, new Vec3(x, target.getY() + 1 - TOP_INSET, z), target);
    }

    /** Whether the line from {@code from} to {@code to} goes through no block but {@code target}. */
    private static boolean lineReaches(Level level, Mob entity, Vec3 from, Vec3 to, BlockPos target) {
        BlockHitResult hit =
                level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, entity));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(target);
    }

    // ============================================================
    // Trees: chop right up against the trunk, clearing leaves to get there
    // ============================================================

    /**
     * Where a lumberjack stands, and the leaves it has to clear first (none if it can go straight
     * to the trunk).
     *
     * @param stand         where to walk to: a chopping spot by the trunk, or, when leaves are in
     *                      the way, the spot it clears them from
     * @param leavesToClear the natural leaves between that spot and the trunk, cleared before chopping
     */
    public record TreeStand(BlockPos stand, List<BlockPos> leavesToClear) {
        public boolean needsClearing() {
            return !leavesToClear.isEmpty();
        }
    }

    /**
     * Where a lumberjack should stand to chop the tree at {@code treePos}: on its stance's ring
     * round the trunk (right up against it, for a contact move). Real trees' lowest leaves often
     * hang at head height all around the trunk, so where they're in the way it clears them first:
     * it stands just outside them and clears a way in. A tile one further out is the fallback when
     * nothing on that ring works even with leaves cleared (a slope, a branch, a wall). Null when
     * even that's blocked by more than leaves: the job isn't for this worker (it used to chop from
     * 4 or 5 blocks away instead).
     *
     * <p>Only natural leaves are cleared, never ones a player placed. In each ring, as-is spots come
     * before ones that need clearing, and the spot nearest the worker wins.
     */
    @Nullable
    public static TreeStand treeStandFor(Level level, BlockPos treePos, Mob entity, WorkStance stance) {
        List<BlockPos> trunk = trunkColumns(level, treePos);
        int closest = stance.ringFor(entity);
        Predicate<BlockPos> fitsThere = WorkerPathfinder.fitsOn(entity);
        Predicate<BlockPos> fitsIfCleared = spot -> fitsIfLeavesCleared(level, spot, entity);
        for (int d = closest; d <= closest + 1; d++) {
            List<BlockPos> ring = ringAround(trunk, d);

            // Somewhere it can go straight to
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            for (BlockPos tile : ring) {
                BlockPos spot = firstHeight(tile, SLOPE_STEPS, fitsThere);
                if (spot == null) {
                    continue;
                }
                double distSq = distSqTo(entity, spot);
                if (distSq < bestDistSq - 1e-6) {
                    best = spot;
                    bestDistSq = distSq;
                }
            }
            if (best != null) {
                return new TreeStand(best, List.of());
            }

            // Somewhere it can get to by clearing leaves
            TreeStand cleared = null;
            bestDistSq = Double.MAX_VALUE;
            for (BlockPos tile : ring) {
                BlockPos spot = firstHeight(tile, SLOPE_STEPS, fitsIfCleared);
                if (spot == null) {
                    continue;
                }
                for (Direction out : outwardDirections(trunk, spot)) {
                    TreeStand way = wayIn(level, spot, out, entity);
                    if (way != null) {
                        double distSq = distSqTo(entity, way.stand());
                        if (distSq < bestDistSq - 1e-6) {
                            cleared = way;
                            bestDistSq = distSq;
                        }
                    }
                }
            }
            if (cleared != null) {
                return cleared;
            }
        }
        return null;
    }

    /**
     * Where a transporter stands to pick up a pickup job's items: right by the next of them on its
     * round (see PickupRoute) that it fits by, on its tile if it can (a tile further up or down, on a
     * slope), or one next to it. It only changes once it's picked that one up (each change is a new
     * walk to plan). Null if there's nowhere to stand by any.
     */
    @Nullable
    private static BlockPos pickupStand(Level level, BlockPos jobPos, Mob entity) {
        Predicate<BlockPos> fitsThere = WorkerPathfinder.fitsOn(entity);
        for (ItemEntity item : PickupRoute.itemsInOrder(level, jobPos, entity)) {
            BlockPos at = JobChecks.spotOf(item);
            BlockPos on = firstHeight(at, SLOPE_STEPS, fitsThere);
            if (on != null) {
                return on;
            }
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            for (BlockPos tile : ring(at, 1)) {
                BlockPos spot = firstHeight(tile, SLOPE_STEPS, fitsThere);
                if (spot != null) {
                    double distSq = entity.distanceToSqr(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
                    if (distSq < bestDistSq - 1e-6) {
                        best = spot;
                        bestDistSq = distSq;
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /**
     * Whether the worker is in its stance for this job, where it is: close enough to its target
     * (the edge of its body no further from it than the stance allows, see
     * {@link WorkStance#maxGap}), in front of it if it's a station, and about level with it (below
     * a hanging fruit). For a tree the target is the whole trunk. Anything but a tree or a station,
     * where its job plays an animation, it has to be able to see from where it is (see
     * {@link #canSee}), as from its stand tile.
     */
    public static boolean inStance(Level level, Mob entity, BlockPos targetPos, JobType jobType, WorkStance stance) {
        if (jobType == JobType.COLLECT_DROPS) {
            // Something within its reach that it has room for
            return PickupRoute.anyToPickUpHere(level, entity);
        }
        if (jobType == JobType.SLEEP) {
            // Lying in the middle of the bed, not just touching it
            Vec3 middle = standPoint(level, targetPos, jobType, targetPos);
            double offX = entity.getX() - middle.x;
            double offZ = entity.getZ() - middle.z;
            return Math.abs(entity.getY() - targetPos.getY()) < 1.0 && offX * offX + offZ * offZ <= BED_SETTLE_DIST_SQ;
        }
        if (jobType == JobType.MINE_ORE) {
            return againstOre(level, targetPos, entity.getBoundingBox(), oreReach(entity, stance));
        }
        double dy = entity.getY() - targetPos.getY();
        List<BlockPos> target;
        Double aimY = null;
        if (jobType == JobType.CHOP_TREE) {
            if (Math.abs(entity.blockPosition().getY() - targetPos.getY()) > TREE_HEIGHT_REACH) {
                return false;
            }
            target = trunkColumns(level, targetPos);
        } else {
            boolean hanging = CropAdapter.isHangingFruit(level.getBlockState(targetPos));
            double below = hanging
                    ? HANGING_FRUIT_REACH_DOWN + 1.0
                    : jobType == JobType.MINE_BOULDER ? boulderReach(entity) : WORK_HEIGHT_REACH;
            if (dy < -below || dy > WORK_HEIGHT_REACH) {
                return false;
            }
            Direction facing = stationFacing(level, targetPos);
            if (facing != null && !inFrontOf(entity, targetPos, facing)) {
                return false;
            }
            target = List.of(targetPos);
            if (facing == null) {
                aimY = JobHandlerRegistry.aimFor(jobType, entity);
            }
        }
        return stance.reaches(entity.getBbWidth() / 2.0, gapTo(entity, target))
                && (aimY == null || canSee(level, entity, entity.getEyePosition(), targetPos, aimY));
    }

    /**
     * Exactly where the worker stands for this job: the middle of {@code standPos}, its tile, except
     * in a bed, where it lies in the middle of the bed (of a 2 by 2 bed, where its blocks meet).
     */
    public static Vec3 standPoint(Level level, BlockPos targetPos, JobType jobType, BlockPos standPos) {
        if (jobType == JobType.SLEEP && level.getBlockState(targetPos).getBlock() instanceof WorkerBedBlock bed) {
            return bed.center(targetPos);
        }
        return Vec3.atBottomCenterOf(standPos);
    }

    /**
     * {@link #standPoint}, for this worker's body: where on its tile it fits (see
     * WorkerPathfinder.standPointOn), the line between two blocks for a body wider than one in a gap
     * as wide as it, where its walk there ends.
     */
    public static Vec3 standPoint(Level level, BlockPos targetPos, JobType jobType, BlockPos standPos, Mob entity) {
        Vec3 tile = standPoint(level, targetPos, jobType, standPos);
        if (jobType == JobType.SLEEP) {
            return tile;
        }
        Vec3 fits = WorkerPathfinder.standPointOn(entity, standPos);
        return fits == null ? tile : new Vec3(fits.x, standPos.getY(), fits.z);
    }

    /**
     * How near the middle of a tile counts as on it, in blocks (crossing its edge doesn't): a worker
     * on its stand tile, one right up against its work, a Pokémon in its bed.
     */
    public static final double ON_TILE_DIST = 0.35;

    /** How far from a bed's middle a worker lying in it may be (squared, in blocks). */
    private static final double BED_SETTLE_DIST_SQ = ON_TILE_DIST * ON_TILE_DIST;

    /** How many blocks above or below a tree's base a lumberjack can chop it from (a slope). */
    private static final int TREE_HEIGHT_REACH = 1;
    /** How far above or below its work a worker can do it from: a block either way, give or take. */
    private static final double WORK_HEIGHT_REACH = 2.0;
    /**
     * How far below a boulder's block a miner can stand and still mine it: its own height and two
     * more, and never less than other work. A big miner (a Rhyperior, nearly 3 high, so nearly 5) can't
     * stand on a boulder's one-block steps, but reaches a tall boulder's top from the ground; a small
     * one climbs the steps.
     */
    static double boulderReach(Mob entity) {
        return Math.max(WORK_HEIGHT_REACH, entity.getBbHeight() + 2.0);
    }

    /** The heights each tile is tried at for this job: see {@link #SLOPE_STEPS} and the ones after it. */
    private static int[] stepsFor(JobType jobType, Mob entity) {
        if (jobType == JobType.MINE_CRYSTAL) {
            return CRYSTAL_STEPS;
        }
        if (jobType == JobType.MINE_ORE) {
            return oreSteps(entity);
        }
        return jobType == JobType.MINE_BOULDER ? boulderSteps(entity) : SLOPE_STEPS;
    }

    /**
     * Heights tried for each tile round a boulder's block: as {@link #CRYSTAL_STEPS}, then on down
     * as far as the miner reaches ({@link #boulderReach}).
     */
    private static int[] boulderSteps(Mob entity) {
        int down = (int) Math.floor(boulderReach(entity));
        int[] steps = new int[down + 2];
        steps[0] = 0;
        steps[1] = 1;
        for (int i = 1; i <= down; i++) {
            steps[i + 1] = -i;
        }
        return steps;
    }

    /**
     * Heights tried for each tile round ore, those its body could touch it from (see
     * {@link #againstOre}): level, a block up (the ore in the floor at its feet), then on down to
     * where the ore is at its head, for a worker taller than a block.
     */
    private static int[] oreSteps(Mob entity) {
        int down = Math.max(0, (int) Math.ceil(entity.getBbHeight() - 1e-3) - 1);
        int[] steps = new int[2 + down];
        steps[0] = 0;
        steps[1] = 1;
        for (int i = 1; i <= down; i++) {
            steps[i + 1] = -i;
        }
        return steps;
    }

    /** How far to one side of a station's middle a worker in front of it may be, in blocks. */
    private static final double STATION_SIDE_REACH = 1.5;

    /** Whether the worker's middle is out in front of the station's face, not off to its side. */
    private static boolean inFrontOf(Mob entity, BlockPos station, Direction facing) {
        double dx = entity.getX() - (station.getX() + 0.5);
        double dz = entity.getZ() - (station.getZ() + 0.5);
        double ahead = dx * facing.getStepX() + dz * facing.getStepZ();
        double aside = Math.abs(dx * facing.getStepZ() - dz * facing.getStepX());
        return ahead > 0.5 && aside <= STATION_SIDE_REACH;
    }

    /**
     * The space between the worker's hitbox and the nearest of these blocks, across (the larger of
     * the x and z gaps, as rings are measured): 0 when it's touching one.
     */
    private static double gapTo(Mob entity, List<BlockPos> blocks) {
        double half = entity.getBbWidth() / 2.0;
        double best = Double.MAX_VALUE;
        for (BlockPos block : blocks) {
            double gapX = Math.max(
                    0, Math.max(block.getX() - (entity.getX() + half), (entity.getX() - half) - (block.getX() + 1)));
            double gapZ = Math.max(
                    0, Math.max(block.getZ() - (entity.getZ() + half), (entity.getZ() - half) - (block.getZ() + 1)));
            best = Math.min(best, Math.max(gapX, gapZ));
        }
        return best;
    }

    /**
     * The trunk's columns at its base: the tree block there and any next to it (a 2x2 trunk), so
     * rings go round the whole trunk. Just {@code treePos} once it's been chopped (replanting).
     */
    private static List<BlockPos> trunkColumns(Level level, BlockPos treePos) {
        List<BlockPos> trunk = new ArrayList<>(4);
        trunk.add(treePos);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos pos = treePos.offset(dx, 0, dz);
                if ((dx != 0 || dz != 0) && TreeDetector.isLog(level.getBlockState(pos))) {
                    trunk.add(pos);
                }
            }
        }
        return trunk;
    }

    /** The tiles exactly {@code d} away (Chebyshev) from the nearest trunk column, at the base's Y. */
    private static List<BlockPos> ringAround(List<BlockPos> trunk, int d) {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockPos column : trunk) {
            minX = Math.min(minX, column.getX());
            maxX = Math.max(maxX, column.getX());
            minZ = Math.min(minZ, column.getZ());
            maxZ = Math.max(maxZ, column.getZ());
        }
        int y = trunk.get(0).getY();
        List<BlockPos> tiles = new ArrayList<>();
        for (int x = minX - d; x <= maxX + d; x++) {
            for (int z = minZ - d; z <= maxZ + d; z++) {
                if (chebyshevToTrunk(trunk, x, z) == d) {
                    tiles.add(new BlockPos(x, y, z));
                }
            }
        }
        return tiles;
    }

    private static int chebyshevToTrunk(List<BlockPos> trunk, int x, int z) {
        int best = Integer.MAX_VALUE;
        for (BlockPos column : trunk) {
            best = Math.min(best, Math.max(Math.abs(x - column.getX()), Math.abs(z - column.getZ())));
        }
        return best;
    }

    /**
     * The straight (cardinal) ways out from a spot by the trunk, away from it: one for a spot
     * beside the trunk, two for one at its corner. Cardinal only, so the cleared way is one the
     * pathfinder can walk (it won't cut a diagonal corner past leaves).
     */
    private static List<Direction> outwardDirections(List<BlockPos> trunk, BlockPos spot) {
        BlockPos nearest = trunk.get(0);
        int nearestDist = Integer.MAX_VALUE;
        for (BlockPos column : trunk) {
            int dist = Math.max(Math.abs(spot.getX() - column.getX()), Math.abs(spot.getZ() - column.getZ()));
            if (dist < nearestDist) {
                nearest = column;
                nearestDist = dist;
            }
        }
        List<Direction> out = new ArrayList<>(2);
        int dx = Integer.signum(spot.getX() - nearest.getX());
        int dz = Integer.signum(spot.getZ() - nearest.getZ());
        if (dx != 0) {
            out.add(dx > 0 ? Direction.EAST : Direction.WEST);
        }
        if (dz != 0) {
            out.add(dz > 0 ? Direction.SOUTH : Direction.NORTH);
        }
        return out;
    }

    /**
     * A way in to {@code target} (a spot by the trunk that only leaves block) from outside the
     * leaves, going out from it in {@code out}: the first tile along that line the worker can
     * already stand on, with every tile between clearable. Null if there's more than leaves in the
     * way, or no spot within {@link #EXTRA_RINGS} tiles.
     */
    @Nullable
    private static TreeStand wayIn(Level level, BlockPos target, Direction out, Mob entity) {
        List<BlockPos> way = new ArrayList<>();
        way.add(target);
        for (int k = 1; k <= EXTRA_RINGS; k++) {
            BlockPos tile = target.relative(out, k);
            for (int dy : SLOPE_STEPS) {
                BlockPos spot = tile.above(dy);
                if (fits(level, spot, entity)) {
                    List<BlockPos> leaves = new ArrayList<>();
                    for (BlockPos step : way) {
                        leaves.addAll(leavesIn(level, step, entity));
                    }
                    return new TreeStand(spot, leaves);
                }
            }
            if (!fitsIfLeavesCleared(level, tile, entity)) {
                return null;
            }
            way.add(tile);
        }
        return null;
    }

    /** Whether the worker would fit on this tile once the natural leaves in its space are gone. */
    private static boolean fitsIfLeavesCleared(Level level, BlockPos pos, Mob entity) {
        if (!hasFloor(level, pos)) {
            return false;
        }
        BlockPos.MutableBlockPos space = new BlockPos.MutableBlockPos();
        int[] box = footprint(pos, entity);
        for (int x = box[0]; x <= box[1]; x++) {
            for (int z = box[2]; z <= box[3]; z++) {
                for (int y = 0; y < headroomFor(entity); y++) {
                    space.set(x, pos.getY() + y, z);
                    BlockState state = level.getBlockState(space);
                    if (!state.getCollisionShape(level, space).isEmpty() && !TreeDetector.isNaturalLeaf(state)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** The natural leaves in the space the worker would take up on this tile. */
    private static List<BlockPos> leavesIn(Level level, BlockPos pos, Mob entity) {
        List<BlockPos> leaves = new ArrayList<>();
        int[] box = footprint(pos, entity);
        for (int x = box[0]; x <= box[1]; x++) {
            for (int z = box[2]; z <= box[3]; z++) {
                for (int y = 0; y < headroomFor(entity); y++) {
                    BlockPos space = new BlockPos(x, pos.getY() + y, z);
                    if (TreeDetector.isNaturalLeaf(level.getBlockState(space))) {
                        leaves.add(space);
                    }
                }
            }
        }
        return leaves;
    }

    private static double distSqTo(Mob entity, BlockPos spot) {
        return entity.distanceToSqr(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
    }

    /** How many rings beyond the reach distance to look for a place to stand. */
    private static final int EXTRA_RINGS = 3;

    /**
     * How far from a job's block, across (the larger of x and z), the furthest block
     * {@link #standingPosFor} may look at for this worker is: a change further off can't change
     * where it stands (see {@link StandMemo}). The furthest is a tree's: its trunk is up to a block
     * from the job's, a ring beyond its stance's is tried, the way in through leaves from there is
     * up to {@link #EXTRA_RINGS} more, and the worker's body on that tile half its width more.
     * Other jobs stop at {@link #EXTRA_RINGS} beyond the stance's ring, and a body's half-width.
     * And one more to be sure.
     */
    static int standReach(Mob entity, WorkStance stance) {
        return stance.ringFor(entity) + EXTRA_RINGS + 3 + (int) Math.ceil(entity.getBbWidth() / 2.0);
    }
    /** Heights tried for each tile: level first, then one up and one down (slopes). */
    private static final int[] SLOPE_STEPS = {0, 1, -1};
    /**
     * Heights tried for each tile round a crystal: as {@link #SLOPE_STEPS}, then two down, as far
     * below its work as a worker reaches ({@link #WORK_HEIGHT_REACH}). Crystals grow on top of
     * other crystals' blocks (a gem formation) and hang from ceilings, out of reach of the ground
     * tiles one down. A boulder's top layers are mined from its lower blocks the same way, standing
     * on them (see Boulders.isMinable).
     */
    private static final int[] CRYSTAL_STEPS = {0, 1, -1, -2};

    /** The first of {@code tile}'s heights, in {@code dys} order, where {@code fits}; null if none. */
    @Nullable
    private static BlockPos firstHeight(BlockPos tile, int[] dys, Predicate<BlockPos> fits) {
        for (int dy : dys) {
            BlockPos spot = tile.above(dy);
            if (fits.test(spot)) {
                return spot;
            }
        }
        return null;
    }

    /** The tiles at Chebyshev distance {@code d} around {@code center}, cardinals first, on its Y. */
    private static java.util.List<BlockPos> ring(BlockPos center, int d) {
        java.util.List<BlockPos> tiles = new java.util.ArrayList<>(8 * d);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            tiles.add(center.relative(dir, d));
        }
        for (int dx = -d; dx <= d; dx++) {
            for (int dz = -d; dz <= d; dz++) {
                boolean onRing = Math.max(Math.abs(dx), Math.abs(dz)) == d;
                boolean cardinal = (dx == 0) != (dz == 0);
                if (onRing && !cardinal) {
                    tiles.add(center.offset(dx, 0, dz));
                }
            }
        }
        return tiles;
    }

    /** Blocks of clear space the worker needs above its feet: its hitbox height, rounded up. */
    public static int headroomFor(Mob entity) {
        return Math.max(1, (int) Math.ceil(entity.getBbHeight() - 1e-3));
    }

    /**
     * Whether the worker fits standing on this tile (the block its feet go in): there's a floor in
     * it, and room on that floor for its whole body, by its real hitbox and the blocks' real
     * shapes. It's the pathfinder's own test of a tile it's sent to (see WorkerPathfinder.fitsOn),
     * so the two agree on what a floor is. This used to go by whole blocks (a solid block under the
     * tile, empty ones in it): on a carpet, a few layers of snow or a trapdoor, where it stands in
     * the floor's own block, it chose the block above, which the pathfinder has no floor in, and
     * every job there was out of reach.
     */
    public static boolean fits(Level level, BlockPos pos, Mob entity) {
        return WorkerPathfinder.fitsOn(entity).test(pos);
    }

    private static boolean hasFloor(Level level, BlockPos pos) {
        return !level.getBlockState(pos.below())
                .getCollisionShape(level, pos.below())
                .isEmpty();
    }

    /** The columns the worker's hitbox covers centred on this tile: {minX, maxX, minZ, maxZ}. */
    private static int[] footprint(BlockPos pos, Mob entity) {
        double half = entity.getBbWidth() / 2.0;
        return new int[] {
            (int) Math.floor(pos.getX() + 0.5 - half),
            (int) Math.floor(pos.getX() + 0.5 + half - 1e-3),
            (int) Math.floor(pos.getZ() + 0.5 - half),
            (int) Math.floor(pos.getZ() + 0.5 + half - 1e-3)
        };
    }

    /**
     * Whether the job's block is a directional station (furnace, chest, ...): the worker has to be in
     * front of it. Anything else (a crop, a tree, ore) can be worked from anywhere near it.
     */
    public static boolean isDirectional(Level level, BlockPos targetPos) {
        return stationFacing(level, targetPos) != null;
    }

    /** The front-facing direction of a directional station block, or null if it isn't directional. */
    @Nullable
    private static Direction stationFacing(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        // Cocoa pods and apricorns face what they hang from (the log, the leaves): "in front" of
        // one is inside that block. Treated as stations, workers were sent to stand in the log.
        if (CropAdapter.isHangingFruit(state)) {
            return null;
        }
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        return null;
    }

    /** Feet + head space clear (no floor requirement) - i.e. not a wall blocking the lane. */
    private static boolean isPassable(Level level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above())
                        .getCollisionShape(level, pos.above())
                        .isEmpty();
    }

    /** A tile is standable if feet + head space (two blocks) are clear and there's a solid floor below. */
    public static boolean isStandable(Level level, BlockPos pos) {
        return isStandable(level, pos, 2);
    }

    /** A tile is standable if {@code headroom} blocks from the feet up are clear and the floor is solid. */
    public static boolean isStandable(Level level, BlockPos pos, int headroom) {
        if (level.getBlockState(pos.below())
                .getCollisionShape(level, pos.below())
                .isEmpty()) {
            return false;
        }
        for (int i = 0; i < headroom; i++) {
            BlockPos space = pos.above(i);
            if (!level.getBlockState(space).getCollisionShape(level, space).isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
