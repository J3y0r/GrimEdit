package ac.grim.grimac.ml;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RotationSequenceTest {

    @Test
    void requiresEqualLengthsAndAtLeastTwoDeltas() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new RotationSequence(new double[] {1.0, 2.0},
                                new double[] {1.0, 2.0, 3.0})),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new RotationSequence(new double[] {1.0},
                                new double[] {2.0})));
    }

    @Test
    void rejectsNonFiniteYawAndPitchValues() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new RotationSequence(new double[] {Double.NaN, 1.0},
                                new double[] {1.0, 2.0})),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new RotationSequence(new double[] {1.0, 2.0},
                                new double[] {Double.POSITIVE_INFINITY, 2.0})),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new RotationSequence(new double[] {Double.NEGATIVE_INFINITY, 1.0},
                                new double[] {1.0, 2.0})));
    }

    @Test
    void defensivelyCopiesInputArrays() {
        double[] yaw = {1.0, 2.0};
        double[] pitch = {3.0, 4.0};
        RotationSequence sequence = new RotationSequence(yaw, pitch);

        yaw[0] = 100.0;
        pitch[1] = 200.0;

        assertAll(
                () -> assertEquals(1.0, sequence.yawDeltaAt(0)),
                () -> assertEquals(4.0, sequence.pitchDeltaAt(1)));
    }
}
