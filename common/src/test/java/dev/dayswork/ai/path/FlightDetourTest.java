package dev.dayswork.ai.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FlightDetourTest {
    private static final double GROUND = 64;
    // A small bird's
    private static final double HALF = 0.25;
    private static final double STEP = 0.05;

    /** Flat ground with things on it, a column each. */
    private static final class Land implements FlightDetour.Tops {
        private final Map<Long, Double> high = new HashMap<>();

        Land put(int x, int z, double height) {
            high.put(((long) x << 32) | (z & 0xFFFFFFFFL), GROUND + height);
            return this;
        }

        @Override
        public double at(int x, int z) {
            return high.getOrDefault(((long) x << 32) | (z & 0xFFFFFFFFL), GROUND);
        }

        /** The highest top under a flier {@link #HALF} its width across, its middle at {@code (x, z)}. */
        double under(double x, double z) {
            double top = GROUND;
            for (int columnX = (int) Math.floor(x - HALF); columnX <= (int) Math.floor(x + HALF); columnX++) {
                for (int columnZ = (int) Math.floor(z - HALF); columnZ <= (int) Math.floor(z + HALF); columnZ++) {
                    top = Math.max(top, at(columnX, columnZ));
                }
            }
            return top;
        }
    }

    /** The way from {@code (fromX, fromZ)} to {@code (toX, toZ)} by the points it's to turn at: x then z of each. */
    private static double[] way(Land land, double fromX, double fromZ, double toX, double toZ) {
        double[] round = FlightDetour.round(fromX, GROUND, fromZ, toX, GROUND, toZ, HALF, land);
        double[] way = new double[round.length + 4];
        way[0] = fromX;
        way[1] = fromZ;
        System.arraycopy(round, 0, way, 2, round.length);
        way[way.length - 2] = toX;
        way[way.length - 1] = toZ;
        return way;
    }

    /** How high above the ground the highest thing under the flier is, anywhere along {@code way}. */
    private static double goesOver(Land land, double... way) {
        return goesOver(land, 0, way);
    }

    /** As {@link #goesOver(Land, double...)}, from {@code out} blocks out from where {@code way} starts. */
    private static double goesOver(Land land, double out, double... way) {
        double highest = GROUND;
        for (int i = 2; i < way.length; i += 2) {
            double across = Math.hypot(way[i] - way[i - 2], way[i + 1] - way[i - 1]);
            for (double along = 0; along <= across; along += STEP) {
                double share = across == 0 ? 0 : along / across;
                double x = way[i - 2] + (way[i] - way[i - 2]) * share;
                double z = way[i - 1] + (way[i + 1] - way[i - 1]) * share;
                if (Math.hypot(x - way[0], z - way[1]) >= out) {
                    highest = Math.max(highest, land.under(x, z));
                }
            }
        }
        return highest - GROUND;
    }

    private static double length(double... way) {
        double length = 0;
        for (int i = 2; i < way.length; i += 2) {
            length += Math.hypot(way[i] - way[i - 2], way[i + 1] - way[i - 1]);
        }
        return length;
    }

    @Test
    void overOpenGroundItsStraightThere() {
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 20.5, GROUND, 7.5, HALF, new Land()).length);
    }

    @Test
    void itGoesRoundALampPostNotOverIt() {
        Land land = new Land().put(10, 0, 5);
        double[] way = way(land, 0.5, 0.5, 20.5, 0.5);
        assertTrue(way.length > 4, "straight over the post");
        assertEquals(0, goesOver(land, way), 0);
        assertTrue(length(way) < 21, "a long way round (" + length(way) + ")");
    }

    @Test
    void itGoesRoundAPostOffToOneSideOnTheSideItsNot() {
        // Two columns, the way a post with an arm out is: more of it to the south of the way
        Land land = new Land().put(10, 0, 5).put(10, 1, 5);
        double[] way = way(land, 0.5, 0.5, 20.5, 0.5);
        assertEquals(0, goesOver(land, way), 0);
        assertTrue(way[3] < 0, "round the long side of it (by z " + way[3] + ")");
    }

    @Test
    void itGoesRoundEachOfSeveralPosts() {
        Land land = new Land().put(6, 0, 5).put(12, 1, 5).put(18, 0, 5);
        double[] way = way(land, 0.5, 0.5, 24.5, 0.5);
        assertEquals(0, goesOver(land, way), 0);
        assertTrue(length(way) < 25.5, "a long way round (" + length(way) + ")");
    }

    @Test
    void itGoesOverAWallThatsALongWayRound() {
        Land land = new Land();
        for (int z = -20; z <= 20; z++) {
            land.put(10, z, 3);
        }
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 20.5, GROUND, 0.5, HALF, land).length);
    }

    @Test
    void itGoesThroughAGapInAWallThatsNear() {
        Land land = new Land();
        for (int z = -20; z <= 20; z++) {
            if (z < 2 || z > 4) {
                land.put(10, z, 3);
            }
        }
        double[] way = way(land, 0.5, 0.5, 20.5, 0.5);
        assertEquals(0, goesOver(land, way), 0);
    }

    @Test
    void itGoesOverAFenceAndRoundThePostBehindIt() {
        Land land = new Land().put(14, 0, 5);
        for (int z = -20; z <= 20; z++) {
            land.put(7, z, 1.5);
        }
        double[] way = way(land, 0.5, 0.5, 20.5, 0.5);
        assertEquals(1.5, goesOver(land, way), 0);
    }

    @Test
    void itDoesntGoRoundAFenceItsQuickerOver() {
        Land land = new Land();
        for (int z = -3; z <= 3; z++) {
            land.put(10, z, 1.5);
        }
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 20.5, GROUND, 0.5, HALF, land).length);
    }

    @Test
    void itLandsBesideAPostFromItsOpenSide() {
        // Its tile right behind the post
        Land land = new Land().put(10, 0, 5);
        double[] way = way(land, 0.5, 0.5, 11.5, 0.5);
        assertEquals(0, goesOver(land, way), 0);
    }

    @Test
    void itTakesOffFromBesideAPostRoundIt() {
        Land land = new Land().put(1, 0, 5);
        double[] way = way(land, 0.5, 0.5, 11.5, 0.5);
        assertEquals(0, goesOver(land, way), 0);
    }

    @Test
    void fromRightBesideAPostTheEdgeOfItOverThePostsColumnItGoesRoundIt() {
        // Its middle a tenth of a block from the post's column, on its way past the post
        Land land = new Land().put(1, 0, 5);
        double[] way = way(land, 0.9, 0.5, 11.5, 0.5);
        assertTrue(way.length > 4, "straight on into the post");
        assertEquals(0, goesOver(land, 1, way), 0);
    }

    @Test
    void fromRightBesideAPostItsStraightOffAwayFromIt() {
        Land land = new Land().put(1, 0, 5);
        assertEquals(0, FlightDetour.round(0.9, GROUND, 0.5, -10.5, GROUND, 0.5, HALF, land).length);
    }

    @Test
    void whatsNoHigherThanItsEndsIsntGoneRound() {
        // Up on a roof, to another: the chimney between is lower than both
        Land land = new Land().put(0, 0, 6).put(20, 0, 6).put(10, 0, 5);
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 20.5, GROUND, 0.5, HALF, land).length);
    }

    @Test
    void aSlabsWorthOfBumpIsntGoneRound() {
        Land land = new Land().put(10, 0, 0.5);
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 20.5, GROUND, 0.5, HALF, land).length);
    }

    @Test
    void tooFarApartToLookItsStraightThere() {
        Land land = new Land().put(40, 40, 5);
        assertEquals(0, FlightDetour.round(0.5, GROUND, 0.5, 80.5, GROUND, 80.5, HALF, land).length);
    }
}
