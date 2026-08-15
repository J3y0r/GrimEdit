package ac.grim.grimac.checks.impl.click;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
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
    private final Map<Integer, Object> legacyIdentities = new HashMap<>();
    private Acquisition acquisition;
    private TargetRef currentTarget;
    private long tickSequence;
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

    Completion sample(Object target, long now) {
        TargetRef targetRef = normalizeTarget(target);
        long tick = ++tickSequence;
        if (!sameTarget(currentTarget, targetRef)) {
            Completion completion = acquisition == null || acquisition.completed
                    ? null
                    : complete(acquisition, false, false, now - acquisition.nanoTime);
            acquisition = null;
            currentTarget = targetRef;
            if (targetRef != null) {
                acquisition = new Acquisition(targetRef, now, tick, ++generation);
            }
            return completion;
        }

        if (targetRef == null || acquisition == null || acquisition.completed) {
            return null;
        }

        long delayNanos = now - acquisition.nanoTime;
        return delayNanos > acquisitionWindowNanos
                ? complete(acquisition, false, false, delayNanos)
                : null;
    }

    Completion attack(Object target, long now) {
        TargetRef targetRef = normalizeTarget(target);
        Acquisition active = acquisition;
        if (active == null || active.completed || currentTarget == null || !sameTarget(currentTarget, targetRef)) {
            return null;
        }

        long delayNanos = now - active.nanoTime;
        long tickAge = tickSequence - active.sampleTick;
        if (delayNanos < 0 || tickAge < 0) {
            return null;
        }

        boolean quick = delayNanos <= acquisitionWindowNanos;
        boolean instant = quick && delayNanos <= INSTANT_WINDOW_NANOS && tickAge <= 1;
        return complete(active, instant, quick, delayNanos);
    }

    Completion sample(int entityId, Object identity, long now) {
        return sample(new TargetRef(entityId, identity), now);
    }

    Completion attack(int entityId, Object identity, long now) {
        return attack(new TargetRef(entityId, identity), now);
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
        currentTarget = null;
    }

    void reset() {
        discardAcquisition();
        results.clear();
        confidence = 0;
        tickSequence = 0;
        generation = 0;
        lastFlagNanos = Long.MIN_VALUE;
    }

    Integer currentTargetId() {
        return currentTarget == null ? null : currentTarget.entityId();
    }

    TargetRef currentTarget() {
        return currentTarget;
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
        return new Completion(active.entityRef.entityId(), Math.max(0, delayNanos), quick, instant);
    }

    private static double clampConfidence(double value) {
        return Math.max(0, Math.min(16, value));
    }

    record Completion(int targetId, long delayNanos, boolean quick, boolean instant) {}

    record FlagSnapshot(double quickRatio, int instantSamples, int samples) {}

    private record Result(long generation, boolean quick, boolean instant) {}

    private TargetRef normalizeTarget(Object target) {
        if (target == null) return null;
        if (target instanceof TargetRef targetRef) return targetRef;
        if (target instanceof Integer entityId) {
            return new TargetRef(entityId, legacyIdentities.computeIfAbsent(entityId, ignored -> new Object()));
        }
        throw new IllegalArgumentException("Unsupported target reference: " + target.getClass());
    }

    private static boolean sameTarget(TargetRef first, TargetRef second) {
        return first == second || first != null && second != null
                && first.entityId() == second.entityId() && first.identity() == second.identity();
    }

    private static final class Acquisition {
        private final TargetRef entityRef;
        private final long nanoTime;
        private final long sampleTick;
        private final long generation;
        private boolean completed;

        private Acquisition(TargetRef entityRef, long nanoTime, long sampleTick, long generation) {
            this.entityRef = entityRef;
            this.nanoTime = nanoTime;
            this.sampleTick = sampleTick;
            this.generation = generation;
        }
    }
}
