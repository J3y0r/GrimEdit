package ac.grim.grimac.ml;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class RnnModel {

    public static final int FILE_MAGIC = 0x524E4E36;
    public static final int FILE_VERSION = 6;

    private static final int HYBRID_INPUT_MODE = 2;
    private static final int ATTENTION_POOLING_MODE = 3;
    private static final double DEFAULT_DECISION_THRESHOLD = 0.60;
    private static final double CHECKPOINT_MIN_RECALL = 0.75;
    private static final int TRAINING_CHUNK_SIZE = 150;

    private final ReentrantReadWriteLock weightsLock = new ReentrantReadWriteLock();
    private final Random random = new Random(42L);
    private final RnnCore core = new RnnCore(random);

    private RnnTrainingSettings trainingSettings = RnnTrainingSettings.mxDefaults();
    private double decisionThreshold = DEFAULT_DECISION_THRESHOLD;
    private long trainingStep;

    public RnnModel() {
    }

    public static RnnModel load(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream input = new BufferedInputStream(Files.newInputStream(path))) {
            return load(input);
        }
    }

    public static RnnModel load(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        RnnModel model = new RnnModel();
        model.readModel(input);
        return model;
    }

    public double predict(RotationSequence sequence) {
        Objects.requireNonNull(sequence, "sequence");
        weightsLock.readLock().lock();
        try {
            double probability = core.predict(sequence);
            if (!Double.isFinite(probability)) return 0.5;
            return Math.max(0.0, Math.min(1.0, probability));
        } finally {
            weightsLock.readLock().unlock();
        }
    }

    public boolean classify(RotationSequence sequence) {
        weightsLock.readLock().lock();
        try {
            double probability = core.predict(Objects.requireNonNull(sequence, "sequence"));
            return Double.isFinite(probability) && probability >= decisionThreshold;
        } finally {
            weightsLock.readLock().unlock();
        }
    }

    public double decisionThreshold() {
        weightsLock.readLock().lock();
        try {
            return decisionThreshold;
        } finally {
            weightsLock.readLock().unlock();
        }
    }

    public void setDecisionThreshold(double decisionThreshold) {
        if (!Double.isFinite(decisionThreshold)
                || decisionThreshold < 0.0 || decisionThreshold > 1.0) {
            throw new IllegalArgumentException("decisionThreshold must be finite and in [0, 1]");
        }
        weightsLock.writeLock().lock();
        try {
            this.decisionThreshold = decisionThreshold;
        } finally {
            weightsLock.writeLock().unlock();
        }
    }

    public RnnTrainingSettings trainingSettings() {
        weightsLock.readLock().lock();
        try {
            return trainingSettings;
        } finally {
            weightsLock.readLock().unlock();
        }
    }

    public void setTrainingSettings(RnnTrainingSettings trainingSettings) {
        weightsLock.writeLock().lock();
        try {
            this.trainingSettings = Objects.requireNonNull(trainingSettings, "trainingSettings");
        } finally {
            weightsLock.writeLock().unlock();
        }
    }

    public int parameterCount() {
        return core.parameterCount();
    }

    public RnnTrainingResult train(List<RnnTrainingSample> samples, int epochs) {
        Objects.requireNonNull(samples, "samples");
        if (samples.isEmpty()) throw new IllegalArgumentException("samples must not be empty");
        if (epochs < 1) throw new IllegalArgumentException("epochs must be positive");
        List<RnnTrainingSample> dataset = List.copyOf(samples);
        weightsLock.writeLock().lock();
        try {
            return trainLocked(dataset, epochs);
        } finally {
            weightsLock.writeLock().unlock();
        }
    }

    public void save(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (OutputStream output = new BufferedOutputStream(Files.newOutputStream(path))) {
            save(output);
        }
    }

    public void save(OutputStream output) throws IOException {
        Objects.requireNonNull(output, "output");
        weightsLock.readLock().lock();
        try {
            DataOutputStream data = new DataOutputStream(output);
            data.writeInt(FILE_MAGIC);
            data.writeInt(FILE_VERSION);
            data.writeInt(RnnCore.INPUT_SIZE);
            data.writeInt(RnnCore.HIDDEN_SIZE);
            data.writeInt(RnnCore.LAYER_COUNT);
            data.writeBoolean(RnnCore.BIDIRECTIONAL);
            data.writeInt(HYBRID_INPUT_MODE);
            data.writeInt(ATTENTION_POOLING_MODE);
            data.writeDouble(trainingSettings.learningRate());
            data.writeDouble(trainingSettings.dropoutRate());
            data.writeDouble(trainingSettings.recurrentDropoutRate());
            data.writeDouble(trainingSettings.weightDecay());
            data.writeDouble(trainingSettings.gradientClip());
            data.writeDouble(trainingSettings.labelSmoothing());
            data.writeInt(trainingSettings.batchSize());
            data.writeLong(trainingStep);
            data.writeLong(core.optimizerStep());
            core.writeWeights(data);
            data.writeDouble(decisionThreshold);
            data.flush();
        } finally {
            weightsLock.readLock().unlock();
        }
    }

    private void readModel(InputStream input) throws IOException {
        weightsLock.writeLock().lock();
        try {
            DataInputStream data = new DataInputStream(input);
            int magic = data.readInt();
            if (magic != FILE_MAGIC) {
                throw new ModelFormatException(String.format(
                        "Invalid RNN model magic: 0x%08X", magic));
            }
            int version = data.readInt();
            if (version != FILE_VERSION) {
                throw new ModelFormatException("Unsupported RNN model version: " + version);
            }
            int inputSize = data.readInt();
            int hiddenSize = data.readInt();
            int layers = data.readInt();
            boolean bidirectional = data.readBoolean();
            if (inputSize != RnnCore.INPUT_SIZE || hiddenSize != RnnCore.HIDDEN_SIZE
                    || layers != RnnCore.LAYER_COUNT || bidirectional != RnnCore.BIDIRECTIONAL) {
                throw new ModelFormatException("RNN model architecture mismatch");
            }
            int inputMode = data.readInt();
            int poolingMode = data.readInt();
            if (inputMode != HYBRID_INPUT_MODE || poolingMode != ATTENTION_POOLING_MODE) {
                throw new ModelFormatException("Expected HYBRID input and ATTENTION pooling, got "
                        + inputMode + " and " + poolingMode);
            }
            double learningRate = readFinite(data, "learning rate");
            double dropoutRate = readFinite(data, "dropout rate");
            double recurrentDropoutRate = readFinite(data, "recurrent dropout rate");
            double weightDecay = readFinite(data, "weight decay");
            double gradientClip = readFinite(data, "gradient clip");
            double labelSmoothing = readFinite(data, "label smoothing");
            int batchSize = data.readInt();
            try {
                trainingSettings = new RnnTrainingSettings(learningRate, dropoutRate,
                        recurrentDropoutRate, weightDecay, gradientClip,
                        labelSmoothing, batchSize);
            } catch (IllegalArgumentException exception) {
                throw new ModelFormatException("Invalid training settings in RNN model", exception);
            }
            trainingStep = data.readLong();
            if (trainingStep < 0) {
                throw new ModelFormatException("Negative model training step: " + trainingStep);
            }
            core.setOptimizerStep(data.readLong());
            core.readWeights(data);
            decisionThreshold = readFinite(data, "decision threshold");
            if (decisionThreshold < 0.0 || decisionThreshold > 1.0) {
                throw new ModelFormatException(
                        "Decision threshold outside [0, 1]: " + decisionThreshold);
            }
        } catch (EOFException exception) {
            throw new ModelFormatException("Truncated RNN model file", exception);
        } finally {
            weightsLock.writeLock().unlock();
        }
    }

    private RnnTrainingResult trainLocked(List<RnnTrainingSample> dataset, int epochs) {
        checkCancelled();
        double initialThreshold = decisionThreshold;
        ModelSnapshot initialSnapshot = snapshot();
        ModelSnapshot bestSnapshot = null;
        int bestEpoch = -1;
        double bestPrecisionRecallAuc = Double.NEGATIVE_INFINITY;
        double bestRocAuc = 0.0;
        double bestValidationLoss = Double.POSITIVE_INFINITY;
        ThresholdMetrics bestThresholdMetrics = null;

        List<RnnTrainingSample> shuffled = new ArrayList<>(dataset);
        Collections.shuffle(shuffled, random);
        int total = shuffled.size();
        int splitIndex = total == 1 ? 1 : (int) Math.floor(total * 0.8);
        if (total > 1) splitIndex = Math.max(1, Math.min(splitIndex, total - 1));
        List<RnnTrainingSample> training = new ArrayList<>(shuffled.subList(0, splitIndex));
        List<RnnTrainingSample> validation = splitIndex < total
                ? new ArrayList<>(shuffled.subList(splitIndex, total)) : List.of();

        for (int epoch = 0; epoch < epochs; epoch++) {
            checkCancelled();
            trainOneEpoch(training);
            DatasetMetrics validationMetrics = evaluate(validation, initialThreshold);
            ThresholdMetrics thresholdMetrics = selectBestThreshold(
                    validationMetrics.predictions, initialThreshold);
            double rocAuc = rocAuc(validationMetrics.predictions);
            double precisionRecallAuc = precisionRecallAuc(validationMetrics.predictions);
            if (isBetterCheckpoint(thresholdMetrics, bestThresholdMetrics,
                    precisionRecallAuc, bestPrecisionRecallAuc, rocAuc, bestRocAuc,
                    validationMetrics.averageLoss, bestValidationLoss)) {
                decisionThreshold = thresholdMetrics.threshold;
                bestSnapshot = snapshot();
                bestEpoch = epoch + 1;
                bestPrecisionRecallAuc = precisionRecallAuc;
                bestRocAuc = rocAuc;
                bestValidationLoss = validationMetrics.averageLoss;
                bestThresholdMetrics = thresholdMetrics;
            }
        }

        if (bestSnapshot == null) {
            restore(initialSnapshot);
            return new RnnTrainingResult(epochs, 0, decisionThreshold,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        }

        restore(initialSnapshot);
        decisionThreshold = bestThresholdMetrics.threshold;
        List<RnnTrainingSample> fullTraining = new ArrayList<>(dataset);
        double bestFinalScore = -1.0;
        double bestFinalFalsePositiveRate = Double.POSITIVE_INFINITY;
        ModelSnapshot bestFinalSnapshot = null;
        for (int epoch = 0; epoch < bestEpoch; epoch++) {
            checkCancelled();
            trainOneEpoch(fullTraining);
            DatasetMetrics metrics = evaluate(fullTraining, decisionThreshold);
            ThresholdMetrics fixed = thresholdMetrics(metrics, decisionThreshold);
            double score = fixed.recall >= CHECKPOINT_MIN_RECALL ? fixed.precision : fixed.f1;
            if (score > bestFinalScore + 1e-9
                    || (Math.abs(score - bestFinalScore) <= 1e-9
                    && fixed.falsePositiveRate < bestFinalFalsePositiveRate)) {
                bestFinalScore = score;
                bestFinalFalsePositiveRate = fixed.falsePositiveRate;
                bestFinalSnapshot = snapshot();
            }
        }
        if (bestFinalSnapshot != null) restore(bestFinalSnapshot);
        decisionThreshold = bestThresholdMetrics.threshold;
        return new RnnTrainingResult(epochs, bestEpoch, decisionThreshold,
                bestThresholdMetrics.precision, bestThresholdMetrics.recall,
                bestThresholdMetrics.f1, bestThresholdMetrics.falsePositiveRate,
                bestRocAuc, bestPrecisionRecallAuc, bestValidationLoss);
    }

    private void trainOneEpoch(List<RnnTrainingSample> dataset) {
        Collections.shuffle(dataset, random);
        List<RnnCore.TrainingItem> batch = new ArrayList<>(trainingSettings.batchSize());
        double smoothing = trainingSettings.labelSmoothing();
        for (RnnTrainingSample sample : dataset) {
            checkCancelled();
            double label = sample.positive() ? 1.0 : 0.0;
            if (smoothing > 0.0) label = label * (1.0 - smoothing) + 0.5 * smoothing;
            RotationSequence sequence = sample.sequence();
            for (int start = 0; start < sequence.length(); start += TRAINING_CHUNK_SIZE) {
                checkCancelled();
                int end = Math.min(sequence.length(), start + TRAINING_CHUNK_SIZE);
                if (end - start < 2) continue;
                batch.add(new RnnCore.TrainingItem(slice(sequence, start, end), label));
                if (batch.size() >= trainingSettings.batchSize()) {
                    applyBatch(batch);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) applyBatch(batch);
    }

    private void applyBatch(List<RnnCore.TrainingItem> batch) {
        RnnCore.TrainingConfig config = new RnnCore.TrainingConfig(
                trainingSettings.learningRate(), trainingSettings.dropoutRate(),
                trainingSettings.recurrentDropoutRate(), trainingSettings.weightDecay(),
                trainingSettings.gradientClip());
        RnnCore.BatchResult result = core.trainBatch(batch, config, random);
        if (result.used() > 0) trainingStep++;
    }

    private DatasetMetrics evaluate(List<RnnTrainingSample> dataset, double threshold) {
        DatasetMetrics metrics = new DatasetMetrics();
        for (RnnTrainingSample sample : dataset) {
            checkCancelled();
            double label = sample.positive() ? 1.0 : 0.0;
            double probability = core.predict(sample.sequence());
            if (!Double.isFinite(probability)) continue;
            probability = Math.max(1e-15, Math.min(1.0 - 1e-15, probability));
            metrics.lossSum -= label * Math.log(probability)
                    + (1.0 - label) * Math.log(1.0 - probability);
            metrics.predictions.add(new Prediction(probability, label));
            metrics.used++;
        }
        if (metrics.used > 0) metrics.averageLoss = metrics.lossSum / metrics.used;
        return metrics;
    }

    private ThresholdMetrics selectBestThreshold(List<Prediction> predictions, double fallback) {
        ThresholdMetrics best = thresholdMetrics(predictions, fallback);
        if (predictions.isEmpty()) return best;
        List<Prediction> sorted = new ArrayList<>(predictions);
        sorted.sort((first, second) -> Double.compare(second.probability, first.probability));
        long totalPositive = sorted.stream().filter(value -> value.label >= 0.5).count();
        long totalNegative = sorted.size() - totalPositive;
        long truePositive = 0;
        long falsePositive = 0;
        int index = 0;
        while (index < sorted.size()) {
            double score = sorted.get(index).probability;
            while (index < sorted.size()
                    && Double.compare(sorted.get(index).probability, score) == 0) {
                if (sorted.get(index).label >= 0.5) truePositive++;
                else falsePositive++;
                index++;
            }
            ThresholdMetrics candidate = new ThresholdMetrics(score, truePositive,
                    totalNegative - falsePositive, falsePositive, totalPositive - truePositive);
            candidate.calculate();
            if (isBetterThreshold(candidate, best)) best = candidate;
        }
        return best;
    }

    private ThresholdMetrics thresholdMetrics(DatasetMetrics dataset, double threshold) {
        return thresholdMetrics(dataset.predictions, threshold);
    }

    private ThresholdMetrics thresholdMetrics(List<Prediction> predictions, double threshold) {
        ThresholdMetrics metrics = new ThresholdMetrics();
        metrics.threshold = Math.max(0.0, Math.min(1.0, threshold));
        for (Prediction prediction : predictions) {
            boolean actual = prediction.label >= 0.5;
            boolean predicted = prediction.probability >= metrics.threshold;
            if (actual && predicted) metrics.truePositive++;
            else if (!actual && !predicted) metrics.trueNegative++;
            else if (!actual) metrics.falsePositive++;
            else metrics.falseNegative++;
        }
        metrics.calculate();
        return metrics;
    }

    private boolean isBetterThreshold(ThresholdMetrics candidate, ThresholdMetrics best) {
        if (best == null) return true;
        boolean candidateRecall = candidate.recall >= CHECKPOINT_MIN_RECALL;
        boolean bestRecall = best.recall >= CHECKPOINT_MIN_RECALL;
        if (candidateRecall != bestRecall) return candidateRecall;
        if (!candidateRecall && differs(candidate.recall, best.recall)) {
            return candidate.recall > best.recall;
        }
        if (differs(candidate.falsePositiveRate, best.falsePositiveRate)) {
            return candidate.falsePositiveRate < best.falsePositiveRate;
        }
        if (differs(candidate.precision, best.precision)) {
            return candidate.precision > best.precision;
        }
        if (differs(candidate.f1, best.f1)) return candidate.f1 > best.f1;
        if (differs(candidate.recall, best.recall)) return candidate.recall > best.recall;
        return candidate.threshold > best.threshold + 1e-12;
    }

    private boolean isBetterCheckpoint(ThresholdMetrics candidate, ThresholdMetrics best,
                                       double candidatePrAuc, double bestPrAuc,
                                       double candidateRocAuc, double bestRocAuc,
                                       double candidateLoss, double bestLoss) {
        if (best == null) return true;
        boolean candidateRecall = candidate.recall >= CHECKPOINT_MIN_RECALL;
        boolean bestRecall = best.recall >= CHECKPOINT_MIN_RECALL;
        if (candidateRecall != bestRecall) return candidateRecall;
        if (!candidateRecall && differs(candidate.recall, best.recall)) {
            return candidate.recall > best.recall;
        }
        if (differs(candidate.falsePositiveRate, best.falsePositiveRate)) {
            return candidate.falsePositiveRate < best.falsePositiveRate;
        }
        if (differs(candidate.precision, best.precision)) {
            return candidate.precision > best.precision;
        }
        if (differs(candidate.f1, best.f1)) return candidate.f1 > best.f1;
        if (differs(candidatePrAuc, bestPrAuc)) return candidatePrAuc > bestPrAuc;
        if (differs(candidateRocAuc, bestRocAuc)) return candidateRocAuc > bestRocAuc;
        if (differs(candidateLoss, bestLoss)) return candidateLoss < bestLoss;
        return candidate.threshold > best.threshold + 1e-12;
    }

    private double rocAuc(List<Prediction> predictions) {
        if (predictions.isEmpty()) return 0.0;
        List<Prediction> sorted = new ArrayList<>(predictions);
        sorted.sort((first, second) -> Double.compare(first.probability, second.probability));
        long positive = 0;
        long negative = 0;
        double positiveRankSum = 0.0;
        int index = 0;
        while (index < sorted.size()) {
            int end = index;
            double score = sorted.get(index).probability;
            while (end + 1 < sorted.size()
                    && Double.compare(sorted.get(end + 1).probability, score) == 0) end++;
            double averageRank = (index + 1.0 + end + 1.0) * 0.5;
            for (int i = index; i <= end; i++) {
                if (sorted.get(i).label >= 0.5) {
                    positive++;
                    positiveRankSum += averageRank;
                } else negative++;
            }
            index = end + 1;
        }
        if (positive == 0 || negative == 0) return 0.0;
        return clampMetric((positiveRankSum - positive * (positive + 1.0) * 0.5)
                / (positive * (double) negative));
    }

    private double precisionRecallAuc(List<Prediction> predictions) {
        if (predictions.isEmpty()) return 0.0;
        List<Prediction> sorted = new ArrayList<>(predictions);
        sorted.sort((first, second) -> Double.compare(second.probability, first.probability));
        long totalPositive = sorted.stream().filter(value -> value.label >= 0.5).count();
        if (totalPositive == 0) return 0.0;
        long truePositive = 0;
        long falsePositive = 0;
        double area = 0.0;
        double previousRecall = 0.0;
        double previousPrecision = 1.0;
        int index = 0;
        while (index < sorted.size()) {
            double score = sorted.get(index).probability;
            while (index < sorted.size()
                    && Double.compare(sorted.get(index).probability, score) == 0) {
                if (sorted.get(index).label >= 0.5) truePositive++;
                else falsePositive++;
                index++;
            }
            double recall = truePositive / (double) totalPositive;
            double precision = truePositive / (double) (truePositive + falsePositive);
            area += (recall - previousRecall) * (precision + previousPrecision) * 0.5;
            previousRecall = recall;
            previousPrecision = precision;
        }
        return clampMetric(area);
    }

    private ModelSnapshot snapshot() {
        return new ModelSnapshot(core.snapshot(), trainingStep, decisionThreshold);
    }

    private void restore(ModelSnapshot snapshot) {
        core.restore(snapshot.core);
        trainingStep = snapshot.trainingStep;
        decisionThreshold = snapshot.decisionThreshold;
    }

    private static RotationSequence slice(RotationSequence sequence, int start, int end) {
        double[] yaw = new double[end - start];
        double[] pitch = new double[end - start];
        for (int i = start; i < end; i++) {
            yaw[i - start] = sequence.yawDeltaAt(i);
            pitch[i - start] = sequence.pitchDeltaAt(i);
        }
        return new RotationSequence(yaw, pitch);
    }

    private static double readFinite(DataInputStream input, String name) throws IOException {
        double value = input.readDouble();
        if (!Double.isFinite(value)) {
            throw new ModelFormatException("Non-finite " + name + " in model file");
        }
        return value;
    }

    private static boolean differs(double first, double second) {
        return Math.abs(first - second) > 1e-12;
    }

    private static double clampMetric(double value) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("RNN training was interrupted");
        }
    }

    private record ModelSnapshot(
            RnnCore.Snapshot core,
            long trainingStep,
            double decisionThreshold) {
    }

    private record Prediction(double probability, double label) {
    }

    private static final class DatasetMetrics {
        private double lossSum;
        private double averageLoss;
        private int used;
        private final List<Prediction> predictions = new ArrayList<>();
    }

    private static final class ThresholdMetrics {
        private double threshold;
        private long truePositive;
        private long trueNegative;
        private long falsePositive;
        private long falseNegative;
        private double precision;
        private double recall;
        private double f1;
        private double falsePositiveRate;

        private ThresholdMetrics() {
        }

        private ThresholdMetrics(double threshold, long truePositive, long trueNegative,
                                 long falsePositive, long falseNegative) {
            this.threshold = threshold;
            this.truePositive = truePositive;
            this.trueNegative = trueNegative;
            this.falsePositive = falsePositive;
            this.falseNegative = falseNegative;
        }

        private void calculate() {
            precision = truePositive + falsePositive == 0 ? 0.0
                    : truePositive / (double) (truePositive + falsePositive);
            recall = truePositive + falseNegative == 0 ? 0.0
                    : truePositive / (double) (truePositive + falseNegative);
            f1 = precision + recall == 0.0 ? 0.0
                    : 2.0 * precision * recall / (precision + recall);
            falsePositiveRate = falsePositive + trueNegative == 0 ? 0.0
                    : falsePositive / (double) (falsePositive + trueNegative);
        }
    }
}
