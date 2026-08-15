package ac.grim.grimac.checks.impl.aim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AimRotationMathTest {
    @Test
    void matchesIntaveSnapThresholds() {
        assertTrue(AimRotationMath.isSnap(8.9, 40.1, 8.9));
        assertFalse(AimRotationMath.isSnap(9, 40.1, 8.9));
        assertFalse(AimRotationMath.isSnap(8.9, 40, 8.9));
    }

    @Test
    void matchesIntaveModuloResetThresholds() {
        assertTrue(AimRotationMath.isModuloReset(10, 111));
        assertTrue(AimRotationMath.isModuloReset(-250, 0));
        assertFalse(AimRotationMath.isModuloReset(0, 100));
        assertFalse(AimRotationMath.isModuloReset(0, 361));
    }

    @Test
    void calculatesRotationGcdWithRelativePrecision() {
        assertEquals(0.1, AimRotationMath.rotationGcd(0.3, 0.2), 1.0E-9);
        assertEquals(0.25, AimRotationMath.rotationGcd(1, 0.25), 1.0E-9);
    }

    @Test
    void calculatesPopulationStandardDeviation() {
        assertEquals(Math.sqrt(2D / 3D), AimRotationMath.standardDeviation(List.of(1D, 2D, 3D)), 1.0E-9);
    }
}
