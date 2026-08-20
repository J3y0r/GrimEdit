package ac.grim.grimac.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.manager.init.start.StartableInitable;
import ac.grim.grimac.manager.init.stop.StoppableInitable;
import ac.grim.grimac.utils.anticheat.LogUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class RnnService implements StartableInitable, StoppableInitable {

    public static final RnnService INSTANCE = new RnnService();

    private static final String MODEL_FILE = "m1-rnn.dat";
    private static final String MODEL_RESOURCE = "/ml/" + MODEL_FILE;
    private static final int INFERENCE_QUEUE_CAPACITY = 128;
    private static final int DATASET_QUEUE_CAPACITY = 128;

    private final ConcurrentHashMap<UUID, RnnRecordingMode> recordingModes =
            new ConcurrentHashMap<>();
    private final AtomicInteger datasetCount = new AtomicInteger();
    private final AtomicReference<CompletableFuture<RnnTrainingResult>> activeTraining =
            new AtomicReference<>();
    private volatile RnnModel model;
    private volatile ThreadPoolExecutor inferenceExecutor;
    private volatile ThreadPoolExecutor datasetExecutor;
    private volatile ExecutorService trainingExecutor;
    private volatile RnnDatasetStore datasetStore;
    private volatile Path modelPath;

    private RnnService() {
    }

    @Override
    public synchronized void start() {
        if (trainingExecutor != null) return;

        Path dataFolder = GrimAPI.INSTANCE.getGrimPlugin().getDataFolder().toPath();
        Path modelsDirectory = dataFolder.resolve("models");
        Path datasetDirectory = dataFolder.resolve("dataset");
        try {
            Files.createDirectories(modelsDirectory);
            Files.createDirectories(datasetDirectory);
        } catch (IOException exception) {
            LogUtil.error("Failed to create RNN data directories", exception);
        }

        RnnDatasetStore newDatasetStore = new RnnDatasetStore(datasetDirectory);
        try {
            datasetCount.set(newDatasetStore.count());
        } catch (IOException exception) {
            datasetCount.set(0);
            LogUtil.error("Failed to count RNN dataset samples", exception);
        }

        ThreadPoolExecutor newInferenceExecutor = boundedExecutor(
                "grim-rnn-inference", INFERENCE_QUEUE_CAPACITY);
        ThreadPoolExecutor newDatasetExecutor = boundedExecutor(
                "grim-rnn-dataset", DATASET_QUEUE_CAPACITY);
        ExecutorService newTrainingExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "grim-rnn-training");
            thread.setDaemon(true);
            return thread;
        });
        Path newModelPath = modelsDirectory.resolve(MODEL_FILE);

        datasetStore = newDatasetStore;
        modelPath = newModelPath;
        inferenceExecutor = newInferenceExecutor;
        datasetExecutor = newDatasetExecutor;
        trainingExecutor = newTrainingExecutor;

        String modelSource = newModelPath.toString();
        try {
            if (Files.exists(newModelPath)) {
                model = RnnModel.load(newModelPath);
                LogUtil.info("Loaded RNN model from " + newModelPath);
            } else {
                modelSource = "classpath " + MODEL_RESOURCE;
                try (InputStream input = RnnService.class.getResourceAsStream(MODEL_RESOURCE)) {
                    if (input == null) {
                        LogUtil.error("RNN model unavailable: missing classpath resource "
                                + MODEL_RESOURCE);
                        return;
                    }
                    model = RnnModel.load(input);
                    LogUtil.info("Loaded RNN model from classpath " + MODEL_RESOURCE);
                }
            }
        } catch (IOException | RuntimeException exception) {
            model = null;
            LogUtil.error("RNN model unavailable: failed to load " + modelSource, exception);
        }
    }

    public boolean submit(RotationSequence sequence, Consumer<Double> callback) {
        Objects.requireNonNull(sequence, "sequence");
        Objects.requireNonNull(callback, "callback");

        ThreadPoolExecutor currentExecutor = inferenceExecutor;
        RnnModel currentModel = model;
        if (currentExecutor == null || currentModel == null || currentExecutor.isShutdown()) {
            return false;
        }

        try {
            currentExecutor.execute(() -> predict(currentExecutor, currentModel, sequence, callback));
            return true;
        } catch (RejectedExecutionException exception) {
            return false;
        }
    }

    public RnnRecordingMode recordingMode(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return recordingModes.getOrDefault(playerId, RnnRecordingMode.OFF);
    }

    public void setRecordingMode(UUID playerId, RnnRecordingMode mode) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(mode, "mode");
        if (mode == RnnRecordingMode.OFF) recordingModes.remove(playerId);
        else recordingModes.put(playerId, mode);
    }

    public int datasetCount() {
        return datasetCount.get();
    }

    public synchronized CompletableFuture<RnnTrainingResult> trainAsync(int epochs) {
        if (epochs < 1) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("epochs must be positive"));
        }

        ExecutorService submittedExecutor = trainingExecutor;
        ThreadPoolExecutor submittedDatasetExecutor = datasetExecutor;
        RnnDatasetStore submittedStore = datasetStore;
        RnnModel submittedModel = model;
        Path submittedModelPath = modelPath;
        if (submittedExecutor == null || submittedExecutor.isShutdown()
                || submittedDatasetExecutor == null || submittedDatasetExecutor.isShutdown()
                || submittedStore == null || submittedModel == null || submittedModelPath == null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("RNN service is unavailable"));
        }

        CompletableFuture<RnnTrainingResult> future = new CompletableFuture<>();
        if (!activeTraining.compareAndSet(null, future)) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("RNN training is already running"));
        }

        try {
            submittedDatasetExecutor.execute(() -> prepareTraining(submittedExecutor,
                    submittedStore, submittedModel, submittedModelPath, epochs, future));
        } catch (RejectedExecutionException exception) {
            activeTraining.compareAndSet(future, null);
            future.completeExceptionally(exception);
        }
        return future;
    }

    public boolean isAvailable() {
        ThreadPoolExecutor currentExecutor = inferenceExecutor;
        return model != null && currentExecutor != null && !currentExecutor.isShutdown();
    }

    public boolean isTraining() {
        return activeTraining.get() != null;
    }

    public RnnServiceStatus status() {
        if (trainingExecutor == null) return RnnServiceStatus.STOPPED;
        if (isTraining()) return RnnServiceStatus.TRAINING;
        return isAvailable() ? RnnServiceStatus.AVAILABLE : RnnServiceStatus.UNAVAILABLE;
    }

    public RnnTrainingSettings trainingSettings() {
        return requireModel().trainingSettings();
    }

    public synchronized void setTrainingSettings(RnnTrainingSettings settings) {
        Objects.requireNonNull(settings, "settings");
        rejectWhileTraining("training settings");
        requireModel().setTrainingSettings(settings);
    }

    public double decisionThreshold() {
        return requireModel().decisionThreshold();
    }

    public synchronized void setDecisionThreshold(double threshold) {
        rejectWhileTraining("decision threshold");
        requireModel().setDecisionThreshold(threshold);
    }

    public boolean enqueueSample(RotationSequence sequence, RnnRecordingMode mode) {
        Objects.requireNonNull(sequence, "sequence");
        Objects.requireNonNull(mode, "mode");
        if (mode == RnnRecordingMode.OFF) {
            throw new IllegalArgumentException("Cannot record a sample with OFF mode");
        }

        ThreadPoolExecutor submittedExecutor = datasetExecutor;
        RnnDatasetStore submittedStore = datasetStore;
        if (submittedExecutor == null || submittedStore == null || submittedExecutor.isShutdown()) {
            LogUtil.warn("RNN dataset save rejected because the service is stopped");
            return false;
        }

        RnnTrainingSample sample = new RnnTrainingSample(sequence, mode == RnnRecordingMode.CHEAT);
        try {
            submittedExecutor.execute(() -> saveSample(submittedStore, sample));
            return true;
        } catch (RejectedExecutionException exception) {
            LogUtil.warn("RNN dataset save rejected because the queue is full");
            return false;
        }
    }

    @Override
    public synchronized void stop() {
        ThreadPoolExecutor currentInferenceExecutor = inferenceExecutor;
        ThreadPoolExecutor currentDatasetExecutor = datasetExecutor;
        ExecutorService currentTrainingExecutor = trainingExecutor;
        inferenceExecutor = null;
        datasetExecutor = null;
        trainingExecutor = null;
        datasetStore = null;
        modelPath = null;
        model = null;
        recordingModes.clear();
        CompletableFuture<RnnTrainingResult> training = activeTraining.getAndSet(null);
        if (training != null) {
            training.completeExceptionally(new CancellationException("RNN service stopped"));
        }
        if (currentInferenceExecutor != null) currentInferenceExecutor.shutdownNow();
        if (currentDatasetExecutor != null) shutdownDatasetExecutor(currentDatasetExecutor);
        if (currentTrainingExecutor != null) currentTrainingExecutor.shutdownNow();
    }

    private void predict(ThreadPoolExecutor submittedExecutor, RnnModel submittedModel,
                         RotationSequence sequence, Consumer<Double> callback) {
        double score = Double.NaN;
        try {
            score = submittedModel.predict(sequence);
        } catch (RuntimeException exception) {
            LogUtil.error("RNN prediction failed", exception);
        }

        if (inferenceExecutor != submittedExecutor || model != submittedModel) score = Double.NaN;
        try {
            callback.accept(score);
        } catch (RuntimeException exception) {
            LogUtil.error("RNN prediction callback failed", exception);
        }
    }

    private void saveSample(RnnDatasetStore submittedStore, RnnTrainingSample sample) {
        try {
            submittedStore.save(sample);
            datasetCount.incrementAndGet();
        } catch (IOException | RuntimeException exception) {
            LogUtil.error("Failed to save RNN dataset sample", exception);
        }
    }

    private void prepareTraining(ExecutorService submittedExecutor, RnnDatasetStore submittedStore,
                                 RnnModel submittedModel, Path submittedModelPath, int epochs,
                                 CompletableFuture<RnnTrainingResult> future) {
        try {
            var samples = submittedStore.load();
            if (future.isDone()) return;
            submittedExecutor.execute(() -> train(submittedExecutor, submittedModel,
                    submittedModelPath, samples, epochs, future));
        } catch (IOException | RuntimeException exception) {
            activeTraining.compareAndSet(future, null);
            future.completeExceptionally(exception);
        }
    }

    private void train(ExecutorService submittedExecutor, RnnModel submittedModel,
                       Path submittedModelPath, List<RnnTrainingSample> samples, int epochs,
                       CompletableFuture<RnnTrainingResult> future) {
        try {
            if (samples.isEmpty()) {
                throw new IllegalStateException("RNN dataset is empty");
            }
            boolean hasCheat = samples.stream().anyMatch(RnnTrainingSample::positive);
            boolean hasLegit = samples.stream().anyMatch(sample -> !sample.positive());
            if (!hasCheat || !hasLegit) {
                throw new IllegalStateException("RNN dataset must contain legit and cheat samples");
            }
            RnnModel candidate = copyModel(submittedModel);
            RnnTrainingResult result = candidate.train(samples, epochs);
            publishCandidate(submittedExecutor, submittedModel, submittedModelPath, candidate);
            activeTraining.compareAndSet(future, null);
            future.complete(result);
        } catch (IOException | RuntimeException exception) {
            activeTraining.compareAndSet(future, null);
            future.completeExceptionally(exception);
        }
    }

    private RnnModel copyModel(RnnModel source) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        source.save(output);
        return RnnModel.load(new ByteArrayInputStream(output.toByteArray()));
    }

    private void publishCandidate(ExecutorService submittedExecutor, RnnModel submittedModel,
                                  Path destination, RnnModel candidate) throws IOException {
        Path directory = destination.getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".m1-rnn-", ".tmp");
        try {
            candidate.save(temporary);
            synchronized (this) {
                if (trainingExecutor != submittedExecutor || submittedExecutor.isShutdown()
                        || model != submittedModel) {
                    throw new CancellationException("RNN service changed during training");
                }
                moveReplacing(temporary, destination);
                model = candidate;
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private RnnModel requireModel() {
        RnnModel currentModel = model;
        if (currentModel == null) throw new IllegalStateException("RNN model is unavailable");
        return currentModel;
    }

    private void rejectWhileTraining(String setting) {
        if (isTraining()) {
            throw new IllegalStateException("Cannot change RNN " + setting + " during training");
        }
    }

    private static ThreadPoolExecutor boundedExecutor(String threadName, int queueCapacity) {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), runnable -> {
                    Thread thread = new Thread(runnable, threadName);
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    private static void shutdownDatasetExecutor(ThreadPoolExecutor executor) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                int droppedTasks = executor.shutdownNow().size();
                LogUtil.warn("RNN dataset shutdown timed out; discarded " + droppedTasks
                        + " queued samples");
            }
        } catch (InterruptedException exception) {
            int droppedTasks = executor.shutdownNow().size();
            Thread.currentThread().interrupt();
            LogUtil.warn("RNN dataset shutdown interrupted; discarded " + droppedTasks
                    + " queued samples");
        }
    }

    private static void moveReplacing(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
