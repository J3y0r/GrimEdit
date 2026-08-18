package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;

import java.util.ArrayList;
import java.util.List;

final class AimRotationCombatModel {
    private static final int RECENT_SAMPLE_COUNT = 8;
    private static final double SNAP_YAW_SPEED = 25;
    private static final double SNAP_PITCH_SPEED = 15;
    private static final double MAX_YAW_ERROR = 2.5;
    private static final double MAX_PITCH_ERROR = 4;
    private static final double MIN_TRACKING_YAW_SPEED = 2.6;

    private AimRotationCombatModel() {}

    static CombatScore calculateScore(List<RotationSample> samples,
                                      AimRotationProcessor.AttackSnapshot attack) {
        if (samples.isEmpty()) {
            return CombatScore.NONE;
        }

        RotationSample latest = samples.get(samples.size() - 1);
        if (latest.targetId() != attack.entityId() || !latest.lookingAtTarget()
                || !isLowError(latest.yawError(), latest.pitchError())) {
            return CombatScore.NONE;
        }

        List<RotationSample> attackSamples = new ArrayList<>();
        for (RotationSample sample : samples) {
            if (sample.sequence() >= attack.rotationSequence() - 5
                    && sample.sequence() <= attack.rotationSequence() + 1) {
                attackSamples.add(sample);
            }
        }

        RotationSample largestRotation = null;
        for (RotationSample sample : attackSamples) {
            if (sample.sequence() < attack.rotationSequence() - 2) {
                continue;
            }
            if (largestRotation == null || sample.yawSpeed() + sample.pitchSpeed()
                    > largestRotation.yawSpeed() + largestRotation.pitchSpeed()) {
                largestRotation = sample;
            }
        }

        if (largestRotation == null || !isLargeRotation(largestRotation.yawSpeed(), largestRotation.pitchSpeed())) {
            return CombatScore.NONE;
        }

        double score = 2;
        List<String> features = new ArrayList<>();
        features.add("snap");
        if (attack.targetSwitched()) {
            score += 3;
            features.add("switch");
        }

        int movingSamples = 0;
        int lowErrorSamples = 0;
        double errorSum = 0;
        List<Double> errors = new ArrayList<>();
        for (int index = Math.max(0, attackSamples.size() - RECENT_SAMPLE_COUNT); index < attackSamples.size(); index++) {
            RotationSample sample = attackSamples.get(index);
            if (sample.targetId() != attack.entityId() || !sample.moving()
                    || sample.yawSpeed() < MIN_TRACKING_YAW_SPEED) {
                continue;
            }

            movingSamples++;
            errorSum += sample.yawError();
            errors.add((double) sample.yawError());
            if (isLowError(sample.yawError(), sample.pitchError())) {
                lowErrorSamples++;
            }
        }

        if (movingSamples >= 6 && lowErrorSamples >= 5) {
            double averageError = errorSum / movingSamples;
            double deviation = AimRotationMath.standardDeviation(errors);
            if (averageError <= 2 && deviation <= 1) {
                score += 1.5;
                features.add("follow");
            }
        }

        if (features.size() > 1 && hasNoCorrection(attackSamples, attack.entityId())) {
            score += 0.5;
            features.add("shape");
        }

        return new CombatScore(score, String.join("+", features), largestRotation.yawSpeed(),
                largestRotation.pitchSpeed(), latest.yawError(), attackSamples.size());
    }

    private static boolean isLargeRotation(double yawSpeed, double pitchSpeed) {
        return yawSpeed >= SNAP_YAW_SPEED || pitchSpeed >= SNAP_PITCH_SPEED;
    }

    private static boolean isLowError(float yawError, float pitchError) {
        return yawError <= MAX_YAW_ERROR && pitchError <= MAX_PITCH_ERROR;
    }

    private static boolean hasNoCorrection(List<RotationSample> samples, int targetId) {
        int firstDirection = 0;
        int movingSamples = 0;
        for (int index = Math.max(0, samples.size() - 6); index < samples.size(); index++) {
            RotationSample sample = samples.get(index);
            if (sample.targetId() != targetId || sample.yawSpeed() < MIN_TRACKING_YAW_SPEED) {
                continue;
            }

            int direction = Float.compare(sample.yawDelta(), 0);
            if (direction == 0) {
                continue;
            }
            if (firstDirection == 0) {
                firstDirection = direction;
            } else if (firstDirection != direction) {
                return false;
            }
            movingSamples++;
        }
        return movingSamples >= 5;
    }

    record RotationSample(long sequence, float yawDelta, float yawSpeed, float pitchSpeed,
                          float yawError, float pitchError, boolean moving,
                          boolean lookingAtTarget, int targetId) {}

    record CombatScore(double total, String feature, float yawSpeed, float pitchSpeed,
                       float error, int samples) {
        private static final CombatScore NONE = new CombatScore(0, "none", 0, 0, 0, 0);
    }
}
