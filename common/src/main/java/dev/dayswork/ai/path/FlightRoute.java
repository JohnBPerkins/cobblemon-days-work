package dev.dayswork.ai.path;

import java.util.Arrays;

/**
 * The way across a flight takes: straight from where it set off to its tile's middle, by way of
 * any points it turns at between (see {@link WorkerFlight}). It's what a flight's
 * {@link FlightProfile} is over, and what the flier is steered along: for a point a little way on
 * from where along it the flier's got to, which rounds the turns.
 *
 * <p>World-free.
 */
final class FlightRoute {
    /**
     * The furthest on along the way (in blocks) a flier is looked for from where it last was: a way
     * that comes back near itself isn't skipped across.
     */
    private static final double REACH = 2.0;

    private final double[] xs;
    private final double[] zs;
    // How far along the way each point is
    private final double[] ats;

    /** The way through the first {@code points} of these, in order: two or more. */
    FlightRoute(double[] xs, double[] zs, int points) {
        this.xs = Arrays.copyOf(xs, points);
        this.zs = Arrays.copyOf(zs, points);
        this.ats = new double[points];
        for (int i = 1; i < points; i++) {
            ats[i] = ats[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
    }

    /** How long the way is, across. */
    double length() {
        return ats[ats.length - 1];
    }

    /** The x of the point {@code along} the way (clamped to its ends). */
    double xAt(double along) {
        return at(xs, along);
    }

    /** The z of the point {@code along} the way (clamped to its ends). */
    double zAt(double along) {
        return at(zs, along);
    }

    private double at(double[] coords, double along) {
        int next = 1;
        while (next < ats.length - 1 && ats[next] < along) {
            next++;
        }
        double span = ats[next] - ats[next - 1];
        double share = span <= 0 ? 1.0 : Math.clamp((along - ats[next - 1]) / span, 0.0, 1.0);
        return coords[next - 1] + (coords[next] - coords[next - 1]) * share;
    }

    /**
     * How far along the way the point of it nearest {@code (x, z)} is: no further back than
     * {@code from} (where it had got to: a flier goes on, not back), and not much further on.
     */
    double nearest(double x, double z, double from) {
        double nearest = from;
        double nearestSq = Double.POSITIVE_INFINITY;
        for (int next = 1; next < ats.length; next++) {
            if (ats[next] < from || ats[next - 1] > from + REACH) {
                continue;
            }
            double span = ats[next] - ats[next - 1];
            double alongX = xs[next] - xs[next - 1];
            double alongZ = zs[next] - zs[next - 1];
            double share =
                    span <= 0 ? 0.0 : ((x - xs[next - 1]) * alongX + (z - zs[next - 1]) * alongZ) / (span * span);
            double earliest = Math.max(from, ats[next - 1]);
            double latest = Math.min(ats[next], from + REACH);
            double along = Math.max(earliest, Math.min(latest, ats[next - 1] + share * span));
            double offX = xAt(along) - x;
            double offZ = zAt(along) - z;
            double offSq = offX * offX + offZ * offZ;
            if (offSq < nearestSq) {
                nearestSq = offSq;
                nearest = along;
            }
        }
        return nearest;
    }
}
