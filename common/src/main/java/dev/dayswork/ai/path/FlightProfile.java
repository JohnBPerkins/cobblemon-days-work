package dev.dayswork.ai.path;

/**
 * How high a flight goes along its way (see {@link WorkerFlight}): up from where it is at
 * {@link #UP}, along {@link #CLEARANCE} over what's below, down at {@link #DOWN} and levelling
 * off into its tile (the last {@link #FLARE} blocks), with the corners between rounded. Between
 * two things it goes up over it holds its height: it doesn't follow the ground down and up again
 * (over a field of fences and trees that had it bobbing all the way). A short
 * hop never gets to full height: its climb runs straight into its way down. One in the air
 * already doesn't climb for a hop at all: it holds its height until its way down comes to it.
 *
 * <p>Whatever it flies over it clears by {@link #MARGIN}. Something near its start or its tile
 * that its climb or its way down wouldn't clear has the whole of that steeper (up to
 * {@link #STEEPER} times), rather than as it likes it and then a wall of a climb or a drop where
 * the thing is; only what that still doesn't clear is gone over as steep as it takes
 * ({@link #STEEP}): a wall beside its start has it straight up first.
 *
 * <p>World-free: built from the tops of what its body passes over, sampled at even steps.
 */
final class FlightProfile {
    /** How far above what's below it flies, once it's away from its start and its tile. */
    static final double CLEARANCE = 2.0;
    /** The least it clears anything under it by, away from its start and its tile. */
    static final double MARGIN = 0.3;
    /** Blocks up a block across as it climbs: about 35°. */
    static final double UP = 0.7;
    /** Blocks down a block across as it comes down: about 27°. */
    static final double DOWN = 0.5;
    /** How many times steeper than it likes its climb or its way down is, to clear what's near. */
    static final double STEEPER = 2.0;
    /** Blocks up or down a block across at the steepest: over something there's no room to clear gently. */
    static final double STEEP = 1.5;
    /** Blocks down a block across from higher than its way, back to it. */
    static final double DIVE = 1.0;
    /** How far out from its tile (blocks across) its way down starts levelling off. */
    static final double FLARE = 3.0;
    /** Blocks down a block across as it touches down. */
    static final double TOUCH_DOWN = 0.1;
    /** How far either side (blocks across) a corner in its way is rounded off over. */
    static final double ROUND = 1.0;
    /** How far above what's under it (in blocks) it is to count as in the air already. */
    static final double ALOFT = 0.2;
    /** A way this short (blocks across) or less is a hop: one in the air already doesn't climb for it. */
    static final double HOP = 3.0;
    /** A way this long (blocks across) or more has one in the air already climb as one taking off does. */
    static final double TRIP = 8.0;
    /** How much higher than its climb or its way down something can be, to count as clear of it still. */
    private static final double NEAR_ENOUGH = 0.1;

    private final double[] heights;
    private final double step;
    private final double length;

    private FlightProfile(double[] heights, double length) {
        this.heights = heights;
        this.length = length;
        this.step = length / (heights.length - 1);
    }

