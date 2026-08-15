package ac.grim.grimac.checks.impl.click;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class TriggerBotState {
    private static final long INSTANT_WINDOW_NANOS = TimeUnit.MILLISECONDS.toNanos(75);
    private static final long FLAG_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final int MIN_SAMPLES = 12;
    private static final int MIN_GENERATIONS = 3;
    private static final int MIN_INSTANT_SAMPLES = 4;
    private static final double MIN_CONFIDENCE = 5.0;

    private final Deque<Result> results = new ArrayDeque<>();
    private Acquisition acquisition;
    private Integer currentTargetId;
    private long sampleSequence;
    private long generation;
    private long lastFlagNanos = Long.MIN_VALUE;
    private double confidence;
    private long acquisitionWindowNanos;
    private int sampleWindow;
    private double flagRatio;

    TriggerBotState(int acquisitionWindowMs, int sampleWindow, double flagRatio) {
        configure(acquisitionWindowMs, sampleWindow, flagRatio);
    }

    void configure(int acquisitionWindowMs, int sampleWindow, double flagRatio) {
        acquisitionWindowNanos = TimeUnit.MILLISECONDS.toNanos(acquisitionWindowMs);
        this.sampleWindow = sampleWindow;
        this.flagRatio = flagRatio;
        reset();
    }

    Completion sample(Integer targetId, long now) {
        long sequence = ++sampleSequence;
        if (!Objects.equals(currentTargetId, targetId)) {
            Completion completion = acquisition == null || acquisition.completed
                    ? null
                    : complete(acquisition, false, false, now - acquisition.nanoTime);
            acquisition = null;
            currentTargetId = targetId;
            if (targetId != null) {
                acquisition = new Acquisition(targetId, now, sequence, ++generation);
            }
            return completion;
        }

        if (targetId == null || acquisition == null || acquisition.completed) {
            return null;
        }

        long delayNanos = now - acquisition.nanoTime;
        return delayNanos > acquisitionWindowNanos
                ? complete(acquisition, false, false, delayNanos)
                : null;
    }

    Completion attack(int targetId, long now) {
        Acquisition active = acquisition;
        if (active == null || active.completed || currentTargetId == null || targetId != currentTargetId) {
            return null;
        }

        long delayNanos = now - active.nanoTime;
        long sequenceAge = sampleSequence - active.sampleSequence;
        if (delayNanos < 0 || sequenceAge < 0) {
            return null;
        }

        boolean quick = delayNanos <= acquisitionWindowNanos;
        boolean instant = quick && delayNanos <= INSTANT_WINDOW_NANOS && sequenceAge <= 1;
        return complete(active, instant, quick, delayNanos);
    }

    FlagSnapshot flagSnapshot(long now) {
        if (results.size() < MIN_SAMPLES) return null;

        int quickCount = 0;
        int instantCount = 0;
        Set<Long> generations = new HashSet<>();
        for (Result result : results) {
            if (result.quick) quickCount++;
            if (result.instant) instantCount++;
            generations.add(result.generation);
        }

        double ratio = quickCount / (double) results.size();
        if (generations.size() < MIN_GENERATIONS
                || ratio < flagRatio
                || instantCount < MIN_INSTANT_SAMPLES
                || confidence < MIN_CONFIDENCE
                || lastFlagNanos != Long.MIN_VALUE && now - lastFlagNanos < FLAG_COOLDOWN_NANOS) {
            return null;
        }
        return new FlagSnapshot(ratio, instantCount, results.size());
    }

    void recordFlag(long now) {
        confidence = clampConfidence(confidence * 0.5);
        lastFlagNanos = now;
    }

    void discardAcquisition() {
        acquisition = null;
        currentTargetId = null;
    }

    void reset() {
        discardAcquisition();
        results.clear();
        confidence = 0;
        sampleSequence = 0;
        generation = 0;
        lastFlagNanos = Long.MIN_VALUE;
    }

    Integer currentTargetId() {
        return currentTargetId;
    }

    int sampleCount() {
        return results.size();
    }

    double confidence() {
        return confidence;
    }

    private Completion complete(Acquisition active, boolean instant, boolean quick, long delayNanos) {
        if (active.completed) return null;
        active.completed = true;

        double score = instant ? 1.0 : quick ? 0.5 : -0.25;
        results.addLast(new Result(active.generation, quick, instant));
        while (results.size() > sampleWindow) {
            results.removeFirst();
        }
        confidence = clampConfidence(confidence + score);
        return new Completion(active.targetId, Math.max(0, delayNanos), quick, instant);
    }

    private static double clampConfidence(double value) {
        return Math.max(0, Math.min(16, value));
    }

    record Completion(int targetId, long delayNanos, boolean quick, boolean instant) {}

    record FlagSnapshot(double quickRatio, int instantSamples, int samples) {}

    private record Result(long generation, boolean quick, boolean instant) {}

    private static final class Acquisition {
        private final int targetId;
        private final long nanoTime;
        private final long sampleSequence;
        private final long generation;
        private boolean completed;

        private Acquisition(int targetId, long nanoTime, long sampleSequence, long generation) {
            this.targetId = targetId;
            this.nanoTime = nanoTime;
            this.sampleSequence = sampleSequence;
            this.generation = generation;
        }
    }
}
