package dev.dayswork.ai.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class FlightProfileTest {
    private static final double EPS = 1.0e-9;
    private static final double STEP = 0.25;
    private static final double GROUND = 64;

    /** Flat ground {@code length} blocks across, sampled every {@link #STEP}. */
    private static double[] flat(double length) {
        double[] tops = new double[(int) Math.round(length / STEP) + 1];
        Arrays.fill(tops, GROUND);
        return tops;
    }

    /** Something {@code high} above the ground on it from {@code from} to {@code to} blocks along. */
    private static void put(double[] tops, double from, double to, double high) {
        for (int i = (int) Math.round(from / STEP); i <= (int) Math.round(to / STEP); i++) {
            tops[i] = GROUND + high;
        }
    }

    private static FlightProfile over(double[] tops, double startY) {
        return FlightProfile.over(tops, (tops.length - 1) * STEP, startY);
    }

    /** The steepest it climbs (positive) or comes down (negative) between samples, blocks up a block across. */
    private static double steepest(FlightProfile profile, boolean up) {
        double steepest = 0;
        for (double along = 0; along + STEP <= profile.length() + EPS; along += STEP) {
            double slope = (profile.heightAt(along + STEP) - profile.heightAt(along)) / STEP;
            steepest = up ? Math.max(steepest, slope) : Math.min(steepest, slope);
        }
        return steepest;
    }

    private static void assertClears(FlightProfile profile, double... tops) {
        for (int i = 0; i < tops.length; i++) {
            assertTrue(profile.heightAt(i * STEP) >= tops[i] - EPS, "under what's below it at " + i * STEP);
        }
    }

    @Test
    void overFlatGroundItClimbsCrossesWithRoomToSpareAndComesDownAllAtASlant() {
        FlightProfile profile = over(flat(40), GROUND);
        assertEquals(GROUND, profile.heightAt(0), EPS);
        assertEquals(GROUND, profile.heightAt(40), EPS);
        assertEquals(GROUND + FlightProfile.CLEARANCE, profile.peak(), EPS);
        assertEquals(GROUND + FlightProfile.CLEARANCE, profile.heightAt(20), EPS);
        assertTrue(steepest(profile, true) <= FlightProfile.UP + EPS);
        assertTrue(steepest(profile, false) >= -FlightProfile.DOWN - EPS);
    }

    @Test
    void itLevelsOffAsItLands() {
        FlightProfile profile = over(flat(40), GROUND);
        double lastBlock = profile.heightAt(39) - profile.heightAt(40);
        double fourOut = profile.heightAt(35) - profile.heightAt(36);
        assertTrue(
                lastBlock < 0.5 * fourOut,
                "as steep onto its tile (" + lastBlock + ") as further out (" + fourOut + ")");
        assertTrue(lastBlock > 0, "not coming down onto its tile");
    }

    @Test
    void aShortHopGoesNoHigherThanItsClimbMeetsItsWayDown() {
        FlightProfile profile = over(flat(4), GROUND);
        assertTrue(profile.peak() > GROUND + 0.5, "doesn't leave the ground");
        assertTrue(profile.peak() < GROUND + FlightProfile.CLEARANCE - 1, "as high as a long flight");
    }

    @Test
    void oneInTheAirAlreadyHoldsItsHeightForAHopAndClimbsForATrip() {
        double startY = GROUND + 0.4;
        FlightProfile hop = over(flat(FlightProfile.HOP), startY);
        assertEquals(startY, hop.peak(), EPS);
        assertEquals(GROUND, hop.heightAt(FlightProfile.HOP), EPS);

        FlightProfile trip = over(flat(40), startY);
        assertEquals(GROUND + FlightProfile.CLEARANCE, trip.peak(), EPS);
    }

    @Test
    void fromHigherThanItsWayItComesDownToItAtASlant() {
        double startY = GROUND + 10;
        FlightProfile profile = over(flat(40), startY);
        assertEquals(startY, profile.heightAt(0), EPS);
        assertEquals(startY, profile.peak(), EPS);
        assertTrue(steepest(profile, false) >= -FlightProfile.DIVE - EPS);
        assertEquals(GROUND + FlightProfile.CLEARANCE, profile.heightAt(20), EPS);
    }

    @Test
    void aFenceBeforeItsTileHasItsWholeWayDownSteeperNotADropBehindTheFence() {
        double[] tops = flat(40);
        put(tops, 36, 37, 1.5); // 3 to 4 blocks out
        FlightProfile profile = over(tops, GROUND);
        assertClears(profile, tops);
        assertTrue(profile.heightAt(37) >= GROUND + 1.5 + FlightProfile.MARGIN - EPS, "not clear of the fence");
        assertTrue(
                steepest(profile, false) >= -FlightProfile.STEEPER * FlightProfile.DOWN - EPS,
                "drops behind the fence: " + steepest(profile, false));
    }

    @Test
    void aFenceAfterItsStartHasItsWholeClimbSteeperNotAWallOfOne() {
        double[] tops = flat(40);
        put(tops, 1.5, 2.25, 1.5);
        FlightProfile profile = over(tops, GROUND);
        assertClears(profile, tops);
        assertTrue(
                steepest(profile, true) <= FlightProfile.STEEPER * FlightProfile.UP + EPS,
                "a wall of a climb: " + steepest(profile, true));
        assertTrue(steepest(profile, true) > FlightProfile.UP + EPS, "no steeper for the fence");
    }

    @Test
    void whatTheresNoRoomToClearGentlyItGoesOverAsSteepAsItTakes() {
        double[] tops = flat(40);
        put(tops, 0.5, 1.5, 6); // a wall beside its start
        put(tops, 38.5, 39.5, 6); // and one beside its tile
        FlightProfile profile = over(tops, GROUND);
        assertClears(profile, tops);
        assertTrue(steepest(profile, true) <= FlightProfile.STEEP + EPS);
        assertTrue(steepest(profile, false) >= -FlightProfile.STEEP - EPS);
        // Straight up from where it is, and straight down onto its tile: there's no slant that
        // clears the walls
        assertTrue(profile.heightAt(0) > GROUND + 4, "starts under the wall beside it");
        assertTrue(profile.heightAt(40) > GROUND + 4, "comes in under the wall beside its tile");
        // Over each wall it flies on from up there: not back down behind the one, to climb again,
        // or down before the other, to climb over it
        assertUpThenDown(profile, 0, 20);
        assertUpThenDown(profile, 20, 40);
    }

    /** Between these it climbs (or stays level), then comes down (or stays level): once, not down and up again. */
    private static void assertUpThenDown(FlightProfile profile, double from, double to) {
        boolean comingDown = false;
        for (double along = from; along + STEP <= to + EPS; along += STEP) {
            double change = profile.heightAt(along + STEP) - profile.heightAt(along);
            assertFalse(comingDown && change > EPS, "climbs again at " + along);
            comingDown |= change < -EPS;
        }
    }

    @Test
    void itHoldsItsHeightBetweenThingsItGoesOverNotDownAndUpWithEachOne() {
        double[] tops = flat(60);
        put(tops, 8, 8.5, 1.5); // a fence
        put(tops, 15, 18, 5); // a tree
        put(tops, 24, 24.5, 1.5); // another fence
        put(tops, 29, 31, 4); // and a lower tree
        FlightProfile profile = over(tops, GROUND);
        assertClears(profile, tops);
        assertUpThenDown(profile, 0, 60);
        // Up over the higher tree by as much as it flies over the ground, and no higher before it
        assertEquals(GROUND + 5 + FlightProfile.CLEARANCE, profile.peak(), EPS);
        assertTrue(profile.heightAt(6) < GROUND + 5, "up at the tree's height from the start");
        // Past the last of them it's back down to the ground's
        assertEquals(GROUND + FlightProfile.CLEARANCE, profile.heightAt(44), EPS);
    }

    @Test
    void overGroundThatFallsAwayItComesDownWithIt() {
        double[] tops = flat(60);
        put(tops, 0, 20, 8); // off a hilltop
        FlightProfile profile = over(tops, GROUND + 8);
        assertUpThenDown(profile, 0, 60);
        assertEquals(GROUND + FlightProfile.CLEARANCE, profile.heightAt(44), EPS);
    }

    @Test
    void itLandsOnTopOfAPillar() {
        double[] tops = flat(20);
        tops[tops.length - 1] = GROUND + 6;
        FlightProfile profile = over(tops, GROUND);
        assertEquals(GROUND + 6, profile.heightAt(20), EPS);
        assertTrue(profile.heightAt(19) > GROUND + 6, "comes up at its tile from below");
    }

    @Test
    void theWayDownIsLevelAtItsTileAndASlantFurtherOut() {
        assertEquals(0, FlightProfile.landing(0), EPS);
        assertEquals(FlightProfile.TOUCH_DOWN, FlightProfile.landing(1.0e-6) / 1.0e-6, 1.0e-3);
        double out = FlightProfile.FLARE + 2;
        assertEquals(FlightProfile.DOWN, FlightProfile.landing(out + 1) - FlightProfile.landing(out), EPS);
        // No step where the levelling off starts
        assertEquals(
                FlightProfile.landing(FlightProfile.FLARE),
                FlightProfile.landing(FlightProfile.FLARE + 1.0e-9),
                1.0e-6);
    }

    @Test
    void aRunIsClearOfWhatASteeperClimbOrWayDownGetsOver() {
        double[] run = flat(5);
        assertTrue(FlightProfile.climbsOver(run, STEP, GROUND));
        assertTrue(FlightProfile.landsOver(run, STEP, GROUND));

        double[] fenceFarOut = flat(5);
        put(fenceFarOut, 3, 3.5, 1.5);
        assertTrue(FlightProfile.climbsOver(fenceFarOut, STEP, GROUND));
        assertTrue(FlightProfile.landsOver(fenceFarOut, STEP, GROUND));

        double[] fenceNear = flat(5);
        put(fenceNear, 0.75, 1, 1.5);
        assertFalse(FlightProfile.climbsOver(fenceNear, STEP, GROUND));
        assertFalse(FlightProfile.landsOver(fenceNear, STEP, GROUND));

        // A climb gets over a fence sooner than a way down, which levels off, gets down behind one
        double[] fenceBetween = flat(5);
        put(fenceBetween, 1.5, 2, 1.5);
        assertTrue(FlightProfile.climbsOver(fenceBetween, STEP, GROUND));
        assertFalse(FlightProfile.landsOver(fenceBetween, STEP, GROUND));
    }
}
