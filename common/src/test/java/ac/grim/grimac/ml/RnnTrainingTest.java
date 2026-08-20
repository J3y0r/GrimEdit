package ac.grim.grimac.ml;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RnnTrainingTest {

    @Test
    void oneEpochOnBalancedDeterministicSamplesProducesFiniteMetrics() {
        RnnModel model = new RnnModel();
        model.setTrainingSettings(new RnnTrainingSettings(
                0.001, 0.0, 0.0, 0.0, 5.0, 0.0, 4));
        List<RnnTrainingSample> samples = List.of(
                sample(false, 0.15, 0.02),
                sample(false, 0.25, 0.03),
                sample(true, 3.0, 0.45),
                sample(true, 4.0, 0.55));

        RnnTrainingResult result = model.train(samples, 1);
        double prediction = model.predict(sample(false, 0.20, 0.025).sequence());

        assertAll(
                () -> assertEquals(1, result.requestedEpochs()),
                () -> assertEquals(1, result.selectedEpoch()),
                () -> assertProbability(result.decisionThreshold()),
                () -> assertProbability(result.precision()),
                () -> assertProbability(result.recall()),
                () -> assertProbability(result.f1()),
                () -> assertProbability(result.falsePositiveRate()),
                () -> assertProbability(result.rocAuc()),
                () -> assertProbability(result.precisionRecallAuc()),
                () -> assertTrue(Double.isFinite(result.validationLoss())),
                () -> assertProbability(prediction));
    }

    private static RnnTrainingSample sample(boolean positive, double scale, double wobble) {
        double[] yaw = new double[8];
        double[] pitch = new double[8];
        for (int index = 0; index < yaw.length; index++) {
            yaw[index] = scale * (index + 1) + Math.sin(index) * wobble;
            pitch[index] = scale * 0.5 * (index + 1) - Math.cos(index) * wobble;
        }
        return new RnnTrainingSample(new RotationSequence(yaw, pitch), positive);
    }

    private static void assertProbability(double value) {
        assertTrue(Double.isFinite(value) && value >= 0.0 && value <= 1.0,
                () -> "expected finite probability, got " + value);
    }
}
