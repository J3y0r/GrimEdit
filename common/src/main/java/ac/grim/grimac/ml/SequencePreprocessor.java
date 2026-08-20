package ac.grim.grimac.ml;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

final class SequencePreprocessor {

    private static final double[] SCALERS = {
            5.0, 0.5, 10.0, 20.0, 3.0, 10.0, 20.0, 0.5,
            1.0, 15.0, 5.0, 2.0, 2.0, 2.0, 2.0, 1.0
    };

    private final int inputSize;
    final Parameter embeddingYaw;
    final Parameter embeddingPitch;
    final Parameter embeddingBias;

    SequencePreprocessor(int inputSize, Random random) {
        this.inputSize = inputSize;
        embeddingYaw = new Parameter(MathOps.xavierUniform(random, inputSize, 1, inputSize));
        embeddingPitch = new Parameter(MathOps.xavierUniform(random, inputSize, 1, inputSize));
        embeddingBias = new Parameter(inputSize);
    }

    PreparedSequence prepare(RotationSequence sequence) {
        return sequence.length() >= 40 ? prepareStatistical(sequence) : prepareRaw(sequence);
    }

    void accumulateEmbeddingGradients(RotationSequence sequence, double[][] inputGradients,
                                      double gradientClip) {
        int length = Math.min(sequence.length(), inputGradients.length);
        for (int time = 0; time < length; time++) {
            double yaw = Math.tanh(sequence.yawDeltaAt(time) / 100.0);
            double pitch = Math.tanh(sequence.pitchDeltaAt(time) / 100.0);
            for (int feature = 0; feature < inputSize; feature++) {
                double gradient = inputGradients[time][feature];
                gradient = Math.max(-gradientClip, Math.min(gradientClip, gradient));
                embeddingYaw.gradients[feature] += gradient * yaw;
                embeddingPitch.gradients[feature] += gradient * pitch;
                embeddingBias.gradients[feature] += gradient;
            }
        }
    }

    private PreparedSequence prepareRaw(RotationSequence sequence) {
        double[][] values = new double[sequence.length()][inputSize];
        for (int time = 0; time < sequence.length(); time++) {
            double yaw = Math.tanh(sequence.yawDeltaAt(time) / 100.0);
            double pitch = Math.tanh(sequence.pitchDeltaAt(time) / 100.0);
            for (int feature = 0; feature < inputSize; feature++) {
                values[time][feature] = yaw * embeddingYaw.values[feature]
                        + pitch * embeddingPitch.values[feature]
                        + embeddingBias.values[feature];
            }
        }
        double[] mask = new double[sequence.length()];
        Arrays.fill(mask, 1.0);
        return new PreparedSequence(values, mask);
    }

