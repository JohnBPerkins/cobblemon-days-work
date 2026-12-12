package dev.dayswork.ai.path;

/**
 * How high a flight goes along its way (see {@link WorkerFlight}): {@link #CLEARANCE} over what's
 * below, climbing and coming down no steeper than {@link #CLIMB}, so it takes off and lands at a
 * slant and goes up only as far as it has to. Steeper only where a block beside its start or its
 * tile leaves no room for a slant.
 *
 * <p>World-free: built from the tops of the ground along the way, sampled at even steps.
 */
final class FlightProfile {
    /** How far above what's below it flies, once it's away from its start and its tile. */
    static final int CLEARANCE = 3;
    /** Blocks up (or down) a block across, at the steepest it climbs or comes down: 45°. */
    static final double CLIMB = 1.0;
    /** How far ahead (across) it heads for, which rounds off the corners at the top and bottom of a climb. */
    static final double LOOK_AHEAD = 3.0;
    /** How far below its height here it can be before it goes straight up instead. */
    private static final double BELOW = 0.5;
    /** Nearer than this, across, a point of the way is where it is, not ahead of it. */
    private static final double HERE = 1.0e-6;
    /** Climbs this near the steepest count as as steep (so it heads for the furthest of them). */
    private static final double AS_STEEP = 1.0e-9;

    private final double[] heights;
    private final double step;
    private final double length;

    private FlightProfile(double[] heights, double length) {
        this.heights = heights;
        this.length = length;
        this.step = length / (heights.length - 1);
    }

    /**
     * The profile over {@code tops} (the highest top of the ground at each of two or more even
     * steps from start to end, the first at the start and the last at the end) along a way
     * {@code length} blocks across.
     */
    static FlightProfile over(int[] tops, double length) {
        int n = tops.length;
        double step = length / (n - 1);
        double[] heights = new double[n];
        for (int i = 0; i < n; i++) {
            // The clearance grows from none at either end, so it leaves and lands at a slant
            double fromEnd = Math.min(i, n - 1 - i) * step;
            heights[i] = tops[i] + Math.min(CLEARANCE, CLIMB * fromEnd);
        }
        // No steeper than CLIMB: what it must clear raises the way either side of it
        for (int i = 1; i < n; i++) {
            heights[i] = Math.max(heights[i], heights[i - 1] - CLIMB * step);
        }
        for (int i = n - 2; i >= 0; i--) {
            heights[i] = Math.max(heights[i], heights[i + 1] - CLIMB * step);
        }
        return new FlightProfile(heights, length);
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

    /**
     * Where to head from {@code along} blocks across at height {@code y}, flying no higher than
     * {@code ceiling}: {@code {blocks ahead, height}}. Straight up (none ahead) while it's below
     * the way here; otherwise for the point up to {@link #LOOK_AHEAD} ahead that takes the steepest
     * climb (the furthest of equals), so the straight line there clears every point before it. One
     * above the way (it set off from up high) comes down no steeper than {@link #CLIMB}.
     */
    double[] aim(double along, double y, double ceiling) {
        double here = Math.clamp(along, 0, length);
        double heightHere = Math.min(heightAt(here), ceiling);
        if (y < heightHere - BELOW) {
            return new double[] {0, heightHere};
        }
        double bestAhead = length - here;
        double bestHeight = Math.min(heights[heights.length - 1], ceiling);
        double bestSlope = Double.NEGATIVE_INFINITY;
        for (int i = (int) (here / step); i < heights.length; i++) {
            double ahead = i * step - here;
            if (ahead <= HERE) {
                continue;
            }
            if (ahead > LOOK_AHEAD && bestSlope > Double.NEGATIVE_INFINITY) {
                break;
            }
            double height = Math.min(heights[i], ceiling);
            double slope = (height - y) / ahead;
            if (slope >= bestSlope - AS_STEEP) {
                bestSlope = slope;
                bestAhead = ahead;
                bestHeight = height;
            }
        }
        return new double[] {bestAhead, Math.max(bestHeight, Math.min(y, ceiling) - CLIMB * bestAhead)};
    }
}
