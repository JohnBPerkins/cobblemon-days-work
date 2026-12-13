package dev.dayswork.ai.path;

import com.cobblemon.mod.common.entity.OmniPathingEntity;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Flies workers that can fly (Cobblemon's {@link OmniPathingEntity#canFly}) to their jobs: a trip
 * further than {@link #FLY_DISTANCE}, one {@link #FLY_UP} or more higher up or lower down (onto
 * a pillar, a tree's leaves, and back down), one there's no walking to, or any trip for one that's
 * up in the air already. No path to search for: the sky above the ground the heightmap shows is
 * clear by definition, which also makes a flight cheaper than a walk. It flies between open sky
 * and open sky: for a tile with something over it (a chest under a roof) it comes down on the
 * nearest tile with none that it can walk on from, and walks the rest; under something itself, it
 * walks out to the nearest tile with none first, and takes off there. With no such tile near, it
 * walks.
 *
 * <p>How it flies, so it looks like something flying and not something moved about:
 * <ul>
 *   <li>Its way across is a {@link FlightRoute}: straight to its tile where there's room to climb
 *       away and to come in like that, and otherwise out the nearest way that's clear and in from
 *       the nearest side that is (a fence between it and a chest's tile has it turn in alongside
 *       the fence, not come down behind it). Between those it goes round what's less flying to go
 *       round than up over and down again (a lamp post, a tree; see {@link FlightDetour}).
 *   <li>Its way up and down along that is a {@link FlightProfile}: a climb, level flight with
 *       room to spare, and a way down that levels off as it lands. Each tick it heads for the
 *       height the profile has a little way ahead.
 *   <li>It speeds up from a standstill, slows as it comes in, and touches down on its tile: the
 *       flying's over when it's on the ground there, not dropped from above it.
 *   <li>In the air it turns only so sharply for its speed, and slows for a sharp turn: sent
 *       somewhere else it banks round to it. On the ground it turns to face the way first.
 *   <li>It looks at the ground just ahead the way it's turning (a turn takes it off the way its
 *       profile is over), and climbs over what's there before it gets to it. Something there
 *       that's higher than its way goes is beside its way, not on it: it slows and turns back
 *       onto its way, and doesn't climb over that.
 *   <li>Done with a flight while it's up (its job's done from the air, like a pickup, or gone),
 *       it flies on down to the ground ahead; given another job meanwhile it flies on to that.
 * </ul>
 *
 * <p>Steered through its move control, which Cobblemon flies it by while it's flying: straight at
 * a point, at its movement speed times the speed asked for, with no momentum of its own. So it's
 * given a point a little way off in the direction to go, and how fast to go as that speed. One
 * that hasn't got there in good time (something it can't see in the heightmap, or being knocked
 * about) lands and walks.
 *
 * <p>Server thread only, like the rest of the worker AI.
 */
public final class WorkerFlight {
    private WorkerFlight() {}

    /** Trips further than this (across, in blocks) are flown, not walked. */
    static final double FLY_DISTANCE = 8.0;
    /** Jobs this much higher up or lower down than its feet (in blocks) or more are flown to, however near. */
    private static final int FLY_UP = 2;
    /** How near its tile's middle it is, across, when it comes down onto it. */
    private static final double OVER_IT = 0.35;
    /** How near above where it lands it counts as down. */
    private static final double TOUCHED_DOWN = 0.05;
    /** Allowance for a flight, on top of the time the distance takes at {@link #BLOCKS_PER_TICK}. */
    private static final int SPARE_TICKS = 100;
    /** The slowest a flight is expected to go (blocks a tick), for how long it's given. */
    private static final double BLOCKS_PER_TICK = 0.1;
    /** The furthest apart (across, in blocks) the steps are that the way is looked at, for how high to fly. */
    private static final double STEP = 0.25;

    // Its way across
    /** How far (across, in blocks) it climbs away in a straight line. */
    private static final double RUN = 3.0;
    /** How far (across, in blocks) it comes in to land in a straight line. */
    private static final double RUN_IN = 5.0;
    /** The other ways out and in looked at when straight isn't clear, nearest first: how far round (radians). */
    private static final double[] TURNS = {Math.PI / 4, -Math.PI / 4, Math.PI / 2, -Math.PI / 2};
    /** How far on along its way (across, in blocks) the point it's steered for is. */
    private static final double LEAD = 1.5;
    /** The nearest ahead (across, in blocks) one that's done with flying lands. */
    private static final double LANDS_AHEAD = 1.5;
    /** The furthest ahead (across, in blocks) one that's done with flying lands. */
    private static final double LANDS_WITHIN = 6.0;

    // How fast it goes, as a share of its full speed (its throttle)
    /** The least of its speed it flies at: what it takes off and touches down at. */
    private static final double SLOWEST = 0.3;
    /** The share of its speed it creeps at while it turns to face the way, before it takes off. */
    private static final double TURNING = 0.1;
    /** How far off the way (degrees) it can be facing to take off. */
    private static final double FACING = 60.0;
    /** How much of its speed it gains a tick: full speed in about half a second. */
    private static final double SPEEDS_UP = 0.06;
    /** How much of its speed it can lose a tick. */
    private static final double SLOWS_DOWN = 0.15;
    /** How much more of its speed it flies at for each block (across) it has left to its tile. */
    private static final double FASTER_OUT = 0.22;
    /** How fast it comes down the last of the way straight onto its tile, for each block it's above it. */
    private static final double FASTER_UP = 0.8;