    private PreparedSequence prepareStatistical(RotationSequence sequence) {
        int totalLength = sequence.length();
        int numberOfWindows = Math.max(2, totalLength / 20);
        numberOfWindows = Math.min(15, numberOfWindows);
        int windowSize = Math.max(15, totalLength / numberOfWindows);
        double[][] values = new double[numberOfWindows][inputSize];
        int used = 0;
        for (int window = 0; window < numberOfWindows; window++) {
            int start = window * windowSize;
            if (start >= totalLength) {
                break;
            }
            int end = window == numberOfWindows - 1
                    ? totalLength : Math.min(totalLength, start + windowSize);
            List<Double> magnitudes = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                magnitudes.add(Math.hypot(sequence.yawDeltaAt(i), sequence.pitchDeltaAt(i)));
            }
            if (magnitudes.size() >= 3) {
                values[used++] = extractStatistics(magnitudes);
            }
        }
        int outputLength = used < 2 ? Math.max(2, used) : used;
        double[][] output = new double[outputLength][inputSize];
        System.arraycopy(values, 0, output, 0, used);
        double[] mask = new double[outputLength];
        Arrays.fill(mask, 0, used, 1.0);
        return new PreparedSequence(output, mask);
    }

    private double[] extractStatistics(List<Double> sequence) {
        double[] features = new double[inputSize];
        int index = 0;
        features[index++] = finiteOrZero(shannonEntropyIdentity(sequence));
        features[index++] = finiteOrZero(kolmogorovJiffIdentity(sequence));
        features[index++] = finiteOrZero(outliersIdentity(sequence));
        features[index++] = finiteOrZero(new HashSet<>(sequence).size() / 2);
        features[index++] = finiteOrZero(skewness(sequence));
        features[index++] = finiteOrZero(kurtosis(sequence));
        features[index++] = finiteOrZero(standardDeviation(sequence));
        features[index++] = finiteOrZero(gini(sequence));
        double average = average(sequence);
        features[index++] = finiteOrZero(average == 0.0
                ? 0.0 : standardDeviation(sequence) / average);
        features[index++] = finiteOrZero(interquartileRange(sequence));
        features[index++] = finiteOrZero(Math.abs(average - mode(sequence)));
        for (int value : smoothIdentity(sequence)) {
            if (index < inputSize) {
                features[index++] = value;
            }
        }
        while (index < inputSize) {
            features[index++] = 0.0;
        }
        for (int i = 0; i < inputSize; i++) {
            double normalized = features[i] / (i < SCALERS.length ? SCALERS[i] : 1.0);
            features[i] = normalized / (1.0 + Math.abs(normalized));
        }
        return features;
    }

    private static int shannonEntropyIdentity(List<Double> values) {
        java.util.Map<Double, Integer> frequencies = new java.util.HashMap<>();
        for (double value : values) {
            frequencies.merge(value, 1, Integer::sum);
        }
        double entropy = 0.0;
        for (int count : frequencies.values()) {
            double probability = (double) count / values.size();
            entropy -= probability * (Math.log(probability) / Math.log(2.0));
        }
        return Double.hashCode(entropy) / 10000;
    }

    private static int kolmogorovJiffIdentity(List<Double> values) {
        List<Float> differences = new ArrayList<>(values.size() - 1);
        float previous = Float.MIN_VALUE;
        for (double value : values) {
            float current = (float) value;
            if (previous != Float.MIN_VALUE) {
                differences.add(Math.abs(Math.abs(current) - Math.abs(previous)));
            }
            previous = current;
        }
        Collections.sort(differences);
        double statistic = 0.0;
        for (int i = 0; i < differences.size(); i++) {
            double empirical = (i + 1) / (double) differences.size();
            statistic = Math.max(statistic, Math.abs(empirical - differences.get(i)));
        }
        return (int) (statistic / 4.0);
    }

    private static int outliersIdentity(List<Double> values) {
        int middle = values.size() / 2;
        double firstQuartile = median(values.subList(0, middle));
        double thirdQuartile = median(values.subList(middle, values.size()));
        double range = Math.abs(firstQuartile - thirdQuartile);
        double low = firstQuartile - 1.5 * range;
        double high = thirdQuartile + 1.5 * range;
        int outliers = 0;
        for (double value : values) {
            if (value < low || value > high) {
                outliers++;
            }
        }
        return outliers + values.size() - new HashSet<>(values).size();
    }

    private static int[] smoothIdentity(List<Double> values) {
        double previous = values.get(0);
        double firstChange = Math.abs(values.get(0) - values.get(1));
        int machineKnown = 0;
        int constant = 0;
        int robotizedAmount = 0;
        int aggressive = 0;
        for (double value : values) {
            double change = Math.abs(value - previous);
            double robotized = Math.abs(change - firstChange);
            if (robotized < 2.0 && change > 2.5) robotizedAmount++;
            if (robotized < 0.99 && change > 4.0) machineKnown++;
            if (robotized < 0.02 && change > 3.0) constant++;
            if (robotized < 2.0 && change > 3.0) aggressive++;
            previous = value;
        }
        return new int[] {robotizedAmount, machineKnown, constant, aggressive};
    }

    private static double average(List<Double> values) {
        double sum = 0.0;
        for (double value : values) sum += value;
        double result = sum / values.size();
        return Double.isNaN(result) ? 0.0 : result;
    }

    private static double variance(List<Double> values) {
        double average = average(values);
        double result = 0.0;
        for (double value : values) result += Math.pow(value - average, 2.0);
        return result / values.size();
    }

    private static double standardDeviation(List<Double> values) {
        return Math.sqrt(variance(values));
    }

    private static double skewness(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return 3.0 * (average(values) - median(sorted)) / variance(values);
    }

    private static double kurtosis(List<Double> values) {
        int count = values.size();
        if (count < 3) return 0.0;
        double sum = 0.0;
        for (double value : values) sum += value;
        double average = sum / count;
        double variance = 0.0;
        double fourthMoment = 0.0;
        for (double value : values) {
            variance += Math.pow(average - value, 2.0);
            fourthMoment += Math.pow(average - value, 4.0);
        }
        double first = count * (count + 1.0)
                / ((count - 1.0) * (count - 2.0) * (count - 3.0));
        double second = 3.0 * Math.pow(count - 1.0, 2.0)
                / ((count - 2.0) * (count - 3.0));
        return first * (fourthMoment / Math.pow(variance / sum, 2.0)) - second;
    }

    private static double gini(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        double sum = 0.0;
        for (double first : sorted) {
            for (double second : sorted) sum += Math.abs(first - second);
        }
        double average = average(values);
        return average == 0.0 ? 0.0
                : sum / (2.0 * sorted.size() * sorted.size() * average);
    }

    private static double interquartileRange(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return percentile(sorted, 75.0) - percentile(sorted, 25.0);
    }

    private static double percentile(List<Double> sorted, double percentile) {
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static double mode(List<Double> values) {
        double mode = -1.0;
        int maxCount = 0;
        for (int i = 0; i < values.size(); i++) {
            double current = values.get(i);
            int count = 1;
            for (int j = i + 1; j < values.size(); j++) {
                if (Math.abs(values.get(j) - current) < 0.001) count++;
            }
            if (count > maxCount) {
                maxCount = count;
                mode = current;
            } else if (count == maxCount) {
                mode = Double.NaN;
            }
        }
        return mode;
    }

    private static double median(List<Double> values) {
        int size = values.size();
        return size % 2 == 0
                ? (values.get(size / 2) + values.get(size / 2 - 1)) / 2.0
                : values.get(size / 2);
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    record PreparedSequence(double[][] values, double[] mask) {
    }
}
