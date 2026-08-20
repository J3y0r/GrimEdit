package ac.grim.grimac.ml;

public record RnnTrainingResult(
        int requestedEpochs,
        int selectedEpoch,
        double decisionThreshold,
        double precision,
        double recall,
        double f1,
        double falsePositiveRate,
        double rocAuc,
        double precisionRecallAuc,
        double validationLoss) {
}
