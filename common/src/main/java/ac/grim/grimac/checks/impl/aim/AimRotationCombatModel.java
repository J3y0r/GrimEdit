package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;

import java.util.ArrayList;
import java.util.List;

final class AimRotationCombatModel {
    private static final int ATTACK_WINDOW = 6;
    private static final double SNAP_YAW_SPEED = 25;
    private static final double SNAP_PITCH_SPEED = 15;
    private static final double MAX_YAW_ERROR = 2.5;
    private static final double MAX_PITCH_ERROR = 4;
    private static final double MAX_CENTER_YAW_ERROR = 0.35;
    private static final double MAX_CENTER_PITCH_ERROR = 0.75;
    private static final double MIN_TRACKING_YAW_SPEED = 2.6;
    private static final double MIN_CONVERGENCE_SPEED = 0.5;
    private static final double MIN_CONVERGENCE_ERROR = 2.5;
    private static final double MIN_CONVERGENCE_REDUCTION = 1.5;

    private AimRotationCombatModel() {}

    static CombatScore calculateScore(List<RotationSample> samples,
                                      AimRotationProcessor.CombatAttackSnapshot attack) {
        if (samples.isEmpty()) {
            return CombatScore.NONE;
        }

        List<RotationSample> attackSamples = new ArrayList<>();
        for (RotationSample sample : samples) {
            if (sample.sequence() >= attack.rotationSequence() - ATTACK_WINDOW
                    && sample.sequence() <= attack.rotationSequence()) {
                attackSamples.add(sample);
            }
        }

        RotationSample attackSample = findAttackSample(attackSamples, attack);
        if (attackSample == null) {
            return CombatScore.NONE;
        }

        RotationSample largestRotation = attackSample;
        for (RotationSample sample : attackSamples) {
            if (sample.targetId() != attack.entityId()
                    || sample.sequence() < attack.rotationSequence() - 2) {
                continue;
            }
            if (sample.yawSpeed() + sample.pitchSpeed()
                    > largestRotation.yawSpeed() + largestRotation.pitchSpeed()) {
                largestRotation = sample;
            }
        }

        double score = 0;
        List<String> features = new ArrayList<>();
        if (isCenterAligned(attackSample)) {
            score += 1.5;
            features.add("center");
        } else if (!isHitboxAligned(attackSample)) {
            return CombatScore.NONE;
        }

        if (hasLinearConvergence(attackSamples, attack)) {
            score += 2;
            features.add("converge");
        }

        if (isLargeRotation(largestRotation.yawSpeed(), largestRotation.pitchSpeed())) {
            score += 2;
            features.add("snap");
        }

        if (attack.targetSwitched()) {
            score += 2;
            features.add("switch");
        }

        if (features.size() > 1 && hasNoCorrection(attackSamples, attack.entityId())) {
            score += 0.5;
            features.add("shape");
        }

        return new CombatScore(score, String.join("+", features), largestRotation.yawSpeed(),
                largestRotation.pitchSpeed(), attackSample.centerYawError(), attackSamples.size());
    }

    private static RotationSample findAttackSample(List<RotationSample> samples,
                                                   AimRotationProcessor.CombatAttackSnapshot attack) {
        RotationSample closest = null;
        long closestDistance = Long.MAX_VALUE;
        for (RotationSample sample : samples) {
            if (sample.targetId() != attack.entityId() || sample.sequence() > attack.rotationSequence()) {
                continue;
            }

            long distance = Math.abs(sample.sequence() - attack.rotationSequence());
            if (distance < closestDistance) {
                closest = sample;
                closestDistance = distance;
            }
        }
        return closest;
    }

    private static boolean isLargeRotation(double yawSpeed, double pitchSpeed) {
        return yawSpeed >= SNAP_YAW_SPEED || pitchSpeed >= SNAP_PITCH_SPEED;
    }

    private static boolean isHitboxAligned(RotationSample sample) {
        return hitboxYawError(sample) <= MAX_YAW_ERROR
                && sample.pitchError() <= MAX_PITCH_ERROR;
    }

    private static float hitboxYawError(RotationSample sample) {
        return Math.min(sample.centerYawError(), sample.closestYawError());
    }

    private static boolean isCenterAligned(RotationSample sample) {
        return sample.centerYawError() <= MAX_CENTER_YAW_ERROR
                && sample.pitchError() <= MAX_CENTER_PITCH_ERROR;
    }

    private static boolean hasLinearConvergence(List<RotationSample> samples,
                                                AimRotationProcessor.CombatAttackSnapshot attack) {
        RotationSample first = null;
        RotationSample previous = null;
        RotationSample last = null;
        int samplesWithMotion = 0;
        int yawDirection = 0;

        for (RotationSample sample : samples) {
            if (sample.sequence() > attack.rotationSequence() || sample.targetId() != attack.entityId()
                    || sample.yawSpeed() + sample.pitchSpeed() < MIN_CONVERGENCE_SPEED) {
                continue;
            }

            if (first == null) {
                first = sample;
            }
            if (previous != null && aimError(sample) > aimError(previous) + MAX_CENTER_YAW_ERROR) {
                return false;
            }

            if (sample.yawSpeed() >= sample.pitchSpeed()) {
                int direction = Float.compare(sample.yawDelta(), 0);
                if (direction != 0) {
                    if (yawDirection != 0 && yawDirection != direction) {
                        return false;
                    }
                    yawDirection = direction;
                }
            }

            previous = sample;
            last = sample;
            samplesWithMotion++;
        }

        return samplesWithMotion >= 3 && first != null && last != null
                && aimError(first) >= MIN_CONVERGENCE_ERROR
                && aimError(first) - aimError(last) >= MIN_CONVERGENCE_REDUCTION;
    }

    private static double aimError(RotationSample sample) {
        return Math.hypot(sample.centerYawError(), sample.pitchError());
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
                          float centerYawError, float closestYawError, float pitchError, int targetId) {}

    record CombatScore(double total, String feature, float yawSpeed, float pitchSpeed,
                       float error, int samples) {
        private static final CombatScore NONE = new CombatScore(0, "none", 0, 0, 0, 0);
    }
}
