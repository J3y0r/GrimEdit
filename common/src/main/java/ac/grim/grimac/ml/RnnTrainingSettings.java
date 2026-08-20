package ac.grim.grimac.ml;

public record RnnTrainingSettings(
        double learningRate,
        double dropoutRate,
        double recurrentDropoutRate,
        double weightDecay,
        double gradientClip,
        double labelSmoothing,
        int batchSize) {

    public RnnTrainingSettings {
        requirePositiveFinite(learningRate, "learningRate");
        requireRate(dropoutRate, "dropoutRate");
        requireRate(recurrentDropoutRate, "recurrentDropoutRate");
        requireNonNegativeFinite(weightDecay, "weightDecay");
        requirePositiveFinite(gradientClip, "gradientClip");
        requireRate(labelSmoothing, "labelSmoothing");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
    }

    public static RnnTrainingSettings mxDefaults() {
        return new RnnTrainingSettings(0.0003, 0.1, 0.2, 1e-3, 5.0, 0.1, 16);
    }

    private static void requireRate(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0 || value >= 1.0) {
            throw new IllegalArgumentException(name + " must be finite and in [0, 1)");
        }
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be positive and finite");
        }
    }

    private static void requireNonNegativeFinite(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be non-negative and finite");
        }
    }
}