    // Turning in the air
    /** A turn up to this (radians) costs it no speed. */
    private static final double EASY_TURN = 0.35;
    /** A turn this much (radians) or more has it down to {@link #SLOWEST}. */
    private static final double HARD_TURN = 2.0;
    /** How hard it can turn: blocks a tick it can change its sideways speed by, so slower turns tighter. */
    private static final double TURN_PULL = 0.04;
    /** The most it turns in a tick (radians), however slow. */
    private static final double SHARPEST_TURN = 0.7;
    /** Flying slower than this (blocks a tick) it's as good as still, for which way it's going. */
    private static final double MOVING = 0.05;

    // What it's told to do
    /** How far ahead (across, in blocks) the height it heads for is. */
    private static final double AIM_AHEAD = 0.75;
    /** How much steeper or less steep (blocks up a block across) it can head in a tick. */
    private static final double PITCHES = 0.25;
    /** How far off the point it's sent towards is. */
    private static final double FAR = 2.0;
    /**
     * Cobblemon's move control flies it at a point this much higher than the one it's given (so a
     * swimmer gets out of water): taken off again here.
     */
    private static final double RISE_BIAS = 0.05;
    /** How far ahead the way it's turning (across, in blocks) it looks at the ground, past where it'll be next. */
    private static final double[] LOOKS_AHEAD = {0.6, 1.2};
    /** How far apart (across, in blocks) the points it works out its turning ahead by are. */
    private static final double LOOK_STEP = 0.15;
    /** How much higher than its way goes somewhere (in blocks) something there is, to be beside its way and not on it. */
    private static final double BESIDE_ITS_WAY = 0.1;

    /** How far over its tile's floor (blocks) it may come to rest and be down: on a slab or a carpet there, say. */
    private static final double RESTING = 0.5;
    /** How near its tile's middle, across, is on it: no nearer to get. */
    private static final double ON_ITS_MIDDLE = 0.05;

    /** How many ticks climbing without getting higher end the climb (something's holding it back). */
    private static final int CLIMB_STALL_TICKS = 10;
    /** The least a tick's climb (in blocks) that counts as getting higher. */
    private static final double CLIMBED = 0.01;
    /** How steeply up it's headed (blocks up a block gone) for it to count as climbing. */
    private static final double CLIMBING = 0.3;
    /** A hair over the floor a body stands on: from where up it has to be clear to rise. */
    private static final double OFF_THE_FLOOR = 1.0e-2;
    /** How long (ticks) it's given to walk out from under something to where it takes off. */
    private static final int WALK_OUT_TICKS = 200;
    /** How long (ticks) where it comes down for a tile, or takes off from one, is remembered: blocks change. */
    private static final int REMEMBERED_TICKS = 100;
    /** How many tiles' are remembered for a mob at once. */
    private static final int REMEMBERED_TILES = 8;
    /** How far (blocks) it may go from where nowhere near was found to take off, before it's looked for again. */
    private static final int NOWHERE_NEAR = 3;

    /** A flight under way: where to, which way, when it's given up on, and how it's flying. */
    private static final class Flight {
        BlockPos goal;
        // Whether it's set off (it has a way to fly), and until it has, where it takes off from out
        // from under what's over it, if it has to, and whether that's for its caller to walk it to
        boolean away;

        @Nullable
        BlockPos takesOffAt;

        @Nullable
        BlockPos walksOutTo;
        // The middle of the tile it comes down on, and the top of what it lands on there
        double goalX;
        double goalZ;
        double landY;
        // Its way across, how far along that it's got, and how high to be along it
        FlightRoute route;
        double gone;
        FlightProfile profile;
        long giveUpAt;
        // How fast it's flown (as flyTo was last asked): the speed its throttle is a share of
        double pace;
        double throttle;
        // Where it was a tick ago
        boolean flown;
        double lastX;
        double lastY;
        double lastZ;
        // Which way it's headed (across), once it is, and how steeply (blocks up a block across)
        boolean headed;
        double headX;
        double headZ;
        double slope;
        // Whether it was sent upwards last tick, how many ticks in a row that got it no higher, and
        // the highest it got meanwhile
        boolean climbing;
        int stalled;
        double stallTop;
        // It flies no higher than this: where a climb stalled (held back by something the heightmap doesn't show)
        double ceiling = Double.POSITIVE_INFINITY;
    }

    private static final Map<Mob, Flight> FLIGHTS = new WeakHashMap<>();
    // Flights done with, up in the air: on their way down to somewhere to land (see land)
    private static final Map<Mob, Flight> LANDINGS = new WeakHashMap<>();
    // Goals a flight to was given up on (it walks there instead), until it heads somewhere else
    private static final Map<Mob, BlockPos> GROUNDED = new WeakHashMap<>();

    /** A tile found near {@code of} (to come down on for it, or to take off from): null if none was. */
    private record Nearby(BlockPos of, @Nullable BlockPos tile, long until) {}

    // Where flights to tiles with something over them come down, by tile, and where a mob under
    // something takes off: as last worked out, for a while
    private static final Map<Mob, Map<BlockPos, Nearby>> LANDS_AT = new WeakHashMap<>();
    private static final Map<Mob, Nearby> TAKES_OFF_AT = new WeakHashMap<>();

    /** Whether this mob can fly at all, as Cobblemon has it. */
    public static boolean canFly(Mob mob) {
        return mob instanceof OmniPathingEntity pather && pather.canFly() && !mob.isPassenger();
    }

    /**
     * Whether {@code goal} (a tile to stand on) is a trip to fly rather than walk: one it can fly
     * ({@link #canFlyTo}) that's far across, or higher up or lower down than a step, from where
     * it is to where it would come down as well as to the tile (come down by a roofed tile, it
     * walks the rest). No looking for a walk there first: what goes up two blocks or more so near
     * is mostly no walk at all (a tree's top, a pillar), and finding that out searches its whole
     * budget; and the walk down from one, which Cobblemon flies it along from point to point, is
     * straight down.
     */
    public static boolean isWorthFlying(Mob mob, BlockPos goal) {
        if (!isFarOrHigh(mob, goal)) {
            return false;
        }
        BlockPos landing = landsAt(mob, goal);
        return landing != null && (landing.equals(goal) || isFarOrHigh(mob, landing));
    }

