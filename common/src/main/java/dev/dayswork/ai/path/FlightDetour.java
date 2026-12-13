package dev.dayswork.ai.path;

import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.Queue;

/**
 * The way round what's between two points of a flight (see {@link WorkerFlight}): a lamp post, a
 * tree, the end of a wall. Straight over it is a climb and a way back down, and round it is
 * further across; whichever is the less flying is the way, a block up and a block down counted
 * as much as two across.
 *
 * <p>It looks for the shortest way across that goes over nothing higher than a level, for each
 * of a few levels up from the higher of its two ends, and takes the least flying of those and
 * straight there. A way round keeps {@link #SIDE} clear of what it passes, less the nearer its
 * ends (a tile right beside a post is still landed on from its open side), and what a flier's
 * right beside at an end isn't in its way unless it goes further in over it (see
 * {@link #isBeside}).
 *
 * <p>World-free: built from the tops of columns of blocks, asked for as they're needed.
 */
final class FlightDetour {
    /** The top of what's in a flier's way in a column of blocks. */
    @FunctionalInterface
    interface Tops {
        double at(int x, int z);
    }

    /** How far out (in blocks) from the two points a way round is looked for. */
    static final double REACH = 6.0;
    /** The most columns a way round is looked for among: further apart than that, it's straight there. */
    static final int MOST_COLUMNS = 4096;
    /** How much higher than its ends (in blocks) something is that's not worth going round. */
    static final double LEVEL = 0.5;
    /** How many levels, a block apart, up from {@link #LEVEL} a way that goes over no more is looked for at. */
    static final int LEVELS = 4;
    /** How much less flying (in blocks) one way is than another to be taken over it. */
    static final double WORTH = 1.0;
    /** The most points a way round turns at: more winding than that, it's straight there. */
    static final int MOST_TURNS = 6;
    /** How far clear (in blocks) of what it passes a way round keeps, away from its ends. */
    static final double SIDE = 0.4;
    /** How much of that it keeps a block out from an end. */
    private static final double SIDE_OUT = 0.5;
    /** How far apart (in blocks) what's under a way is looked at. */
    private static final double STEP = 0.25;

    private static final double[] STRAIGHT = {};
    private static final int[][] NEIGHBOURS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final Tops tops;
    private final double half;
    private final double fromX;
    private final double fromY;
    private final double fromZ;
    private final double toX;
    private final double toY;
    private final double toZ;
    private final int minX;
    private final int minZ;
    private final int wide;
    private final int deep;
    // The top of each column, NaN till it's asked for
    private final double[] columns;

    private FlightDetour(
            double fromX, double fromY, double fromZ, double toX, double toY, double toZ, double half, Tops tops) {
        this.tops = tops;
        this.half = half;
        this.fromX = fromX;
        this.fromY = fromY;
        this.fromZ = fromZ;
        this.toX = toX;
        this.toY = toY;
        this.toZ = toZ;
        this.minX = (int) Math.floor(Math.min(fromX, toX) - REACH);
        this.minZ = (int) Math.floor(Math.min(fromZ, toZ) - REACH);
        this.wide = (int) Math.floor(Math.max(fromX, toX) + REACH) - minX + 1;
        this.deep = (int) Math.floor(Math.max(fromZ, toZ) + REACH) - minZ + 1;
        this.columns = wide * deep > MOST_COLUMNS ? new double[0] : new double[wide * deep];
        Arrays.fill(columns, Double.NaN);
    }

