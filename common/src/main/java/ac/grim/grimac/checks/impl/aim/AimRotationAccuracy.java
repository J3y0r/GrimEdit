package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

import java.util.ArrayList;
import java.util.List;

/*
 * Portions adapted from Intave's RotationAccuracyYawHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationAccuracyYawHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationAccuracy", stableKey = "grim.aim.rotation_accuracy",
        description = "Maintained unusually precise aim at a moving target", experimental = true, setback = -1)
public final class AimRotationAccuracy extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("yawError={f32} yawDelta={f32} balance={f64}");

    private final List<Double> yawSpeeds = new ArrayList<>();
    private final List<Double> yawErrors = new ArrayList<>();
    private double followBalance;
    private double accuracyBalance;
    private int longTermAccuracy;
    private double rotationAccuracyVl;
    private double snapVl;
    private int lastBodyDirection;
    private int hitboxCornerBalance;
    private float previousYawError;

    public AimRotationAccuracy(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !processor.isPastTeleport(5) || !processor.hasRecentAttack(1_000)) {
            return;
        }

        double yawSpeed = AimRotationMath.yawDistance(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw());
        checkSnap(processor, target, rotationUpdate.getDeltaXRotABS());

        if (target.moving() && yawSpeed > 1) {
            checkFollow(target.yawError(), yawSpeed);
            checkShortTermAccuracy(target.yawError(), yawSpeed);
            checkLongTermAccuracy(target.yawError(), yawSpeed);
        }
        checkHitboxCorners(processor, target, yawSpeed);
        checkYawAccuracyAverage(target, yawSpeed);
    }

    private void checkSnap(AimRotationProcessor processor, AimRotationProcessor.TargetData target, double yawSpeed) {
        if (processor.hasRecentAttack(150) && yawSpeed > 1_001
                && processor.getLastAttackReach() > 1
                && !processor.hasRecentlySwitchedTarget(200)) {
            if (snapVl++ > 0) {
                flag(V.write(verbose()).f32(target.yawError()).f32((float) yawSpeed).f64(snapVl));
            }
        } else if (snapVl > 0) {
            snapVl = Math.max(0, snapVl - 0.1);
        }
    }

    private void checkFollow(float yawError, double yawSpeed) {
        if (yawSpeed < 3) {
            return;
        }

        double increase = Math.max(-2.5, Math.min(2, (2.2 - yawError) * Math.min(6, yawSpeed)));
        followBalance = Math.max(0, followBalance + increase);
        if (followBalance > 25) {
            flag(V.write(verbose()).f32(yawError).f32((float) yawSpeed).f64(followBalance));
            followBalance -= 7;
        }
    }

    private void checkShortTermAccuracy(float yawError, double yawSpeed) {
        if (yawSpeed < 3) {
            return;
        }

        accuracyBalance = Math.max(0, accuracyBalance + 2 - yawError / 0.8);
        int suspiciousLevel = (int) accuracyBalance;
        if (suspiciousLevel > 8) {
            if (rotationAccuracyVl++ > 3) {
                flag(V.write(verbose()).f32(yawError).f32((float) yawSpeed).f64(suspiciousLevel));
            }
        } else if (rotationAccuracyVl > 0) {
            rotationAccuracyVl = Math.max(0, rotationAccuracyVl - 0.005);
        }
    }

    private void checkLongTermAccuracy(float yawError, double yawSpeed) {
        if (yawError > 4) {
            longTermAccuracy = 0;
        } else if (longTermAccuracy++ > 50) {
            flag(V.write(verbose()).f32(yawError).f32((float) yawSpeed).f64(longTermAccuracy));
            longTermAccuracy = 0;
        }
    }

    private void checkHitboxCorners(AimRotationProcessor processor,
                                    AimRotationProcessor.TargetData target, double yawSpeed) {
        if (Math.hypot(target.motionX(), target.motionZ()) < 0.05
                || processor.getLastAttackReach() < 1 || !target.moving()) {
            return;
        }

        int direction = target.perfectYaw() > player.yaw ? 1 : 0;
        if (lastBodyDirection != direction) {
            hitboxCornerBalance = 0;
        } else if (yawSpeed > 3 && !player.inVehicle()) {
            float deviation = Math.abs(previousYawError - target.yawError());
            double increase = Math.max(-0.2, Math.min(4, (1 - deviation) * 4));
            hitboxCornerBalance = (int) Math.max(0, Math.min(100, hitboxCornerBalance + increase));
            if (hitboxCornerBalance > 30) {
                flag(V.write(verbose()).f32(target.yawError()).f32((float) yawSpeed).f64(hitboxCornerBalance));
                hitboxCornerBalance -= 20;
            }
        }

        lastBodyDirection = direction;
        previousYawError = target.yawError();
    }

    private void checkYawAccuracyAverage(AimRotationProcessor.TargetData target, double yawSpeed) {
        if (yawSpeeds.size() > 40) {
            double yawAverage = average(yawSpeeds);
            double maxDistanceToPerfectYaw = yawErrors.stream().mapToDouble(Double::doubleValue).max().orElse(0);
            double averageError = average(yawErrors);

            if (yawAverage > 0) {
                double averageRatio = yawAverage / averageError;
                double maxRatio = maxDistanceToPerfectYaw / yawAverage;
                if (maxRatio < 2 && maxDistanceToPerfectYaw < 30) {
                    flag(V.write(verbose()).f32((float) maxDistanceToPerfectYaw).f32((float) yawAverage).f64(maxRatio));
                }
                if (yawAverage >= 3.5 && maxDistanceToPerfectYaw <= 12.5 && averageRatio > 1) {
                    flag(V.write(verbose()).f32((float) averageError).f32((float) yawAverage).f64(averageRatio));
                }
            }
            yawSpeeds.clear();
            yawErrors.clear();
        }

        if (target.moving()) {
            yawErrors.add((double) target.yawError());
            yawSpeeds.add(yawSpeed);
        }
    }

    private static double average(List<Double> values) {
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total / values.size();
    }
}