    private static boolean isFarOrHigh(Mob mob, BlockPos tile) {
        double dx = tile.getX() + 0.5 - mob.getX();
        double dz = tile.getZ() + 0.5 - mob.getZ();
        return dx * dx + dz * dz > FLY_DISTANCE * FLY_DISTANCE || Math.abs(tile.getY() - feet(mob)) >= FLY_UP;
    }

    /**
     * Where its feet are, rounded up: on farmland (or a slab) they're inside the top of the block it
     * stands on, which is the heightmap's block, not under it.
     */
    private static int feet(Mob mob) {
        return (int) Math.ceil(mob.getY() - 1.0e-3);
    }

    /** The tile it's on (or over). */
    private static BlockPos tileOf(Mob mob) {
        return new BlockPos(mob.getBlockX(), feet(mob), mob.getBlockZ());
    }

    /** Whether it can fly from where it is to stand on {@code goal} (see {@link #landsAt}). */
    public static boolean canFlyTo(Mob mob, BlockPos goal) {
        return landsAt(mob, goal) != null;
    }

    /**
     * Where a flight of the mob's to stand on {@code goal} comes down: on {@code goal}, with open
     * sky over it, else on the nearest tile with, that it can walk on to {@code goal} from (for a
     * chest under a roof, outside the door). Null if it can't fly there: it doesn't fly, it's
     * under something with no walking out from under it, there's no such tile, it's stood on
     * that tile already (it walks from there), or it's just given up flying there.
     */
    @Nullable
    public static BlockPos landsAt(Mob mob, BlockPos goal) {
        if (!canFly(mob) || goal.equals(GROUNDED.get(mob)) || takesOffAt(mob) == null) {
            return null;
        }
        Level level = mob.level();
        if (topUnder(level, goal.getX() + 0.5, goal.getZ() + 0.5, half(mob)) <= goal.getY()) {
            return goal; // nothing higher round it: no need to look
        }
        long now = level.getGameTime();
        Map<BlockPos, Nearby> known = LANDS_AT.computeIfAbsent(mob, m -> new HashMap<>());
        Nearby nearby = known.get(goal);
        if (nearby == null || now > nearby.until) {
            if (known.size() >= REMEMBERED_TILES) {
                known.clear();
            }
            // One that doesn't walk (Cobblemon flies it wherever it goes) has no walking on from
            // anywhere: come down near its tile, it was flown off for it again, and back, over and over
            BlockPos tile = walks(mob)
                    ? WorkerPathfinder.nearestToWalkFrom(mob, goal, place -> canRiseFrom(mob, place))
                    : canRiseFrom(mob, Vec3.atBottomCenterOf(goal)) ? goal : null;
            nearby = new Nearby(goal.immutable(), tile, now + REMEMBERED_TICKS);
            known.put(nearby.of, nearby);
        }
        BlockPos tile = nearby.tile;
        return tile == null || (mob.onGround() && tile.equals(tileOf(mob))) ? null : tile;
    }

    /**
     * Where it takes off: where it is, with open sky over it, else the nearest tile with, that it
     * can walk to. Null if there's none near.
     */
    @Nullable
    private static BlockPos takesOffAt(Mob mob) {
        BlockPos here = tileOf(mob);
        if (canRiseFrom(mob, mob.position())) {
            return here;
        }
        long now = mob.level().getGameTime();
        Nearby nearby = TAKES_OFF_AT.get(mob);
        // Nowhere within some way of where it was is nowhere near where it's got to since, either
        boolean stillGood = nearby != null
                && now <= nearby.until
                && (nearby.tile == null ? nearby.of.distManhattan(here) <= NOWHERE_NEAR : nearby.of.equals(here));
        if (!stillGood) {
            BlockPos tile = walks(mob) ? WorkerPathfinder.nearestToWalkTo(mob, place -> canRiseFrom(mob, place)) : null;
            nearby = new Nearby(here, tile, now + REMEMBERED_TICKS);
            TAKES_OFF_AT.put(mob, nearby);
        }
        return nearby.tile;
    }

    /** Whether it walks where it doesn't fly: its walks are planned (see WorkerPathfinder), not flown by Cobblemon. */
    private static boolean walks(Mob mob) {
        return mob instanceof OmniPathingEntity pather && pather.canWalk();
    }