    /**
     * Whether a climb from {@code startY}, as steep as it's made to clear things
     * ({@link #STEEPER}), is clear of {@code tops}: the highest top of what's under it at each of
     * even steps {@code step} apart, the first where it is.
     */
    static boolean climbsOver(double[] tops, double step, double startY) {
        for (int i = 0; i < tops.length; i++) {
            if (tops[i] > startY + STEEPER * UP * i * step + NEAR_ENOUGH) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the way down onto a tile at {@code goalY} ({@link #landing}), as steep as it's made
     * to clear things ({@link #STEEPER}), is clear of {@code tops}: the highest top of what's
     * under it at each of even steps {@code step} apart, the first at the tile.
     */
    static boolean landsOver(double[] tops, double step, double goalY) {
        for (int i = 0; i < tops.length; i++) {
            if (tops[i] > goalY + STEEPER * landing(i * step) + NEAR_ENOUGH) {
                return false;
            }
        }
        return true;
    }

    /**
     * The profile from height {@code startY} over {@code tops} (the highest top of what's under
     * it at each of two or more even steps, the first where it is and the last its tile, which it
     * lands on the top of) along a way {@code length} blocks across.
     */
    static FlightProfile over(double[] tops, double length, double startY) {
        int n = tops.length;
        double step = length / (n - 1);
        double goalY = tops[n - 1];

        // How it likes to climb: one in the air already not at all for a hop, and less for a short way
        double up = UP;
        if (startY > tops[0] + ALOFT) {
            up *= Math.clamp((length - HOP) / (TRIP - HOP), 0.0, 1.0);
        }

        // What it has to clear, and how much steeper a climb and a way down that takes
        double[] lowest = new double[n];
        double climbs = up;
        double lands = 1.0;
        for (int i = 0; i < n; i++) {
            double along = i * step;
            double out = length - along;
            // Less of a margin at its ends: none where it is, and half its height on the way down to its tile
            lowest[i] = tops[i] + Math.min(MARGIN, Math.min(UP * along, 0.5 * landing(out)));
            if (i > 0 && i < n - 1) {
                climbs = Math.max(climbs, (lowest[i] - startY) / along);
                lands = Math.max(lands, (lowest[i] - goalY) / landing(out));
            }
        }
        climbs = Math.min(climbs, Math.max(up, STEEPER * UP));
        lands = Math.min(lands, STEEPER);
        // What's left that those don't clear: over it, as steep as it takes
        limitSlopes(lowest, step, STEEP, STEEP);

        // As high as it likes to be, getting up there and back down no steeper than it likes
        double[] cruise = new double[n];
        for (int i = 0; i < n; i++) {
            cruise[i] = tops[i] + CLEARANCE;
        }
        limitSlopes(cruise, step, UP, DOWN);
        holdBetweenPeaks(cruise);

        // As high as it can have climbed to from where it is, and can still come down from onto its
        // tile: each goes on from whatever it had to go over on the way, not back down behind it
        double[] climb = new double[n];
        climb[0] = startY;
        for (int i = 1; i < n; i++) {
            climb[i] = Math.max(climb[i - 1], lowest[i - 1]) + climbs * step;
        }
        double[] comeDown = new double[n];
        comeDown[n - 1] = goalY;
        for (int i = n - 2; i >= 0; i--) {
            double out = length - i * step;
            comeDown[i] = Math.max(comeDown[i + 1], lowest[i + 1]) + lands * (landing(out) - landing(out - step));
        }

        double[] way = new double[n];
        for (int i = 0; i < n; i++) {
            double height = Math.min(cruise[i], Math.min(climb[i], comeDown[i]));
            // From higher than that (it was flying somewhere else), down to it
            height = Math.max(height, startY - DIVE * i * step);
            way[i] = Math.max(height, lowest[i]);
        }

        double[] heights = rounded(way, step);
        for (int i = 0; i < n; i++) {
            heights[i] = Math.max(heights[i], lowest[i]);
        }
        return new FlightProfile(heights, length);
    }

    /** How high above its tile it is {@code out} blocks across from it, on its way down to it. */
    static double landing(double out) {
        // Steeper the further out, from TOUCH_DOWN at its tile to DOWN at FLARE, and DOWN from there
        double levelling = Math.min(out, FLARE);
        return TOUCH_DOWN * levelling
                + (DOWN - TOUCH_DOWN) / (2 * FLARE) * levelling * levelling
                + DOWN * (out - levelling);
    }

    /** Raise {@code heights} so no step climbs steeper than {@code up} or comes down steeper than {@code down}. */
    private static void limitSlopes(double[] heights, double step, double up, double down) {
        for (int i = 1; i < heights.length; i++) {
            heights[i] = Math.max(heights[i], heights[i - 1] - down * step);
        }
        for (int i = heights.length - 2; i >= 0; i--) {
            heights[i] = Math.max(heights[i], heights[i + 1] - up * step);
        }
    }

    /**
     * Raise {@code heights} so they go up to their highest and down from it, once: level across
     * every dip between two higher stretches, not down into it and up again.
     */
    private static void holdBetweenPeaks(double... heights) {
        int n = heights.length;
        double[] after = new double[n];
        after[n - 1] = heights[n - 1];
        for (int i = n - 2; i >= 0; i--) {
            after[i] = Math.max(heights[i], after[i + 1]);
        }
        double before = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            before = Math.max(before, heights[i]);
            heights[i] = Math.min(before, after[i]);
        }
    }

    /**
     * {@code way} with its corners rounded off: averaged over {@link #ROUND} either side, or as far
     * as there is way if that's less, so its ends stay where they are.
     */
    private static double[] rounded(double[] way, double step) {
        int n = way.length;
        int reach = (int) Math.round(ROUND / step);
        double[] sums = new double[n + 1];
        for (int i = 0; i < n; i++) {
            sums[i + 1] = sums[i] + way[i];
        }
        double[] rounded = new double[n];
        for (int i = 0; i < n; i++) {
            int side = Math.min(reach, Math.min(i, n - 1 - i));
            rounded[i] = (sums[i + side + 1] - sums[i - side]) / (2 * side + 1);
        }
        return rounded;
    }

    double length() {
        return length;
    }

    /** The highest it goes. */
    double peak() {
        double peak = Double.NEGATIVE_INFINITY;
        for (double height : heights) {
            peak = Math.max(peak, height);
        }
        return peak;
    }

    /** How high it flies {@code along} blocks across from the start. */
    double heightAt(double along) {
        double at = Math.clamp(along, 0, length) / step;
        int i = Math.min((int) at, heights.length - 2);
        double t = at - i;
        return heights[i] * (1 - t) + heights[i + 1] * t;
    }
}
