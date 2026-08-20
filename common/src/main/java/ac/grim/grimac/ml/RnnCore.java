package ac.grim.grimac.ml;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CancellationException;

final class RnnCore {

    public static final int INPUT_SIZE = 16;
    public static final int HIDDEN_SIZE = 48;
    public static final int LAYER_COUNT = 2;
    public static final boolean BIDIRECTIONAL = true;

    private final SequencePreprocessor preprocessor;
    private final StackedBiLstm encoder;
    private final AttentionPooling pooling;
    private final BinaryHead head;
    private final AdamW optimizer = new AdamW();
    private final List<Parameter> updateOrder;
    private final List<Parameter> serializationOrder;

    RnnCore(Random random) {
        preprocessor = new SequencePreprocessor(INPUT_SIZE, random);
        encoder = new StackedBiLstm(INPUT_SIZE, HIDDEN_SIZE, LAYER_COUNT, random);
        pooling = new AttentionPooling(HIDDEN_SIZE * 2, random);
        head = new BinaryHead(HIDDEN_SIZE * 2, random);

        updateOrder = new ArrayList<>();
        updateOrder.add(head.weights);
        updateOrder.add(head.bias);
        updateOrder.add(pooling.weights);
        updateOrder.add(pooling.bias);
        updateOrder.add(preprocessor.embeddingYaw);
        updateOrder.add(preprocessor.embeddingPitch);
        updateOrder.add(preprocessor.embeddingBias);
        updateOrder.addAll(encoder.parameters());

        serializationOrder = new ArrayList<>();
        serializationOrder.add(preprocessor.embeddingYaw);
        serializationOrder.add(preprocessor.embeddingPitch);
        serializationOrder.add(preprocessor.embeddingBias);
        serializationOrder.addAll(encoder.parameters());
        serializationOrder.add(pooling.weights);
        serializationOrder.add(pooling.bias);
        serializationOrder.add(head.weights);
        serializationOrder.add(head.bias);
    }

    double predict(RotationSequence sequence) {
        SequencePreprocessor.PreparedSequence prepared = preprocessor.prepare(sequence);
        double[][] hidden = encoder.forward(prepared.values(), false, 0.0, 0.0, null, null);
        return head.forward(pooling.forward(hidden, prepared.mask(), null), null);
    }

    BatchResult trainBatch(List<TrainingItem> batch, TrainingConfig config, Random random) {
        clearGradients();
        int used = 0;
        int correct = 0;
        double loss = 0.0;
        for (TrainingItem item : batch) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException("RNN training was interrupted");
            }
            ForwardCache cache = forward(item.sequence, config, random);
            double probability = Math.max(1e-15, Math.min(1.0 - 1e-15, cache.probability));
            if ((probability >= 0.5) == (item.label >= 0.5)) correct++;
            loss -= item.label * Math.log(probability)
                    + (1.0 - item.label) * Math.log(1.0 - probability);