    /**
     * Whether the mob's body, stood at {@code place}, has open sky over it: it could rise straight
     * up from there to over everything round it. All of its body, not just its middle: taking off
     * from the first block out from under a roof, half of it was still under the eave, and it
     * rose into that and no further. What's beside it and no higher than its feet, or higher but
     * not over it (a fence by its side), isn't in its way.
     */
    private static boolean canRiseFrom(Mob mob, Vec3 place) {
        Level level = mob.level();
        double half = half(mob);
        double top = topUnder(level, place.x, place.z, half);
        if (top <= place.y + OFF_THE_FLOOR) {
            return true;
        }
        return level.noBlockCollision(
                mob,
                new AABB(
                        place.x - half,
                        place.y + OFF_THE_FLOOR,
                        place.z - half,
                        place.x + half,
                        top + mob.getBbHeight(),
                        place.z + half));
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
     * Whether it's up in the air: flying to a job (set off, not still walking out to where it takes
     * off), on its way down from one, or flown off the ground by Cobblemon (wandering, or along a
     * walk that's through the air).
     */
    public static boolean isAloft(Mob mob) {
        Flight flight = FLIGHTS.get(mob);
        return (flight != null && flight.away)
                || LANDINGS.containsKey(mob)
                || (mob instanceof OmniPathingEntity pather && pather.isFlying() && !mob.onGround());
    }

    /**
     * Fly the mob a tick nearer standing on {@code goal}, taking off if it's not in the air yet.
     * Returns false once it's landed (there, or where it walks on from, see {@link #landsAt}), or
     * has given up (it walks from there). True with {@link #walksOutTo} not null while it has to
     * walk out from under something before it can take off: the walking is the caller's.
     */
    public static boolean flyTo(Mob mob, BlockPos goal, double speed) {
        if (!(mob instanceof OmniPathingEntity pather)) {
            return false;
        }
        long now = mob.level().getGameTime();
        Flight flight = FLIGHTS.get(mob);
        if (flight == null) {
            // Off again before it was down, it flies on as it was flying
            flight = LANDINGS.remove(mob);
            if (flight == null) {
                flight = new Flight();
            }
            flight.goal = null;
            FLIGHTS.put(mob, flight);
            mob.getNavigation().stop();
        }
        if (!goal.equals(flight.goal)) {
            flight.goal = goal.immutable();
            flight.away = false;
            flight.takesOffAt = null;
            flight.walksOutTo = null;
            flight.giveUpAt = now + WALK_OUT_TICKS;
        }
        flight.pace = speed;
        if (now > flight.giveUpAt) {
            giveUp(mob);
            return false;
        }
        if (!flight.away) {
            if (!canRiseFrom(mob, mob.position())) {
                // On foot first, out from under what's over it
                if (flight.takesOffAt == null) {
                    flight.takesOffAt = takesOffAt(mob);
                }
                BlockPos out = flight.takesOffAt;
                if (out == null) {
                    giveUp(mob);
                    return false;
                }
                if (out.equals(tileOf(mob))) {
                    // On the tile, not all of it out from under yet: the last of the way, to its middle
                    flight.walksOutTo = null;
                    mob.getNavigation().stop();
                    mob.getMoveControl().setWantedPosition(out.getX() + 0.5, mob.getY(), out.getZ() + 0.5, speed);
                } else {
                    flight.walksOutTo = out;
                }
                return true;
            }
            flight.walksOutTo = null;
            BlockPos landing = landsAt(mob, goal);
            if (landing == null) {
                giveUp(mob);
                return false;
            }
            headFor(mob, flight, landing, now);
            flight.away = true;
        }
        if (!fly(mob, pather, flight)) {
            FLIGHTS.remove(mob);
            return false;
        }
        return true;
    }

    /**
     * Where the mob is to walk to before its flight can take off: out from under what's over it.
     * Null if it's not flying anywhere, or it's set off.
     */
    @Nullable
    public static BlockPos walksOutTo(Mob mob) {
        Flight flight = FLIGHTS.get(mob);
        return flight == null ? null : flight.walksOutTo;
    }

    /**
     * Give up the flight it's on (it hasn't got there in good time, or there's no walking out to
     * where it would take off): it comes down, and walks there instead, until it heads somewhere
     * else.
     */
    public static void giveUp(Mob mob) {
        Flight flight = FLIGHTS.get(mob);
        if (flight == null) {
            return;
        }
        GROUNDED.put(mob, flight.goal);
        // Straight down: there's no getting on the way it was going
        flight.headed = false;
        land(mob);
    }

    /**
     * Send a flight (new, or under way to somewhere else) to come down on {@code tile}, from where
     * the mob is.
     */
    private static void headFor(Mob mob, Flight flight, BlockPos tile, long now) {
        Level level = mob.level();
        double half = half(mob);
        flight.goalX = tile.getX() + 0.5;
        flight.goalZ = tile.getZ() + 0.5;
        // Its tile's own floor: lower than the tile if that's farmland, or a slab
        flight.landY = Mth.clamp(topUnder(level, flight.goalX, flight.goalZ, half), tile.getY() - 1.0, tile.getY());
        flight.route = route(mob, flight, half);
        flight.gone = 0;
        flight.profile = profile(mob, flight, flight.route);
        double peak = flight.profile.peak();
        double upAndDown = Math.abs(peak - mob.getY()) + Math.abs(peak - flight.landY);
        flight.giveUpAt = now + SPARE_TICKS + (long) ((flight.route.length() + upAndDown) / BLOCKS_PER_TICK);
        flight.climbing = false;
        flight.stalled = 0;
        flight.ceiling = Double.POSITIVE_INFINITY;
    }

    /**
     * The way across from where the mob is to its flight's tile: straight there, unless it's far
     * enough to turn on the way and what's just ahead of it (taking off) or just before its tile
     * (as far out as {@link #RUN_IN}, or as it is, if it's nearer) is in the way of a climb or a
     * landing as it likes them. Then it's by way of a point
     * a little way out the nearest way round that is clear, at either end; straight after all
     * where no way is. Between those it goes round what's less flying to go round than over (see
     * {@link FlightDetour}): a lamp post, not a wall.
     */
    private static FlightRoute route(Mob mob, Flight flight, double half) {
        Level level = mob.level();
        double fromX = mob.getX();
        double fromZ = mob.getZ();
        double toX = flight.goalX;
        double toZ = flight.goalZ;
        double[] xs = new double[4 + FlightDetour.MOST_TURNS];
        double[] zs = new double[xs.length];
        xs[0] = fromX;
        zs[0] = fromZ;
        xs[1] = toX;
        zs[1] = toZ;
        double across = Math.hypot(toX - fromX, toZ - fromZ);
        if (across < RUN) {
            return new FlightRoute(xs, zs, 2);
        }
        // Where it turns in to land, if it does: out from its tile, round from straight back the way it comes
        double landY = flight.landY;
        double runIn = Math.min(RUN_IN, across);
        double backX = (fromX - toX) / across;
        double backZ = (fromZ - toZ) / across;
        double roundIn =
                turn(mob, flight, toX, toZ, backX, backZ, runIn, tops -> FlightProfile.landsOver(tops, STEP, landY));
        double nextX = toX + turnedX(backX, backZ, roundIn) * (roundIn == 0 ? 0 : runIn);
        double nextZ = toZ + turnedZ(backX, backZ, roundIn) * (roundIn == 0 ? 0 : runIn);
        int points = 1;
        // Where it turns after it's climbed away, if it does: out from where it is, round from straight on
        double next = Math.hypot(nextX - fromX, nextZ - fromZ);
        if (mob.onGround() && next >= 2 * RUN) {
            double startY = mob.getY();
            double onX = (nextX - fromX) / next;
            double onZ = (nextZ - fromZ) / next;
            double roundOut = turn(
                    mob, flight, fromX, fromZ, onX, onZ, RUN, tops -> FlightProfile.climbsOver(tops, STEP, startY));
            if (roundOut != 0) {
                xs[points] = fromX + turnedX(onX, onZ, roundOut) * RUN;
                zs[points] = fromZ + turnedZ(onX, onZ, roundOut) * RUN;
                points++;
            }
        }
        // Round what's between those, where that's less flying than over it
        double[] round = FlightDetour.round(
                xs[points - 1],
                points == 1 ? mob.getY() : Double.POSITIVE_INFINITY,
                zs[points - 1],
                nextX,
                roundIn == 0 ? landY : Double.POSITIVE_INFINITY,
                nextZ,
                half,
                (x, z) -> level.hasChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                        ? columnTop(level, x, z)
                        : Double.POSITIVE_INFINITY);
        for (int i = 0; i < round.length; i += 2) {
            xs[points] = round[i];
            zs[points] = round[i + 1];
            points++;
        }
        if (roundIn != 0) {
            xs[points] = nextX;
            zs[points] = nextZ;
            points++;
        }
        xs[points] = toX;
        zs[points] = toZ;
        return new FlightRoute(xs, zs, points + 1);
    }

    /**
     * How far round (radians) from {@code (dirX, dirZ)} the way out from {@code (x, z)} to turn by
     * is: the nearest way round that {@code clear} passes the tops along of (the highest top of
     * what's under its body at each of steps {@link #STEP} apart, from {@code (x, z)} {@code run}
     * blocks out). 0 if straight out is clear (no turn needed), or no way is.
     */
    private static double turn(
            Mob mob,
            Flight flight,
            double x,
            double z,
            double dirX,
            double dirZ,
            double run,
            Predicate<double[]> clear) {
        double[] tops = new double[(int) (run / STEP) + 1];
        for (int turn = 0; turn <= TURNS.length; turn++) {
            double round = turn == 0 ? 0.0 : TURNS[turn - 1];
            double outX = turnedX(dirX, dirZ, round);
            double outZ = turnedZ(dirX, dirZ, round);
            for (int i = 0; i < tops.length; i++) {
                tops[i] = topOnWay(mob, flight, x + outX * i * STEP, z + outZ * i * STEP);
            }
            if (clear.test(tops)) {
                return round;
            }
        }
        return 0.0;
    }

    /** The x of the way {@code (x, z)} turned {@code round} radians. */
    private static double turnedX(double x, double z, double round) {
        return x * Math.cos(round) - z * Math.sin(round);
    }

    /** The z of the way {@code (x, z)} turned {@code round} radians. */
    private static double turnedZ(double x, double z, double round) {
        return x * Math.sin(round) + z * Math.cos(round);
    }

    /**
     * How high to fly along {@code route} from {@code startY}, down onto {@code landY}: over, at
     * each of even steps {@link #STEP} or less apart, the highest top of what's under its body
     * there and half a step either side. Only under its body: anything a block beside the way (the
     * chest beside its tile, say) kept it up over its tile, and it came straight down from there.
     * And not what it's right beside at either end (see {@link #topOnWay}).
     */
    private static FlightProfile profile(Mob mob, Flight flight, FlightRoute route) {
        double startY = mob.getY();
        double landY = flight.landY;
        double length = Math.max(route.length(), 1.0e-3);
        int steps = Math.max(1, (int) Math.ceil(length / STEP));
        double[] tops = new double[steps + 1];
        Arrays.fill(tops, Double.NEGATIVE_INFINITY);
        for (int i = 0; i <= 2 * steps; i++) {
            double along = length * i / (2.0 * steps);
            double top = topOnWay(mob, flight, route.xAt(along), route.zAt(along));
            tops[i / 2] = Math.max(tops[i / 2], top);
            tops[(i + 1) / 2] = Math.max(tops[(i + 1) / 2], top);
        }
        // It lands on its tile
        tops[steps] = landY;
        return FlightProfile.over(tops, length, startY);
    }

    /**
     * Fly the mob a tick along {@code flight}. Returns false once it's down on its tile, its flying
     * over.
     */
    private static boolean fly(Mob mob, OmniPathingEntity pather, Flight flight) {
        // Nothing else steers it meanwhile: Cobblemon's own AI gives it somewhere to walk now and then
        // (as WorkerNavigator sees off for a walk), and its navigation, following that, pulls it down
        if (mob.getNavigation().isInProgress()) {
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getNavigation().stop();
        }
        if (!pather.isFlying()) {
            pather.setFlying(true);
        }

        double x = mob.getX();
        double y = mob.getY();
        double z = mob.getZ();
        double flew = 0;
        double flewX = 0;
        double flewZ = 0;
        if (flight.flown) {
            flewX = x - flight.lastX;
            flewZ = z - flight.lastZ;
            double flewY = y - flight.lastY;
            flew = Math.sqrt(flewX * flewX + flewY * flewY + flewZ * flewZ);
        }
        watchClimb(flight, y);
        flight.flown = true;
        flight.lastX = x;
        flight.lastY = y;
        flight.lastZ = z;

        double toX = flight.goalX - x;
        double toZ = flight.goalZ - z;
        double across = Math.hypot(toX, toZ);
        boolean overIt = across <= OVER_IT;
        double above = y - flight.landY;
        // Down: on its tile's floor, or on something there's no getting lower than
        if (overIt && (above <= TOUCHED_DOWN || (mob.onGround() && (above <= RESTING || across <= ON_ITS_MIDDLE)))) {
            pather.setFlying(false);
            return false;
        }
        if (overIt && mob.onGround()) {
            // Come to rest on something beside its tile, higher up (the edge of the roof it's come
            // down off): over to its tile's middle first, where it's clear of that. Taken for
            // landed, it took off for its tile again, and again, as it edged off
            flight.throttle = throttle(flight, SLOWEST);
            flight.headed = false;
            flight.slope = 0;
            send(mob, flight, toX, 0, toZ);
            return true;
        }
        if (overIt) {
            // Straight down the last of the way, slower the nearer the ground, and onto it
            flight.throttle = throttle(flight, SLOWEST + FASTER_UP * Math.max(0, above));
            flight.headed = false;
            flight.slope = 0;
            send(mob, flight, toX, flight.landY - 1.0 - y, toZ);
            return true;
        }

        // Where it's steered for: a little way on along its way from where it's got to
        FlightRoute route = flight.route;
        flight.gone = route.nearest(x, z, flight.gone);
        double left = Math.max(route.length() - flight.gone, across);
        double aimX = route.xAt(flight.gone + LEAD) - x;
        double aimZ = route.zAt(flight.gone + LEAD) - z;
        double aim = Math.hypot(aimX, aimZ);
        if (aim < OVER_IT) {
            aimX = toX;
            aimZ = toZ;
            aim = across;
        }

        // Which way it's headed: as it's flying, if it is, and round towards that from there
        double flewAcross = Math.hypot(flewX, flewZ);
        boolean inFlight = !mob.onGround() && flewAcross > MOVING;
        if (!flight.headed || !inFlight) {
            flight.headX = inFlight ? flewX / flewAcross : aimX / aim;
            flight.headZ = inFlight ? flewZ / flewAcross : aimZ / aim;
            flight.headed = true;
        }
        double turn = Math.atan2(flight.headX * aimZ - flight.headZ * aimX, flight.headX * aimX + flight.headZ * aimZ);
        double sharpest = Math.min(SHARPEST_TURN, TURN_PULL / Math.max(flew, MOVING));
        double turned = Mth.clamp(turn, -sharpest, sharpest);
        double headX = turnedX(flight.headX, flight.headZ, turned);
        flight.headZ = turnedZ(flight.headX, flight.headZ, turned);
        flight.headX = headX;

        // What's ahead, the way it's going. Something beside its way that it's headed into: round
        // for its way where it is, and straight up only if that's no way either
        double next = Math.min(Math.max(flew, MOVING), across);
        Ahead seen = lookAhead(mob, flight, next, aimX, aimZ);
        boolean wall = seen.wall;
        if (seen.blocked) {
            flight.headX = aimX / aim;
            flight.headZ = aimZ / aim;
            wall = !mob.level()
                    .noBlockCollision(mob, mob.getBoundingBox().move(flight.headX * next, 0, flight.headZ * next));
        }
        if (wall) {
            flight.climbing = true;
            flight.slope = 0;
            send(mob, flight, 0, 1, 0);
            return true;
        }

        // How fast: up to speed from a standstill, slower into a sharp turn, past something close
        // beside its way, and as it comes in
        double fastest = seen.beside ? SLOWEST : SLOWEST + FASTER_OUT * left;
        double turnLeft = Math.abs(turn - turned);
        if (turnLeft > EASY_TURN) {
            fastest = Math.min(fastest, 1.0 - (1.0 - SLOWEST) * (turnLeft - EASY_TURN) / (HARD_TURN - EASY_TURN));
        }
        flight.throttle = throttle(flight, fastest);
        double facing = Math.toDegrees(Math.atan2(flight.headZ, flight.headX)) - 90.0;
        if (!inFlight && Math.abs(Mth.wrapDegrees(facing - mob.getYRot())) > FACING) {
            // Still, and facing some other way: round to face it first, not off sideways
            flight.throttle = TURNING;
        }

        // How steeply: for the height its way has a little ahead, no higher than it can get
        double ahead = Math.max(Math.min(AIM_AHEAD, left), OVER_IT);
        double height = Math.min(flight.profile.heightAt(flight.gone + ahead), flight.ceiling);
        double slope = Math.max((height - y) / ahead, -FlightProfile.STEEP);
        slope = Mth.clamp(slope, flight.slope - PITCHES, flight.slope + PITCHES);

        slope = Math.max(slope, seen.slope);
        flight.climbing = slope > CLIMBING;
        flight.slope = slope;
        send(mob, flight, flight.headX, slope, flight.headZ);
        return true;
    }

    /**
     * What's ahead of a flier, the way it's going: the least steeply up it can go on ({@code slope}),
     * whether what's next is in its way with no getting over it going on ({@code wall}), whether
     * what's next is something beside its way that it's headed into ({@code blocked}), and whether
     * there's something beside its way next or a little further on ({@code beside}).
     */
    private record Ahead(double slope, boolean wall, boolean blocked, boolean beside) {}

    /**
     * What's ahead of the mob the way it's going: {@code next} blocks on, where it'll be next, and
     * a little further, turning as it is for the point {@code (aimX, aimZ)} off from it. It goes
     * no lower than what's there, and over it before it's there.
     *
     * <p>Unless that's higher than its way goes there: then it's beside its way, not on it (a lamp
     * post a turn is taking it close by), and it isn't to climb over that, as it did, five blocks
     * up beside every post it turned near. It slows, which has it turn sharper, back onto its way.
     *
     * <p>And what's higher than it counts only if it's higher than anything it's over already, or
     * its body would run into it. Right beside a post, the edge of its body over the post's column
     * of blocks, it isn't under the post's top, and flying on beside it doesn't put it there.
     */
    private static Ahead lookAhead(Mob mob, Flight flight, double next, double aimX, double aimZ) {
        Level level = mob.level();
        double half = half(mob);
        double x = mob.getX();
        double y = mob.getY();
        double z = mob.getZ();
        double under = topUnder(level, x, z, half);
        double slope = Double.NEGATIVE_INFINITY;
        boolean beside = false;
        double nextX = flight.headX * next;
        double nextZ = flight.headZ * next;
        double nextTop = topUnder(level, x + nextX, z + nextZ, half);
        if (nextTop <= flight.ceiling && isInItsWay(mob, nextTop, under, nextX, nextZ)) {
            if (nextTop > flight.profile.heightAt(flight.gone + next) + BESIDE_ITS_WAY) {
                return new Ahead(slope, false, true, true);
            }
            slope = (nextTop - y) / next;
            if (slope > FlightProfile.STEEP) {
                return new Ahead(slope, true, false, false);
            }
        }
        // Further on it's turned some more: as sharply a block as it's turning now
        double across = Math.hypot(flight.goalX - x, flight.goalZ - z);
        double turns = Math.min(SHARPEST_TURN, TURN_PULL / next) / next;
        double onX = 0;
        double onZ = 0;
        double headX = flight.headX;
        double headZ = flight.headZ;
        double looked = 0;
        for (double looks : LOOKS_AHEAD) {
            if (looks > across) {
                break;
            }
            while (looked < looks) {
                double on = Math.min(LOOK_STEP, looks - looked);
                double toX = aimX - onX;
                double toZ = aimZ - onZ;
                double round = Mth.clamp(
                        Math.atan2(headX * toZ - headZ * toX, headX * toX + headZ * toZ), -turns * on, turns * on);
                double turnedX = turnedX(headX, headZ, round);
                headZ = turnedZ(headX, headZ, round);
                headX = turnedX;
                onX += headX * on;
                onZ += headZ * on;
                looked += on;
            }
            double top = topUnder(level, x + onX, z + onZ, half);
            if (isInItsWay(mob, top, under, onX, onZ)) {
                if (top > flight.profile.heightAt(flight.gone + looks) + BESIDE_ITS_WAY) {
                    beside = true;
                } else {
                    // By as much as its way clears things by (see FlightProfile): less as it comes in to land
                    double margin = Math.min(FlightProfile.MARGIN, 0.5 * FlightProfile.landing(across - looks));
                    slope = Math.max(slope, (Math.min(top + margin, flight.ceiling) - y) / looks);
                }
            }
        }
        return new Ahead(slope, false, false, beside);
    }

    /**
     * Whether something {@code top} high, {@code (x, z)} off from the mob, is something for it to
     * be over by the time it's there: it's lower than the mob (not to be come down into), higher
     * than anything the mob's over where it is ({@code under}), or the mob would run into it.
     */
    private static boolean isInItsWay(Mob mob, double top, double under, double x, double z) {
        return top <= mob.getY()
                || top > under
                || !mob.level().noBlockCollision(mob, mob.getBoundingBox().move(x, 0, z));
    }

    /** Its throttle a tick on, heading for {@code wanted}: no quicker a change than it can make. */
    private static double throttle(Flight flight, double wanted) {
        double most = Math.min(1.0, Math.max(flight.throttle, SLOWEST) + SPEEDS_UP);
        double least = Math.max(SLOWEST, flight.throttle - SLOWS_DOWN);
        return Mth.clamp(wanted, least, most);
    }

    /** Have the mob fly the way {@code (x, y, z)} points (any length), at its flight's throttle. */
    private static void send(Mob mob, Flight flight, double x, double y, double z) {
        double far = FAR / Math.sqrt(x * x + y * y + z * z);
        mob.getMoveControl()
                .setWantedPosition(
                        mob.getX() + x * far,
                        mob.getY() + y * far - RISE_BIAS,
                        mob.getZ() + z * far,
                        flight.pace * flight.throttle);
    }

    /**
     * Note how its climb is going. One sent upwards that stops getting higher (held back by
     * something the heightmap doesn't show) flies no higher than the highest it got for the rest
     * of the flight: not where it's sunk to since, which lower each time would end up below what
     * it's flying over.
     */
    private static void watchClimb(Flight flight, double y) {
        if (!flight.climbing || !flight.flown || y > flight.lastY + CLIMBED) {
            flight.stalled = 0;
            flight.stallTop = y;
            return;
        }
        flight.stalled++;
        flight.stallTop = Math.max(flight.stallTop, y);
        if (flight.stalled >= CLIMB_STALL_TICKS) {
            flight.ceiling = flight.stallTop;
        }
    }

    /**
     * Bring it down (it's done with flying to its job), and forget the flight. Up in the air (its
     * job was done from the air, or went mid-flight, or it gave the flight up), it flies on down
     * to the ground a little way ahead, a tick at a time (see {@link #comeDown}): just no longer
     * flying, it dropped from where it was, which from high up hurt it.
     */
    public static void land(Mob mob) {
        Flight flight = FLIGHTS.remove(mob);
        if (LANDINGS.containsKey(mob) || !(mob instanceof OmniPathingEntity pather)) {
            return;
        }
        // Whether or not Cobblemon has it flying this moment: its own AI stops its navigation now
        // and then, which near the ground ends its flying, and each tick of a flight sets it
        // flying again (see fly). Taken as landed the tick its job went, it dropped from there
        if (flight != null && flight.away && !mob.onGround()) {
            headFor(mob, flight, landingPlace(mob, flight), mob.level().getGameTime());
            LANDINGS.put(mob, flight);
            return;
        }
        if (pather.isFlying()) {
            pather.setFlying(false);
        }
    }

    /**
     * Where a mob that's done with flying lands: on the ground ahead the way it's headed, as far on
     * as it takes to come down to as it likes to, or nearer if that's water or higher than it is;
     * straight below it if it's not headed anywhere, or there's nowhere ahead.
     */
    private static BlockPos landingPlace(Mob mob, Flight flight) {
        Level level = mob.level();
        double half = half(mob);
        if (flight.headed) {
            double drop = mob.getY() - topUnder(level, mob.getX(), mob.getZ(), half);
            double ahead = Mth.clamp(drop / FlightProfile.DOWN, LANDS_AHEAD, LANDS_WITHIN);
            for (double out = ahead; out >= LANDS_AHEAD; out /= 2) {
                int x = Mth.floor(mob.getX() + flight.headX * out);
                int z = Mth.floor(mob.getZ() + flight.headZ * out);
                BlockPos ground = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1, z);
                double top = topUnder(level, x + 0.5, z + 0.5, half);
                if (level.isLoaded(ground) && level.getFluidState(ground).isEmpty() && top <= mob.getY()) {
                    return new BlockPos(x, feetOn(top), z);
                }
            }
        }
        int x = mob.getBlockX();
        int z = mob.getBlockZ();
        return new BlockPos(x, feetOn(topUnder(level, x + 0.5, z + 0.5, half)), z);
    }

