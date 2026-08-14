package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.impl.click.ClickSpeedLimiter.ClickWindow;
import ac.grim.grimac.checks.impl.click.ClickSpeedLimiter.MovementType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClickSpeedLimiterTest {
    @Test
    void legacyAttacksExpireAfterTheTwentyTickWindow() {
        ClickWindow window = new ClickWindow(0);
        for (int i = 0; i < 3; i++) {
            window.recordAttack(0, true);
        }

        assertEquals(3, window.advance(0, true, MovementType.FLYING));
        for (int tick = 1; tick < 20; tick++) {
            assertEquals(3, window.advance(tick * 50L, true, MovementType.FLYING));
        }
        assertEquals(0, window.advance(1000, true, MovementType.FLYING));
    }

    @Test
    void modernAttacksArePlacedIntoTheirElapsedTickBuckets() {
        ClickWindow window = new ClickWindow(0);
        window.advance(0, false, MovementType.POSITION);
        window.recordAttack(10, false);
        window.recordAttack(60, false);

        assertEquals(2, window.advance(100, false, MovementType.FLYING));
        assertEquals(0, window.accuratePositionPackets());
    }

    @Test
    void longIdlePeriodsClearTheEntireWindow() {
        ClickWindow window = new ClickWindow(0);
        window.advance(0, false, MovementType.POSITION);
        window.recordAttack(10, false);
        window.advance(50, false, MovementType.POSITION);
        window.recordAttack(60, false);

        assertEquals(0, window.advance(1250, false, MovementType.FLYING));
    }

    @Test
    void consecutivePositionPacketsIncreaseAccuracyCounter() {
        ClickWindow window = new ClickWindow(0);
        window.advance(0, false, MovementType.POSITION);
        for (int tick = 1; tick <= 21; tick++) {
            window.advance(tick * 50L, false, MovementType.POSITION);
        }

        assertEquals(21, window.accuratePositionPackets());
    }

    @Test
    void blockWindowUsesAnExclusiveOneSecondBoundary() {
        assertTrue(ClickSpeedLimiter.isWithinBlockWindow(1999, 1000));
        assertFalse(ClickSpeedLimiter.isWithinBlockWindow(2000, 1000));
    }

    @Test
    void cpsIsClampedToTheSupportedRange() {
        assertEquals(8, ClickSpeedLimiter.clampCps(0));
        assertEquals(20, ClickSpeedLimiter.clampCps(20));
        assertEquals(40, ClickSpeedLimiter.clampCps(100));
    }
}