    /**
     * The points (x then z of each, in order) a flier {@code half} its width across turns at
     * between {@code (fromX, fromZ)}, where it's {@code fromY} high, and {@code (toX, toZ)}, where
     * it's to be {@code toY} high, to go round what's between them: none if straight there is the
     * way.
     */
    static double[] round(
            double fromX, double fromY, double fromZ, double toX, double toY, double toZ, double half, Tops tops) {
        FlightDetour search = new FlightDetour(fromX, fromY, fromZ, toX, toY, toZ, half, tops);
        if (search.columns.length == 0 || half + SIDE > REACH - 1) {
            return STRAIGHT;
        }
        double base = Math.max(search.under(fromX, fromZ), search.under(toX, toZ));
        double over = search.peak(fromX, fromZ, toX, toZ) - base;
        if (over <= LEVEL) {
            return STRAIGHT;
        }
        double across = Math.hypot(toX - fromX, toZ - fromZ);
        double[] way = STRAIGHT;
        double flying = across + 2 * over;
        for (int level = 0; level < LEVELS; level++) {
            double goesOver = LEVEL + level;
            if (goesOver >= over || across + 2 * goesOver + WORTH >= flying) {
                break;
            }
            double[] round = search.pulled(search.cells(base + goesOver), base + goesOver);
            if (round.length > 0) {
                double roundFlying = search.length(round) + 2 * goesOver;
                if (roundFlying + WORTH < flying) {
                    way = round;
                    flying = roundFlying;
                }
            }
        }
        return way;
    }

    /** How long the way from one end to the other by these points is, across. */
    private double length(double... points) {
        double length = 0;
        double x = fromX;
        double z = fromZ;
        for (int i = 0; i < points.length; i += 2) {
            length += Math.hypot(points[i] - x, points[i + 1] - z);
            x = points[i];
            z = points[i + 1];
        }
        return length + Math.hypot(toX - x, toZ - z);
    }

    /**
     * The columns the shortest way from one end to the other is by that goes over nothing higher
     * than {@code level}, column to column: none if there's no such way.
     */
    private int[] cells(double level) {
        int from = cell(fromX, fromZ);
        int to = cell(toX, toZ);
        double[] flown = new double[columns.length];
        Arrays.fill(flown, Double.POSITIVE_INFINITY);
        int[] cameFrom = new int[columns.length];
        Arrays.fill(cameFrom, -1);
        // {how far it is by here at the least, the column, how far to here}
        Queue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        flown[from] = 0;
        open.add(new double[] {0, from, 0});
        // No nearer the edge than its body is all over columns it knows the tops of
        int edge = (int) Math.ceil(half + SIDE);
        while (!open.isEmpty()) {
            double[] next = open.poll();
            int cell = (int) next[1];
            if (cell == to) {
                return back(cameFrom, to);
            }
            if (next[2] > flown[cell]) {
                continue;
            }
            for (int[] neighbour : NEIGHBOURS) {
                int x = cell % wide + neighbour[0];
                int z = cell / wide + neighbour[1];
                if (x < edge || z < edge || x >= wide - edge || z >= deep - edge) {
                    continue;
                }
                int on = x + z * wide;
                double there = flown[cell] + Math.hypot(x(on) - x(cell), z(on) - z(cell));
                if (there < flown[on] && peak(x(cell), z(cell), x(on), z(on)) <= level) {
                    flown[on] = there;
                    cameFrom[on] = cell;
                    open.add(new double[] {there + Math.hypot(toX - x(on), toZ - z(on)), on, there});
                }
            }
        }
        return new int[0];
    }

    private static int[] back(int[] cameFrom, int to) {
        int length = 0;
        for (int cell = to; cell >= 0; cell = cameFrom[cell]) {
            length++;
        }
        int[] cells = new int[length];
        int cell = to;
        for (int i = length - 1; i >= 0; i--) {
            cells[i] = cell;
            cell = cameFrom[cell];
        }
        return cells;
    }

