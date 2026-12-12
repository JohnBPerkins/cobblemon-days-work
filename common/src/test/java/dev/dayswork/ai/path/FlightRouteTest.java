package dev.dayswork.ai.path;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FlightRouteTest {
    private static final double EPS = 1.0e-9;

    /** From (0, 0) east to (10, 0), then south to (10, 5). */
    private static FlightRoute turning() {
        return new FlightRoute(new double[] {0, 10, 10}, new double[] {0, 0, 5}, 3);
    }

    @Test
    void aStraightWayIsAsLongAsItsEndsAreApart() {
        FlightRoute route = new FlightRoute(new double[] {0, 3}, new double[] {0, 4}, 2);
        assertEquals(5, route.length(), EPS);
        assertEquals(1.5, route.xAt(2.5), EPS);
        assertEquals(2, route.zAt(2.5), EPS);
    }

    @Test
    void pointsOffItsEndsAreItsEnds() {
        FlightRoute route = turning();
        assertEquals(0, route.xAt(-3), EPS);
        assertEquals(0, route.zAt(-3), EPS);
        assertEquals(10, route.xAt(99), EPS);
        assertEquals(5, route.zAt(99), EPS);
    }

    @Test
    void aWayWithATurnGoesByIt() {
        FlightRoute route = turning();
        assertEquals(15, route.length(), EPS);
        assertEquals(10, route.xAt(10), EPS);
        assertEquals(0, route.zAt(10), EPS);
        assertEquals(10, route.xAt(12), EPS);
        assertEquals(2, route.zAt(12), EPS);
    }

    @Test
    void aWayWithNoLengthIsWhereItIs() {
        FlightRoute route = new FlightRoute(new double[] {2, 2}, new double[] {3, 3}, 2);
        assertEquals(0, route.length(), EPS);
        assertEquals(2, route.xAt(0), EPS);
        assertEquals(3, route.zAt(1), EPS);
        assertEquals(0, route.nearest(5, 5, 0), EPS);
    }

    @Test
    void theNearestPointToOneBesideTheWayIsAbreastOfIt() {
        assertEquals(4, turning().nearest(4, 1.5, 3), EPS);
    }

    @Test
    void oneCuttingTheCornerIsOnToTheNextLegOnceThatsNearer() {
        FlightRoute route = turning();
        // Inside the turn: nearer the first leg, then the second
        assertEquals(8, route.nearest(8, 1, 7), EPS);
        assertEquals(11, route.nearest(9.5, 1, 9), EPS);
    }

    @Test
    void itDoesntGoBack() {
        assertEquals(6, turning().nearest(4, 0, 6), EPS);
    }

    @Test
    void aWayThatComesBackNearItselfIsntSkippedAcross() {
        // Out east and back west half a block to the south: its end is right beside its start
        FlightRoute route = new FlightRoute(new double[] {0, 10, 10, 0}, new double[] {0, 0, 0.5, 0.5}, 4);
        assertEquals(1, route.nearest(1, 0.4, 0), EPS);
    }
}
