package ac.grim.grimac.ml;

final class AdamW {

    private static final double BETA_ONE = 0.9;
    private static final double BETA_TWO = 0.999;
    private static final double EPSILON = 1e-8;

    private long step;

    long step() {
        return step;
    }

    void setStep(long step) {
        this.step = step;
    }

    void incrementStep() {
        step++;
    }

    void update(Parameter parameter, double gradientScale, RnnCore.TrainingConfig config) {
        double correctionOne = 1.0 - Math.pow(BETA_ONE, step);
        double correctionTwo = 1.0 - Math.pow(BETA_TWO, step);
        for (int i = 0; i < parameter.values.length; i++) {
            double gradient = parameter.gradients[i] * gradientScale;
            if (!Double.isFinite(gradient)) {
                gradient = 0.0;
            }
            gradient = Math.max(-config.gradientClip, Math.min(config.gradientClip, gradient));
            parameter.values[i] -= config.learningRate * config.weightDecay * parameter.values[i];
            parameter.firstMoments[i] = BETA_ONE * parameter.firstMoments[i]
                    + (1.0 - BETA_ONE) * gradient;
            parameter.secondMoments[i] = BETA_TWO * parameter.secondMoments[i]
                    + (1.0 - BETA_TWO) * gradient * gradient;
            double first = parameter.firstMoments[i] / correctionOne;
            double second = parameter.secondMoments[i] / correctionTwo;
            parameter.values[i] -= config.learningRate * first / (Math.sqrt(second) + EPSILON);
        }
    }
}