    /** The height of the tile a mob standing on something with this top is in. */
    private static int feetOn(double top) {
        return (int) Math.ceil(top - 1.0e-3);
    }

    /** Whether it's on its way down from a flight it's done with (see {@link #land}). */
    public static boolean isComingDown(Mob mob) {
        return LANDINGS.containsKey(mob);
    }

    /**
     * Fly a mob that's coming down (see {@link #land}) a tick nearer where it lands, until it's
     * there. Called every tick, whatever else it's doing; does nothing for any other mob.
     */
    public static void comeDown(Mob mob) {
        Flight landing = LANDINGS.get(mob);
        if (landing == null) {
            return;
        }
        if (!(mob instanceof OmniPathingEntity pather) || (!pather.isFlying() && mob.onGround())) {
            LANDINGS.remove(mob); // something else has landed it
            return;
        }
        if (mob.level().getGameTime() > landing.giveUpAt) {
            LANDINGS.remove(mob);
            pather.setFlying(false);
            return;
        }
        if (!fly(mob, pather, landing)) {
            LANDINGS.remove(mob);
        }
    }

    /** Forget its flight and any goal it gave up flying to (it's done with the job). */
    public static void forget(Mob mob) {
        land(mob);
        GROUNDED.remove(mob);
    }

    /**
     * The highest top of what's under the mob's body, its middle at {@code (x, z)} on its flight's
     * way. Not what it's right beside where it is, or where it's to land: the edge of its body
     * over a lamp post's column of blocks, it isn't under the post's top (see
     * {@link FlightDetour#isBeside}).
     */
    private static double topOnWay(Mob mob, Flight flight, double x, double z) {
        Level level = mob.level();
        double half = half(mob);
        double top = Double.NEGATIVE_INFINITY;
        for (int blockX = Mth.floor(x - half); blockX <= Mth.floor(x + half); blockX++) {
            for (int blockZ = Mth.floor(z - half); blockZ <= Mth.floor(z + half); blockZ++) {
                double column = columnTop(level, blockX, blockZ);
                if (column > top
                        && !FlightDetour.isBeside(
                                blockX, blockZ, column, half, mob.getX(), mob.getY(), mob.getZ(), x, z)
                        && !FlightDetour.isBeside(
                                blockX, blockZ, column, half, flight.goalX, flight.landY, flight.goalZ, x, z)) {
                    top = column;
                }
            }
        }
        return top;
    }

    /** Half the mob's width, a hair less: a body that just fits a block isn't over the next. */
    private static double half(Mob mob) {
        return mob.getBbWidth() / 2.0 - 1.0e-3;
    }

    /** The highest top of what's under a body {@code half} its width across, its middle at {@code (x, z)}. */
    private static double topUnder(Level level, double x, double z, double half) {
        double top = Double.NEGATIVE_INFINITY;
        for (int blockX = Mth.floor(x - half); blockX <= Mth.floor(x + half); blockX++) {
            for (int blockZ = Mth.floor(z - half); blockZ <= Mth.floor(z + half); blockZ++) {
                top = Math.max(top, columnTop(level, blockX, blockZ));
            }
        }
        return top;
    }

    /**
     * The top of the highest thing in this column that's in a mob's way: of its shape, which for a
     * fence is half a block higher than the block, and for a slab or farmland lower.
     */
    private static double columnTop(Level level, int x, int z) {
        int height = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        BlockPos pos = new BlockPos(x, height - 1, z);
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        return shape.isEmpty() ? height : height - 1 + shape.max(Direction.Axis.Y);
    }
}
