package dev.dayswork.ai.path;

import com.cobblemon.mod.common.entity.OmniPathingEntity;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Flies workers that can fly (Cobblemon's {@link OmniPathingEntity#canFly}) to their jobs: a trip
 * further than {@link #FLY_DISTANCE}, one {@link #FLY_UP} or more higher up (onto a pillar, a
 * tree's leaves), or one there's no walking to, with open sky over both ends. It takes off at a
 * slant, flies over what's on the straight way across with room to spare, and comes down at a
 * slant onto its tile ({@link FlightProfile}). No path to plan: the sky above the ground the
 * heightmap shows is clear by definition, which also makes a flight cheaper than a walk. Under a
 * roof, or with a ceiling on the way up, it walks.
 *
 * <p>Steered through its move control, which Cobblemon flies it by while it's flying. One that
 * hasn't got there in good time (something it can't see in the heightmap, like a glass roof it's
 * below, or being knocked about) lands and walks.
 *
 * <p>Server thread only, like the rest of the worker AI.
 */
public final class WorkerFlight {
    private WorkerFlight() {}

    /** Trips further than this (across, in blocks) are flown, not walked. */
    static final double FLY_DISTANCE = 8.0;
    /** Jobs this much higher up than its feet (in blocks) or more are flown to, however near. */
    private static final int FLY_UP = 2;
    /** How near above its tile it is when it lands. */
    private static final double LANDING_HEIGHT = 0.6;
    /** How near its tile it is, across, when it comes down. */
    private static final double OVER_IT = 0.5;
    /** Allowance for a flight, on top of the time the distance takes at {@link #BLOCKS_PER_TICK}. */
    private static final int SPARE_TICKS = 100;
    /** The furthest apart (across, in blocks) the steps are that the way is looked at, for how high to fly. */
    private static final double STEP = 0.25;
    /** The slowest a flight is expected to go (blocks a tick), for how long it's given. */
    private static final double BLOCKS_PER_TICK = 0.1;

    /** How many ticks climbing without getting higher end the climb (something's holding it back). */
    private static final int CLIMB_STALL_TICKS = 10;
    /** The least a tick's climb (in blocks) that counts as getting higher. */
    private static final double CLIMBED = 0.02;

    /** A flight under way: where to, how high along the way, when it's given up on, and how its climb is going. */
    private static final class Flight {
        final BlockPos goal;
        final FlightProfile profile;
        final long giveUpAt;
        // Where it was a tick ago, how many ticks in a row it's climbed without getting higher, and
        // the highest it got meanwhile
        double lastY = Double.NaN;
        int stalled;
        double stallTop = Double.NEGATIVE_INFINITY;
        // It flies no higher than this: where a climb stalled (held back by something the heightmap doesn't show)
        double ceiling = Double.POSITIVE_INFINITY;
        // How fast it's flown (as flyTo was last asked): it comes down as fast
        double speed;

        Flight(BlockPos goal, FlightProfile profile, long giveUpAt) {
            this.goal = goal;
            this.profile = profile;
            this.giveUpAt = giveUpAt;
        }
    }

    /** A mob coming down where it is, its flight over: how fast, and when it's given up on (it drops). */
    private record Landing(double speed, long giveUpAt) {}

    private static final Map<Mob, Flight> FLIGHTS = new WeakHashMap<>();
    private static final Map<Mob, Landing> LANDINGS = new WeakHashMap<>();
    // Goals a flight to was given up on (it walks there instead), until it heads somewhere else
    private static final Map<Mob, BlockPos> GROUNDED = new WeakHashMap<>();

    /** Whether this mob can fly at all, as Cobblemon has it. */
    public static boolean canFly(Mob mob) {
        return mob instanceof OmniPathingEntity pather && pather.canFly() && !mob.isPassenger();
    }

    /**
     * Whether {@code goal} (a tile to stand on) is a trip to fly rather than walk: far across, or
     * higher up than a step. No looking for a walk up there first: what goes up two blocks or more
     * so near is mostly no walk at all (a tree's top, a pillar), and finding that out searches its
     * whole budget.
     */
    public static boolean isWorthFlying(Mob mob, BlockPos goal) {
        double dx = goal.getX() + 0.5 - mob.getX();
        double dz = goal.getZ() + 0.5 - mob.getZ();
        return dx * dx + dz * dz > FLY_DISTANCE * FLY_DISTANCE || goal.getY() - feet(mob) >= FLY_UP;
    }

    /**
     * Where its feet are, rounded up: on farmland (or a slab) they're inside the top of the block it
     * stands on, which is the heightmap's block, not under it.
     */
    private static int feet(Mob mob) {
        return (int) Math.ceil(mob.getY() - 1.0e-3);
    }

    /**
     * Whether it can fly from where it is to stand on {@code goal}: it flies, nothing's over it or
     * the tile (it goes up and comes down straight), and it hasn't just given up flying there.
     */
    public static boolean canFlyTo(Mob mob, BlockPos goal) {
        if (!canFly(mob) || goal.equals(GROUNDED.get(mob))) {
            return false;
        }
        Level level = mob.level();
        return skyAbove(level, mob.getBlockX(), feet(mob), mob.getBlockZ())
                && skyAbove(level, goal.getX(), goal.getY(), goal.getZ());
    }

    /** Whether nothing that blocks movement is above height {@code y} at this column. */
    private static boolean skyAbove(Level level, int x, int y, int z) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) <= y;
    }

    /** Whether it's flying to a job right now. */
    public static boolean isFlying(Mob mob) {
        return FLIGHTS.containsKey(mob);
    }

    /** Whether it's on its way to {@code goal} by air right now. */
    public static boolean isFlyingTo(Mob mob, BlockPos goal) {
        Flight flight = FLIGHTS.get(mob);
        return flight != null && flight.goal.equals(goal);
    }

    /**
     * Fly the mob a tick nearer standing on {@code goal}, taking off if it's not in the air yet.
     * Returns false once it's landed there, or has given up (it walks from there).
     */
    public static boolean flyTo(Mob mob, BlockPos goal, double speed) {
        if (!(mob instanceof OmniPathingEntity pather)) {
            return false;
        }
        long now = mob.level().getGameTime();
        Flight flight = FLIGHTS.get(mob);
        if (flight == null || !flight.goal.equals(goal)) {
            FlightProfile profile = profile(mob, goal);
            flight = new Flight(goal.immutable(), profile, now + allowance(mob, goal, profile));
            FLIGHTS.put(mob, flight);
            mob.getNavigation().stop();
        }
        flight.speed = speed;
        LANDINGS.remove(mob); // off again before it was down
        if (now > flight.giveUpAt) {
            GROUNDED.put(mob, flight.goal);
            land(mob);
            return false;
        }
        // Nothing else steers it meanwhile: Cobblemon's own AI gives it somewhere to walk now and then
        // (as WorkerNavigator sees off for a walk), and its navigation, following that, pulls it down
        if (mob.getNavigation().isInProgress()) {
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getNavigation().stop();
        }
        if (!pather.isFlying()) {
            pather.setFlying(true);
        }

        double goalX = goal.getX() + 0.5;
        double goalZ = goal.getZ() + 0.5;
        double dx = goalX - mob.getX();
        double dz = goalZ - mob.getZ();
        double across = Math.sqrt(dx * dx + dz * dz);
        if (across <= OVER_IT) {
            if (mob.getY() - goal.getY() <= LANDING_HEIGHT) {
                FLIGHTS.remove(mob);
                pather.setFlying(false);
                return false;
            }
            mob.getMoveControl().setWantedPosition(goalX, goal.getY(), goalZ, speed);
            return true;
        }
        // A little way ahead towards its tile, as high as the way is there: Cobblemon flies it
        // straight at that, so it climbs and comes down at a slant
        double[] aim = flight.profile.aim(flight.profile.length() - across, mob.getY(), flight.ceiling);
        double ahead = Math.min(aim[0], across);
        watchClimb(flight, mob.getY(), aim[1]);
        mob.getMoveControl()
                .setWantedPosition(mob.getX() + dx / across * ahead, aim[1], mob.getZ() + dz / across * ahead, speed);
        return true;
    }

    /**
     * Note how its climb towards {@code wantedY} is going. One that stops getting higher (held back
     * by something the heightmap doesn't show) flies no higher than the highest it got for the rest
     * of the flight: not where it's sunk to since, which lower each time would end up below what
     * it's flying over.
     */
    private static void watchClimb(Flight flight, double y, double wantedY) {
        boolean climbing = wantedY > y + 0.5 && flight.ceiling == Double.POSITIVE_INFINITY;
        if (!climbing || Double.isNaN(flight.lastY) || y > flight.lastY + CLIMBED) {
            flight.stalled = 0;
            flight.stallTop = y;
        } else {
            flight.stalled++;
            flight.stallTop = Math.max(flight.stallTop, y);
            if (flight.stalled >= CLIMB_STALL_TICKS) {
                flight.ceiling = flight.stallTop;
            }
        }
        flight.lastY = y;
    }

    /**
     * Bring it down where it is (it's done with flying there), and forget the flight. Up in the air
     * (its job went mid-flight, or it gave the flight up), it flies down, a tick at a time (see
     * {@link #comeDown}): just no longer flying, it dropped from as high as it was, which hurt it.
     */
    public static void land(Mob mob) {
        Flight flight = FLIGHTS.remove(mob);
        if (LANDINGS.containsKey(mob) || !(mob instanceof OmniPathingEntity pather) || !pather.isFlying()) {
            return;
        }
        double drop = mob.getY() - groundBelow(mob);
        if (flight != null && !mob.onGround() && drop > LANDING_HEIGHT) {
            long giveUpAt = mob.level().getGameTime() + SPARE_TICKS + (long) (drop / BLOCKS_PER_TICK);
            LANDINGS.put(mob, new Landing(flight.speed, giveUpAt));
            return;
        }
        pather.setFlying(false);
    }

    /** Whether it's on its way down from a flight it's done with (see {@link #land}). */
    public static boolean isComingDown(Mob mob) {
        return LANDINGS.containsKey(mob);
    }

    /**
     * Fly a mob that's coming down (see {@link #land}) a tick nearer the ground straight below it,
     * until it's there. Called every tick, whatever else it's doing; does nothing for any other mob.
     */
    public static void comeDown(Mob mob) {
        Landing landing = LANDINGS.get(mob);
        if (landing == null) {
            return;
        }
        if (!(mob instanceof OmniPathingEntity pather) || !pather.isFlying()) {
            LANDINGS.remove(mob); // something else has landed it
            return;
        }
        double ground = groundBelow(mob);
        if (mob.onGround()
                || mob.getY() - ground <= LANDING_HEIGHT
                || mob.level().getGameTime() > landing.giveUpAt()) {
            LANDINGS.remove(mob);
            pather.setFlying(false);
            return;
        }
        // Nothing else steers it meanwhile (as in flyTo)
        if (mob.getNavigation().isInProgress()) {
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getNavigation().stop();
        }
        mob.getMoveControl().setWantedPosition(mob.getX(), ground, mob.getZ(), landing.speed());
    }

    /** The top of the ground straight below the mob: it flies with nothing over it. */
    private static double groundBelow(Mob mob) {
        return mob.level().getHeight(Heightmap.Types.MOTION_BLOCKING, mob.getBlockX(), mob.getBlockZ());
    }

    /** Forget its flight and any goal it gave up flying to (it's done with the job). */
    public static void forget(Mob mob) {
        land(mob);
        GROUNDED.remove(mob);
    }

    /**
     * How high to fly from where the mob is to {@code goal}, along the straight way across: at each
     * of even steps {@link #STEP} or less apart, the highest top of the ground its body passes over
     * on the way to the step before and after. Only under its body: anything a block beside the way
     * (the chest beside its tile, say) kept it up over its tile, and it came straight down from there.
     */
    private static FlightProfile profile(Mob mob, BlockPos goal) {
        Level level = mob.level();
        double fromX = mob.getX();
        double fromZ = mob.getZ();
        double toX = goal.getX() + 0.5;
        double toZ = goal.getZ() + 0.5;
        double length = Math.sqrt((toX - fromX) * (toX - fromX) + (toZ - fromZ) * (toZ - fromZ));
        int steps = Math.max(1, (int) Math.ceil(length / STEP));
        double half = mob.getBbWidth() / 2.0 - 1.0e-3;
        int[] tops = new int[steps + 1];
        Arrays.fill(tops, Integer.MIN_VALUE);
        for (int i = 0; i < steps; i++) {
            double x0 = fromX + (toX - fromX) * i / steps;
            double z0 = fromZ + (toZ - fromZ) * i / steps;
            double x1 = fromX + (toX - fromX) * (i + 1) / steps;
            double z1 = fromZ + (toZ - fromZ) * (i + 1) / steps;
            // Every block its body is over, from this step to the next
            int top = Integer.MIN_VALUE;
            for (int x = Mth.floor(Math.min(x0, x1) - half); x <= Mth.floor(Math.max(x0, x1) + half); x++) {
                for (int z = Mth.floor(Math.min(z0, z1) - half); z <= Mth.floor(Math.max(z0, z1) + half); z++) {
                    top = Math.max(top, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
                }
            }
            tops[i] = Math.max(tops[i], top);
            tops[i + 1] = Math.max(tops[i + 1], top);
        }
        // It lands on its tile
        tops[steps] = Math.max(tops[steps], goal.getY());
        return FlightProfile.over(tops, length);
    }

    /** How long a flight there is given: up, across and down, at the slowest it's expected to go. */
    private static long allowance(Mob mob, BlockPos goal, FlightProfile profile) {
        double peak = profile.peak();
        double upAndDown = Math.abs(peak - mob.getY()) + Math.abs(peak - goal.getY());
        return SPARE_TICKS + (long) ((profile.length() + upAndDown) / BLOCKS_PER_TICK);
    }
}