            double[] pooledGradient = head.backward(cache.headCache, probability - item.label);
            double[][] hiddenGradient = pooling.backward(
                    cache.hidden, cache.prepared.mask(), pooledGradient, cache.poolingCache);
            double[][] inputGradient = encoder.backward(
                    cache.encoderCache, hiddenGradient, config.gradientClip);
            preprocessor.accumulateEmbeddingGradients(
                    item.sequence, inputGradient, config.gradientClip);
            used++;
        }
        if (used == 0) return new BatchResult(0.0, 0, 0);
        optimizer.incrementStep();
        double scale = 1.0 / used;
        for (Parameter parameter : updateOrder) optimizer.update(parameter, scale, config);
        return new BatchResult(loss / used, correct, used);
    }

    long optimizerStep() {
        return optimizer.step();
    }

    void setOptimizerStep(long step) throws ModelFormatException {
        if (step < 0) throw new ModelFormatException("Negative AdamW step: " + step);
        optimizer.setStep(step);
    }

    int parameterCount() {
        int count = 0;
        for (Parameter parameter : serializationOrder) count += parameter.values.length;
        return count;
    }

    void writeWeights(DataOutput output) throws IOException {
        writeArray(output, preprocessor.embeddingYaw.values);
        writeArray(output, preprocessor.embeddingPitch.values);
        writeArray(output, preprocessor.embeddingBias.values);
        encoder.write(output);
        writeArray(output, pooling.weights.values);
        output.writeDouble(pooling.bias.values[0]);
        writeArray(output, head.weights.values);
        output.writeDouble(head.bias.values[0]);
    }

    void readWeights(DataInput input) throws IOException {
        readArray(input, preprocessor.embeddingYaw.values, "embedding yaw");
        readArray(input, preprocessor.embeddingPitch.values, "embedding pitch");
        readArray(input, preprocessor.embeddingBias.values, "embedding bias");
        encoder.read(input);
        readArray(input, pooling.weights.values, "attention weights");
        pooling.bias.values[0] = readFinite(input, "attention bias");
        readArray(input, head.weights.values, "head weights");
        head.bias.values[0] = readFinite(input, "head bias");
    }

    Snapshot snapshot() {
        double[][] values = new double[updateOrder.size()][];
        double[][] first = new double[updateOrder.size()][];
        double[][] second = new double[updateOrder.size()][];
        for (int i = 0; i < updateOrder.size(); i++) {
            Parameter parameter = updateOrder.get(i);
            values[i] = parameter.values.clone();
            first[i] = parameter.firstMoments.clone();
            second[i] = parameter.secondMoments.clone();
        }
        return new Snapshot(values, first, second, optimizer.step());
    }

    void restore(Snapshot snapshot) {
        for (int i = 0; i < updateOrder.size(); i++) {
            Parameter parameter = updateOrder.get(i);
            System.arraycopy(snapshot.values[i], 0, parameter.values, 0, parameter.values.length);
            System.arraycopy(snapshot.firstMoments[i], 0,
                    parameter.firstMoments, 0, parameter.firstMoments.length);
            System.arraycopy(snapshot.secondMoments[i], 0,
                    parameter.secondMoments, 0, parameter.secondMoments.length);
        }
        optimizer.setStep(snapshot.optimizerStep);
        clearGradients();
    }

    private ForwardCache forward(RotationSequence sequence, TrainingConfig config, Random random) {
        SequencePreprocessor.PreparedSequence prepared = preprocessor.prepare(sequence);
        EncoderCache encoderCache = new EncoderCache();
        double[][] hidden = encoder.forward(prepared.values(), true, config.dropoutRate,
                config.recurrentDropoutRate, random, encoderCache);
        AttentionCache poolingCache = new AttentionCache();
        double[] pooled = pooling.forward(hidden, prepared.mask(), poolingCache);
        HeadCache headCache = new HeadCache();
        double probability = head.forward(pooled, headCache);
        return new ForwardCache(sequence, prepared, hidden, encoderCache,
                poolingCache, headCache, probability);
    }

    private void clearGradients() {
        for (Parameter parameter : updateOrder) parameter.clearGradients();
    }

    private static void writeArray(DataOutput output, double[] values) throws IOException {
        output.writeInt(values.length);
        for (double value : values) output.writeDouble(value);
    }

    private static void readArray(DataInput input, double[] destination, String name)
            throws IOException {
        int length = input.readInt();
        if (length != destination.length) {
            throw new ModelFormatException("Invalid " + name + " length: expected "
                    + destination.length + ", got " + length);
        }
        for (int i = 0; i < length; i++) destination[i] = readFinite(input, name + '[' + i + ']');
    }

    private static double readFinite(DataInput input, String name) throws IOException {
        double value = input.readDouble();
        if (!Double.isFinite(value)) {
            throw new ModelFormatException("Non-finite " + name + " in model file");
        }
        return value;
    }

    static final class TrainingConfig {
        final double learningRate;
        final double dropoutRate;
        final double recurrentDropoutRate;
        final double weightDecay;
        final double gradientClip;

        TrainingConfig(double learningRate, double dropoutRate,
                       double recurrentDropoutRate, double weightDecay,
                       double gradientClip) {
            this.learningRate = learningRate;
            this.dropoutRate = dropoutRate;
            this.recurrentDropoutRate = recurrentDropoutRate;
            this.weightDecay = weightDecay;
            this.gradientClip = gradientClip;
        }
    }

    record TrainingItem(RotationSequence sequence, double label) {
    }

    record BatchResult(double loss, int correct, int used) {
    }

    static final class Snapshot {
        private final double[][] values;
        private final double[][] firstMoments;
        private final double[][] secondMoments;
        private final long optimizerStep;

        private Snapshot(double[][] values, double[][] firstMoments,
                         double[][] secondMoments, long optimizerStep) {
            this.values = values;
            this.firstMoments = firstMoments;
            this.secondMoments = secondMoments;
            this.optimizerStep = optimizerStep;
        }
    }

    private record ForwardCache(
            RotationSequence sequence,
            SequencePreprocessor.PreparedSequence prepared,
            double[][] hidden,
            EncoderCache encoderCache,
            AttentionCache poolingCache,
            HeadCache headCache,
            double probability) {
    }

    private static final class BinaryHead {
        private final int inputSize;
        private final Parameter weights;
        private final Parameter bias = new Parameter(1);

        private BinaryHead(int inputSize, Random random) {
            this.inputSize = inputSize;
            weights = new Parameter(MathOps.xavierUniform(random, inputSize, inputSize, 1));
        }

        private double forward(double[] pooled, HeadCache cache) {
            double logit = bias.values[0];
            for (int i = 0; i < inputSize; i++) logit += pooled[i] * weights.values[i];
            double probability = MathOps.sigmoid(logit);
            if (cache != null) cache.pooled = pooled;
            return probability;
        }

        private double[] backward(HeadCache cache, double logitGradient) {
            bias.gradients[0] += logitGradient;
            double[] pooledGradient = new double[inputSize];
            for (int i = 0; i < inputSize; i++) {
                weights.gradients[i] += logitGradient * cache.pooled[i];
                pooledGradient[i] = logitGradient * weights.values[i];
            }
            return pooledGradient;
        }
    }

    private static final class HeadCache {
        private double[] pooled;
    }

    private static final class AttentionPooling {
        private final int outputSize;
        private final Parameter weights;
        private final Parameter bias = new Parameter(1);

        private AttentionPooling(int outputSize, Random random) {
            this.outputSize = outputSize;
            weights = new Parameter(MathOps.xavierUniform(random, outputSize, outputSize, 1));
        }

        private double[] forward(double[][] hidden, double[] mask, AttentionCache cache) {
            double[] scores = new double[hidden.length];
            double maximum = Double.NEGATIVE_INFINITY;
            for (int time = 0; time < hidden.length; time++) {
                if (mask[time] <= 0.5) {
                    scores[time] = Double.NEGATIVE_INFINITY;
                    continue;
                }
                double score = bias.values[0];
                for (int i = 0; i < outputSize; i++) score += hidden[time][i] * weights.values[i];
                scores[time] = score;
                maximum = Math.max(maximum, score);
            }
            double[] attention = new double[hidden.length];
            double sum = 0.0;
            for (int time = 0; time < hidden.length; time++) {
                if (mask[time] > 0.5) {
                    attention[time] = Math.exp(scores[time] - maximum);
                    sum += attention[time];
                }
            }
            double inverse = 1.0 / (sum + 1e-10);
            for (int time = 0; time < hidden.length; time++) attention[time] *= inverse;
            double[] pooled = new double[outputSize];
            for (int time = 0; time < hidden.length; time++) {
                for (int i = 0; i < outputSize; i++) {
                    pooled[i] += attention[time] * hidden[time][i];
                }
            }
            if (cache != null) cache.weights = attention;
            return pooled;
        }

        private double[][] backward(double[][] hidden, double[] mask, double[] pooledGradient,
                                    AttentionCache cache) {
            double[] alphaGradient = new double[hidden.length];
            for (int time = 0; time < hidden.length; time++) {
                if (mask[time] <= 0.5) continue;
                for (int i = 0; i < outputSize; i++) {
                    alphaGradient[time] += pooledGradient[i] * hidden[time][i];
                }
            }
            double weightedGradient = 0.0;
            for (int time = 0; time < hidden.length; time++) {
                weightedGradient += cache.weights[time] * alphaGradient[time];
            }
            double[][] hiddenGradient = new double[hidden.length][outputSize];
            for (int time = 0; time < hidden.length; time++) {
                if (mask[time] <= 0.5) continue;
                double scoreGradient = cache.weights[time]
                        * (alphaGradient[time] - weightedGradient);
                for (int i = 0; i < outputSize; i++) {
                    hiddenGradient[time][i] = cache.weights[time] * pooledGradient[i]
                            + scoreGradient * weights.values[i];
                    weights.gradients[i] += scoreGradient * hidden[time][i];
                }
                bias.gradients[0] += scoreGradient;
            }
            return hiddenGradient;
        }
    }

    private static final class AttentionCache {
        private double[] weights;
    }

    private static final class StackedBiLstm {
        private final int inputSize;
        private final int hiddenSize;
        private final LstmLayer[] forwardLayers;
        private final LstmLayer[] backwardLayers;

        private StackedBiLstm(int inputSize, int hiddenSize, int layerCount, Random random) {
            this.inputSize = inputSize;
            this.hiddenSize = hiddenSize;
            forwardLayers = new LstmLayer[layerCount];
            backwardLayers = new LstmLayer[layerCount];
            for (int layer = 0; layer < layerCount; layer++) {
                int layerInput = layer == 0 ? inputSize : hiddenSize * 2;
                forwardLayers[layer] = new LstmLayer(layerInput, hiddenSize, random);
                backwardLayers[layer] = new LstmLayer(layerInput, hiddenSize, random);
            }
        }

        private List<Parameter> parameters() {
            List<Parameter> result = new ArrayList<>();
            for (int layer = 0; layer < forwardLayers.length; layer++) {
                result.addAll(forwardLayers[layer].parameters());
                result.addAll(backwardLayers[layer].parameters());
            }
            return result;
        }

        private double[][] forward(double[][] input, boolean training, double dropoutRate,
                                   double recurrentDropoutRate, Random random, EncoderCache cache) {
            double[][] current = input;
            double[] dropoutMask = null;
            if (training && dropoutRate > 0.0) {
                dropoutMask = new double[hiddenSize * 2];
                double keep = 1.0 - dropoutRate;
                for (int i = 0; i < dropoutMask.length; i++) {
                    dropoutMask[i] = random.nextDouble() < keep ? 1.0 / keep : 0.0;
                }
            }
            if (cache != null) {
                cache.forward = new LstmCache[forwardLayers.length];
                cache.backward = new LstmCache[backwardLayers.length];
                cache.dropoutMask = dropoutMask;
            }
            for (int layer = 0; layer < forwardLayers.length; layer++) {
                LstmCache forwardCache = cache == null ? null : new LstmCache();
                LstmCache backwardCache = cache == null ? null : new LstmCache();
                if (cache != null) {
                    cache.forward[layer] = forwardCache;
                    cache.backward[layer] = backwardCache;
                }
                double[][] forward = forwardLayers[layer].forward(current, false, training,
                        recurrentDropoutRate, random, forwardCache);
                double[][] backward = backwardLayers[layer].forward(current, true, training,
                        recurrentDropoutRate, random, backwardCache);
                double[][] output = new double[current.length][hiddenSize * 2];
                for (int time = 0; time < output.length; time++) {
                    System.arraycopy(forward[time], 0, output[time], 0, hiddenSize);
                    System.arraycopy(backward[time], 0, output[time], hiddenSize, hiddenSize);
                }
                if (dropoutMask != null && layer < forwardLayers.length - 1) {
                    for (double[] row : output) {
                        for (int i = 0; i < row.length; i++) row[i] *= dropoutMask[i];
                    }
                }
                current = output;
            }
            return current;
        }

        private double[][] backward(EncoderCache cache, double[][] outputGradient, double clip) {
            double[][] current = outputGradient;
            for (int layer = forwardLayers.length - 1; layer >= 0; layer--) {
                if (cache.dropoutMask != null && layer < forwardLayers.length - 1) {
                    for (double[] row : current) {
                        for (int i = 0; i < row.length; i++) row[i] *= cache.dropoutMask[i];
                    }
                }
                double[][] forwardGradient = new double[current.length][hiddenSize];
                double[][] backwardGradient = new double[current.length][hiddenSize];
                for (int time = 0; time < current.length; time++) {
                    System.arraycopy(current[time], 0, forwardGradient[time], 0, hiddenSize);
                    System.arraycopy(current[time], hiddenSize,
                            backwardGradient[time], 0, hiddenSize);
                }
                double[][] fromForward = forwardLayers[layer].backward(
                        cache.forward[layer], forwardGradient, clip);
                double[][] fromBackward = backwardLayers[layer].backward(
                        cache.backward[layer], backwardGradient, clip);
                int layerInput = layer == 0 ? inputSize : hiddenSize * 2;
                current = new double[outputGradient.length][layerInput];
                for (int time = 0; time < current.length; time++) {
                    for (int i = 0; i < layerInput; i++) {
                        current[time][i] = fromForward[time][i] + fromBackward[time][i];
                    }
                }
            }
            return current;
        }

        private void write(DataOutput output) throws IOException {
            output.writeInt(forwardLayers.length);
            output.writeBoolean(true);
            for (int layer = 0; layer < forwardLayers.length; layer++) {
                forwardLayers[layer].write(output);
                backwardLayers[layer].write(output);
            }
        }

        private void read(DataInput input) throws IOException {
            int layers = input.readInt();
            boolean bidirectional = input.readBoolean();
            if (layers != forwardLayers.length || !bidirectional) {
                throw new ModelFormatException("Encoder architecture mismatch");
            }
            for (int layer = 0; layer < forwardLayers.length; layer++) {
                forwardLayers[layer].read(input, "forward layer " + layer);
                backwardLayers[layer].read(input, "backward layer " + layer);
            }
        }
    }

    private static final class EncoderCache {
        private LstmCache[] forward;
        private LstmCache[] backward;
        private double[] dropoutMask;
    }

    private static final class LstmLayer {
        private final int inputSize;
        private final int hiddenSize;
        private final Parameter inputForget;
        private final Parameter inputInput;
        private final Parameter inputCell;
        private final Parameter inputOutput;
        private final Parameter recurrentForget;
        private final Parameter recurrentInput;
        private final Parameter recurrentCell;
        private final Parameter recurrentOutput;
        private final Parameter forgetBias;
        private final Parameter inputBias;
        private final Parameter cellBias;
        private final Parameter outputBias;
        private final Parameter normScale;
        private final Parameter normBias;

        private LstmLayer(int inputSize, int hiddenSize, Random random) {
            this.inputSize = inputSize;
            this.hiddenSize = hiddenSize;
            inputForget = inputParameter(random);
            inputInput = inputParameter(random);
            inputCell = inputParameter(random);
            inputOutput = inputParameter(random);
            recurrentForget = recurrentParameter(random);
            recurrentInput = recurrentParameter(random);
            recurrentCell = recurrentParameter(random);
            recurrentOutput = recurrentParameter(random);
            forgetBias = new Parameter(hiddenSize);
            Arrays.fill(forgetBias.values, 1.0);
            inputBias = new Parameter(hiddenSize);
            cellBias = new Parameter(hiddenSize);
            outputBias = new Parameter(hiddenSize);
            normScale = new Parameter(hiddenSize);
            Arrays.fill(normScale.values, 1.0);
            normBias = new Parameter(hiddenSize);
        }

        private Parameter inputParameter(Random random) {
            return new Parameter(MathOps.xavierUniform(
                    random, hiddenSize * inputSize, inputSize, hiddenSize));
        }

        private Parameter recurrentParameter(Random random) {
            return new Parameter(MathOps.orthogonal(random, hiddenSize));
        }

        private List<Parameter> parameters() {
            return List.of(inputForget, inputInput, inputCell, inputOutput,
                    recurrentForget, recurrentInput, recurrentCell, recurrentOutput,
                    forgetBias, inputBias, cellBias, outputBias, normScale, normBias);
        }

        private double[][] forward(double[][] input, boolean reverse, boolean training,
                                   double recurrentDropoutRate, Random random, LstmCache cache) {
            int length = input.length;
            double[][] output = new double[length][hiddenSize];
            int[] stepToTime = new int[length];
            for (int step = 0; step < length; step++) {
                stepToTime[step] = reverse ? length - 1 - step : step;
            }
            double[] recurrentMask = null;
            if (training && recurrentDropoutRate > 0.0) {
                recurrentMask = new double[hiddenSize];
                double keep = 1.0 - recurrentDropoutRate;
                for (int i = 0; i < hiddenSize; i++) {
                    recurrentMask[i] = random.nextDouble() < keep ? 1.0 / keep : 0.0;
                }
            }
            double[] previousHidden = new double[hiddenSize];
            double[] previousCell = new double[hiddenSize];
            if (cache != null) {
                cache.initialize(length, inputSize, hiddenSize, stepToTime, recurrentMask);
            }
            for (int step = 0; step < length; step++) {
                int time = stepToTime[step];
                double[] recurrentInputValues = previousHidden.clone();
                if (recurrentMask != null) {
                    for (int i = 0; i < hiddenSize; i++) {
                        recurrentInputValues[i] *= recurrentMask[i];
                    }
                }
                double[] forget = gate(input[time], recurrentInputValues,
                        inputForget.values, recurrentForget.values, forgetBias.values, false);
                double[] inputGate = gate(input[time], recurrentInputValues,
                        inputInput.values, recurrentInput.values, inputBias.values, false);
                double[] cellGate = gate(input[time], recurrentInputValues,
                        inputCell.values, recurrentCell.values, cellBias.values, true);
                double[] outputGate = gate(input[time], recurrentInputValues,
                        inputOutput.values, recurrentOutput.values, outputBias.values, false);
                double[] cell = new double[hiddenSize];
                double[] tanhCell = new double[hiddenSize];
                double[] preNorm = new double[hiddenSize];
                for (int i = 0; i < hiddenSize; i++) {
                    cell[i] = forget[i] * previousCell[i] + inputGate[i] * cellGate[i];
                    tanhCell[i] = Math.tanh(cell[i]);
                    preNorm[i] = outputGate[i] * tanhCell[i];
                }
                LayerNormCache normCache = cache == null ? null : new LayerNormCache();
                double[] hidden = layerNormForward(
                        preNorm, normScale.values, normBias.values, normCache);
                output[time] = hidden.clone();
                if (cache != null) {
                    cache.store(step, input[time], hidden, cell, forget, inputGate,
                            cellGate, outputGate, tanhCell, normCache);
                }
                previousHidden = hidden;
                previousCell = cell;
            }
            return output;
        }

        private double[][] backward(LstmCache cache, double[][] hiddenGradient, double clip) {
            double[][] inputGradient = new double[cache.length][inputSize];
            double[] nextHiddenGradient = new double[hiddenSize];
            double[] nextCellGradient = new double[hiddenSize];
            for (int step = cache.length - 1; step >= 0; step--) {
                int time = cache.stepToTime[step];
                double[] gradient = new double[hiddenSize];
                for (int i = 0; i < hiddenSize; i++) {
                    gradient[i] = clamp(hiddenGradient[time][i]
                            + nextHiddenGradient[i], clip);
                }
                double[] preNormGradient = layerNormBackward(
                        gradient, normScale, normBias, cache.norm[step]);
                double[] forgetGradient = new double[hiddenSize];
                double[] inputGateGradient = new double[hiddenSize];
                double[] cellGateGradient = new double[hiddenSize];
                double[] outputGateGradient = new double[hiddenSize];
                double[] cellGradient = new double[hiddenSize];
                for (int i = 0; i < hiddenSize; i++) {
                    outputGateGradient[i] = preNormGradient[i] * cache.tanhCell[step][i];
                    cellGradient[i] = nextCellGradient[i] + preNormGradient[i]
                            * cache.outputGate[step][i]
                            * (1.0 - cache.tanhCell[step][i] * cache.tanhCell[step][i]);
                    forgetGradient[i] = cellGradient[i] * cache.cell[step][i];
                    inputGateGradient[i] = cellGradient[i] * cache.cellGate[step][i];
                    cellGateGradient[i] = cellGradient[i] * cache.inputGate[step][i];
                    outputGateGradient[i] *= cache.outputGate[step][i]
                            * (1.0 - cache.outputGate[step][i]);
                    forgetGradient[i] *= cache.forget[step][i]
                            * (1.0 - cache.forget[step][i]);
                    inputGateGradient[i] *= cache.inputGate[step][i]
                            * (1.0 - cache.inputGate[step][i]);
                    cellGateGradient[i] *= 1.0
                            - cache.cellGate[step][i] * cache.cellGate[step][i];
                }
                double[] previousHidden = cache.hidden[step];
                accumulateGateGradients(cache.input[step], previousHidden,
                        cache.recurrentMask, forgetGradient,
                        inputForget, recurrentForget, forgetBias);
                accumulateGateGradients(cache.input[step], previousHidden,
                        cache.recurrentMask, inputGateGradient,
                        inputInput, recurrentInput, inputBias);
                accumulateGateGradients(cache.input[step], previousHidden,
                        cache.recurrentMask, cellGateGradient, inputCell, recurrentCell, cellBias);
                accumulateGateGradients(cache.input[step], previousHidden,
                        cache.recurrentMask, outputGateGradient,
                        inputOutput, recurrentOutput, outputBias);
                for (int i = 0; i < inputSize; i++) {
                    double value = inputBackprop(i, forgetGradient, inputForget.values)
                            + inputBackprop(i, inputGateGradient, inputInput.values)
                            + inputBackprop(i, cellGateGradient, inputCell.values)
                            + inputBackprop(i, outputGateGradient, inputOutput.values);
                    inputGradient[time][i] += clamp(value, clip);
                }
                for (int i = 0; i < hiddenSize; i++) {
                    double value = recurrentBackprop(i, forgetGradient, recurrentForget.values)
                            + recurrentBackprop(i, inputGateGradient, recurrentInput.values)
                            + recurrentBackprop(i, cellGateGradient, recurrentCell.values)
                            + recurrentBackprop(i, outputGateGradient, recurrentOutput.values);
                    nextHiddenGradient[i] = cache.recurrentMask == null
                            ? value : value * cache.recurrentMask[i];
                    nextCellGradient[i] = cellGradient[i] * cache.forget[step][i];
                }
            }
            return inputGradient;
        }

        private double[] gate(double[] input, double[] hidden, double[] inputWeights,
                              double[] recurrentWeights, double[] bias, boolean tanh) {
            double[] output = new double[hiddenSize];
            for (int row = 0; row < hiddenSize; row++) {
                double sum = bias[row];
                int inputOffset = row * inputSize;
                for (int i = 0; i < inputSize; i++) sum += inputWeights[inputOffset + i] * input[i];
                int recurrentOffset = row * hiddenSize;
                for (int i = 0; i < hiddenSize; i++) {
                    sum += recurrentWeights[recurrentOffset + i] * hidden[i];
                }
                sum = Math.max(-50.0, Math.min(50.0, sum));
                output[row] = tanh ? Math.tanh(sum) : 1.0 / (1.0 + Math.exp(-sum));
            }
            return output;
        }

        private void accumulateGateGradients(double[] input, double[] previousHidden,
                                             double[] recurrentMask, double[] gateGradient,
                                             Parameter inputWeights, Parameter recurrentWeights,
                                             Parameter bias) {
            for (int row = 0; row < hiddenSize; row++) {
                bias.gradients[row] += gateGradient[row];
                int inputOffset = row * inputSize;
                for (int i = 0; i < inputSize; i++) {
                    inputWeights.gradients[inputOffset + i] += gateGradient[row] * input[i];
                }
                int recurrentOffset = row * hiddenSize;
                for (int i = 0; i < hiddenSize; i++) {
                    double hidden = previousHidden[i];
                    if (recurrentMask != null) hidden *= recurrentMask[i];
                    recurrentWeights.gradients[recurrentOffset + i] += gateGradient[row] * hidden;
                }
            }
        }

        private double inputBackprop(int inputIndex, double[] gradient, double[] weights) {
            double result = 0.0;
            for (int row = 0; row < hiddenSize; row++) {
                result += weights[row * inputSize + inputIndex] * gradient[row];
            }
            return result;
        }

        private double recurrentBackprop(int hiddenIndex, double[] gradient, double[] weights) {
            double result = 0.0;
            for (int row = 0; row < hiddenSize; row++) {
                result += weights[row * hiddenSize + hiddenIndex] * gradient[row];
            }
            return result;
        }

        private void write(DataOutput output) throws IOException {
            for (Parameter parameter : parameters()) writeArray(output, parameter.values);
        }

        private void read(DataInput input, String name) throws IOException {
            List<Parameter> parameters = parameters();
            String[] names = {"Wf", "Wi", "Wc", "Wo", "Uf", "Ui", "Uc", "Uo",
                    "bf", "bi", "bc", "bo", "lnGamma", "lnBeta"};
            for (int i = 0; i < parameters.size(); i++) {
                readArray(input, parameters.get(i).values, name + ' ' + names[i]);
            }
        }
    }

    private static final class LstmCache {
        private int length;
        private int[] stepToTime;
        private double[][] input;
        private double[][] hidden;
        private double[][] cell;
        private double[][] forget;
        private double[][] inputGate;
        private double[][] cellGate;
        private double[][] outputGate;
        private double[][] tanhCell;
        private LayerNormCache[] norm;
        private double[] recurrentMask;

        private void initialize(int length, int inputSize, int hiddenSize,
                                int[] stepToTime, double[] recurrentMask) {
            this.length = length;
            this.stepToTime = stepToTime;
            this.recurrentMask = recurrentMask;
            input = new double[length][inputSize];
            hidden = new double[length + 1][hiddenSize];
            cell = new double[length + 1][hiddenSize];
            forget = new double[length][hiddenSize];
            inputGate = new double[length][hiddenSize];
            cellGate = new double[length][hiddenSize];
            outputGate = new double[length][hiddenSize];
            tanhCell = new double[length][hiddenSize];
            norm = new LayerNormCache[length];
        }

        private void store(int step, double[] input, double[] hidden, double[] cell,
                           double[] forget, double[] inputGate, double[] cellGate,
                           double[] outputGate, double[] tanhCell, LayerNormCache norm) {
            this.input[step] = input.clone();
            this.hidden[step + 1] = hidden.clone();
            this.cell[step + 1] = cell.clone();
            this.forget[step] = forget.clone();
            this.inputGate[step] = inputGate.clone();
            this.cellGate[step] = cellGate.clone();
            this.outputGate[step] = outputGate.clone();
            this.tanhCell[step] = tanhCell.clone();
            this.norm[step] = norm;
        }
    }

    private static double[] layerNormForward(double[] input, double[] scale, double[] bias,
                                             LayerNormCache cache) {
        double mean = 0.0;
        for (double value : input) mean += value;
        mean /= input.length;
        double variance = 0.0;
        for (double value : input) variance += (value - mean) * (value - mean);
        variance /= input.length;
        double inverseStandardDeviation = 1.0 / Math.sqrt(variance + 1e-5);
        double[] normalized = new double[input.length];
        double[] output = new double[input.length];
        for (int i = 0; i < input.length; i++) {
            normalized[i] = (input[i] - mean) * inverseStandardDeviation;
            output[i] = scale[i] * normalized[i] + bias[i];
        }
        if (cache != null) {
            cache.inverseStandardDeviation = inverseStandardDeviation;
            cache.normalized = normalized;
        }
        return output;
    }

    private static double[] layerNormBackward(double[] outputGradient, Parameter scale,
                                              Parameter bias, LayerNormCache cache) {
        int length = outputGradient.length;
        double[] normalizedGradient = new double[length];
        double sum = 0.0;
        double normalizedSum = 0.0;
        for (int i = 0; i < length; i++) {
            scale.gradients[i] += outputGradient[i] * cache.normalized[i];
            bias.gradients[i] += outputGradient[i];
            normalizedGradient[i] = outputGradient[i] * scale.values[i];
            sum += normalizedGradient[i];
            normalizedSum += normalizedGradient[i] * cache.normalized[i];
        }
        double[] inputGradient = new double[length];
        double inverseLength = 1.0 / length;
        for (int i = 0; i < length; i++) {
            inputGradient[i] = cache.inverseStandardDeviation
                    * (normalizedGradient[i] - inverseLength * sum
                    - cache.normalized[i] * inverseLength * normalizedSum);
        }
        return inputGradient;
    }

    private static final class LayerNormCache {
        private double inverseStandardDeviation;
        private double[] normalized;
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }
}
