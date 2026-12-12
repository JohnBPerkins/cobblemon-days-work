package dev.dayswork.ai.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class FlightProfileTest {
    private static final double EPS = 1.0e-9;

    private static int[] flat(int n, int top) {
        int[] tops = new int[n];
        Arrays.fill(tops, top);
        return tops;
    }

    @Test
    void overFlatGroundItLeavesAndLandsAtASlantAndCrossesWithRoomToSpare() {
        FlightProfile profile = FlightProfile.over(flat(11, 64), 10);
        double[] expected = {64, 65, 66, 67, 67, 67, 67, 67, 66, 65, 64};
        for (int i = 0; i <= 10; i++) {
            assertEquals(expected[i], profile.heightAt(i), EPS, "at " + i);
        }
        assertEquals(64 + FlightProfile.CLEARANCE, profile.peak(), EPS);
    }

    @Test
    void aShortHopGoesNoHigherThanItsSlantsMeet() {
        FlightProfile profile = FlightProfile.over(flat(5, 64), 4);
        assertEquals(66, profile.peak(), EPS);
    }

    @Test
    void itClimbsNoSteeperThanItHasToOverSomethingTallOnTheWay() {
        int[] tops = flat(21, 64);
        tops[10] = 74; // a pillar 10 high halfway
        FlightProfile profile = FlightProfile.over(tops, 20);
        assertEquals(77, profile.heightAt(10), EPS);
        for (int i = 0; i < 20; i++) {
            double slope = Math.abs(profile.heightAt(i + 1) - profile.heightAt(i));
            assertTrue(slope <= FlightProfile.CLIMB + EPS, "too steep from " + i + ": " + slope);
        }
        // Straight off the ground there's no room: from its start it has to go straight up a way
        assertEquals(67, profile.heightAt(0), EPS);
    }

    @Test
    void itLandsOnItsTileFromAboveWhatsBesideIt() {
        int[] tops = flat(11, 64);
        tops[10] = 70; // a pillar to land on
        tops[9] = 70; // the pillar seen beside the way, as wide as its body
        FlightProfile profile = FlightProfile.over(tops, 10);
        assertEquals(70, profile.heightAt(10), EPS);
        assertEquals(71, profile.heightAt(9), EPS);
    }

    @Test
    void onTheGroundItHeadsUpAndAcrossAtTheSlant() {
        FlightProfile profile = FlightProfile.over(flat(11, 64), 10);
        double[] aim = profile.aim(0, 64, Double.POSITIVE_INFINITY);
        assertEquals(FlightProfile.LOOK_AHEAD, aim[0], EPS);
        assertEquals(64 + FlightProfile.LOOK_AHEAD * FlightProfile.CLIMB, aim[1], EPS);
    }

    @Test
    void wellBelowTheWayHereItGoesStraightUp() {
        int[] tops = flat(11, 64);
        tops[0] = 70; // a wall right beside its start
        FlightProfile profile = FlightProfile.over(tops, 10);
        double[] aim = profile.aim(0, 64, Double.POSITIVE_INFINITY);
        assertEquals(0, aim[0], EPS);
        assertEquals(70, aim[1], EPS);
    }

    @Test
    void itHeadsForWhatNeedsTheSteepestClimbSoItClearsEverythingBefore() {
        int[] tops = flat(11, 64);
        tops[2] = 67; // something near, then lower ground before the end of its look ahead
        FlightProfile profile = FlightProfile.over(tops, 10);
        double[] aim = profile.aim(1, profile.heightAt(1), Double.POSITIVE_INFINITY);
        assertEquals(1, aim[0], EPS);
        assertEquals(profile.heightAt(2), aim[1], EPS);
    }

    @Test
    void underACeilingItFliesNoHigher() {
        FlightProfile profile = FlightProfile.over(flat(11, 64), 10);
        double[] aim = profile.aim(2, 65.5, 65.5);
        assertEquals(FlightProfile.LOOK_AHEAD, aim[0], EPS);
        assertEquals(65.5, aim[1], EPS);
        // And doesn't go straight up for it, held down below the way
        assertTrue(profile.aim(3, 65.5, 65.5)[0] > 0);
    }

    @Test
    void fromUpHighItComesDownNoSteeperThanTheSlant() {
        FlightProfile profile = FlightProfile.over(flat(11, 64), 10);
        double[] aim = profile.aim(0, 80, Double.POSITIVE_INFINITY);
        assertEquals(80 - aim[0] * FlightProfile.CLIMB, aim[1], EPS);
    }

    @Test
    void nearTheEndItHeadsForItsTile() {
        FlightProfile profile = FlightProfile.over(flat(11, 64), 10);
        double[] aim = profile.aim(9, 65, Double.POSITIVE_INFINITY);
        assertEquals(1, aim[0], EPS);
        assertEquals(64, aim[1], EPS);
    }
}