    /**
     * The points to turn at along the way by {@code cells}: only those there's no going straight
     * past, over nothing higher than {@code level}. None if it turns at more than
     * {@link #MOST_TURNS} (or there are no cells).
     */
    private double[] pulled(int[] cells, double level) {
        int last = cells.length - 1;
        double[] points = new double[2 * MOST_TURNS];
        int turns = 0;
        int at = 0;
        while (at < last) {
            int next = at + 1;
            while (next < last && peak(x(cells[at]), z(cells[at]), x(cells[next + 1]), z(cells[next + 1])) <= level) {
                next++;
            }
            if (next < last) {
                if (turns == MOST_TURNS) {
                    return STRAIGHT;
                }
                points[2 * turns] = x(cells[next]);
                points[2 * turns + 1] = z(cells[next]);
                turns++;
            }
            at = next;
        }
        return Arrays.copyOf(points, 2 * turns);
    }

    private int cell(double x, double z) {
        return (int) Math.floor(x) - minX + ((int) Math.floor(z) - minZ) * wide;
    }

    /** Where in a column a way goes by: its middle, or the end that's in it. */
    private double x(int cell) {
        if (cell == cell(fromX, fromZ)) {
            return fromX;
        }
        return cell == cell(toX, toZ) ? toX : minX + cell % wide + 0.5;
    }

    private double z(int cell) {
        if (cell == cell(fromX, fromZ)) {
            return fromZ;
        }
        return cell == cell(toX, toZ) ? toZ : minZ + cell / wide + 0.5;
    }

    /** The highest top under the flier anywhere straight from one point to another. */
    private double peak(double x0, double z0, double x1, double z1) {
        int steps = Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, z1 - z0) / STEP));
        double peak = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= steps; i++) {
            peak = Math.max(peak, under(x0 + (x1 - x0) * i / steps, z0 + (z1 - z0) * i / steps));
        }
        return peak;
    }

    /** The highest top under the flier, its middle at {@code (x, z)}, and under the room it keeps beside it there. */
    private double under(double x, double z) {
        double out = Math.min(Math.hypot(x - fromX, z - fromZ), Math.hypot(x - toX, z - toZ));
        double body = half + Math.min(SIDE, SIDE_OUT * out);
        double top = Double.NEGATIVE_INFINITY;
        for (int columnX = (int) Math.floor(x - body); columnX <= (int) Math.floor(x + body); columnX++) {
            for (int columnZ = (int) Math.floor(z - body); columnZ <= (int) Math.floor(z + body); columnZ++) {
                int column = columnX - minX + (columnZ - minZ) * wide;
                if (Double.isNaN(columns[column])) {
                    columns[column] = tops.at(columnX, columnZ);
                }
                if (columns[column] > top
                        && !isBeside(columnX, columnZ, columns[column], half, fromX, fromY, fromZ, x, z)
                        && !isBeside(columnX, columnZ, columns[column], half, toX, toY, toZ, x, z)) {
                    top = columns[column];
                }
            }
        }
        return top;
    }

    /**
     * Whether a column of blocks, {@code top} high, is beside a flier {@code half} its width
     * across at {@code (x, z)}, not under it: it's a column the edge of its body is over at an
     * end of its way ({@code (endX, endZ)}, where it's {@code endY} high), higher than it is
     * there, and at {@code (x, z)} it's no further in over it than it is at that end.
     *
     * <p>Right beside a lamp post, the edge of its body over the post's column, a flier isn't
     * under the post's top, and flying off or on alongside doesn't put it there. Taken for under
     * it, it had to be straight up over the post's top before it could leave.
     */
    static boolean isBeside(
            int columnX,
            int columnZ,
            double top,
            double half,
            double endX,
            double endY,
            double endZ,
            double x,
            double z) {
        double atEnd = out(columnX, columnZ, endX, endZ);
        return top > endY + LEVEL && atEnd < half && out(columnX, columnZ, x, z) >= atEnd;
    }

    /** How far out of a column of blocks (across, in blocks) a point is: less than nothing, in it. */
    private static double out(int columnX, int columnZ, double x, double z) {
        return Math.max(Math.max(columnX - x, x - columnX - 1), Math.max(columnZ - z, z - columnZ - 1));
    }
}
