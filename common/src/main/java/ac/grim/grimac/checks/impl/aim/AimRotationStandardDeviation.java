package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

import java.util.ArrayDeque;
import java.util.Deque;

/*
 * Portions adapted from Intave's RotationStandardDeviationHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationStandardDeviationHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationStandardDeviation", stableKey = "grim.aim.rotation_standard_deviation",
        description = "Maintained unusually low aim deviation at a moving target", experimental = true, setback = -1)
public final class AimRotationStandardDeviation extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("axis={str} deviation={f64} samples={uint}");
    private static final int YAW_SAMPLE_COUNT = 7;
    private static final int PITCH_SAMPLE_COUNT = 10;

    private final Deque<Double> yawErrors = new ArrayDeque<>();
    private final Deque<Double> pitchErrors = new ArrayDeque<>();
    private double yawBalance;
    private double pitchBalance;

    public AimRotationStandardDeviation(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !target.moving() || !processor.hasRecentAttack(500)) {
            return;
        }

        double yawSpeed = AimRotationMath.yawDistance(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw());
        if (yawSpeed > 2.6F) {
            addSample(yawErrors, target.yawError(), YAW_SAMPLE_COUNT);
        }
        if (rotationUpdate.getDeltaYRotABS() > 0.5F && yawSpeed > 3) {
            addSample(pitchErrors, target.pitchError(), PITCH_SAMPLE_COUNT);
        }

        if (yawErrors.size() >= YAW_SAMPLE_COUNT) {
            double deviation = AimRotationMath.standardDeviation(yawErrors);
            if (deviation < 1.0) {
                if (yawBalance++ >= 2) {
                    flag(V.write(verbose()).str("yaw").f64(deviation).uint(yawErrors.size()));
                    yawBalance--;
                }
            } else if (yawBalance > 0) {
                yawBalance = Math.max(0, yawBalance - 0.2);
            }
            yawErrors.clear();
        }

        if (pitchErrors.size() >= PITCH_SAMPLE_COUNT) {
            double deviation = AimRotationMath.standardDeviation(pitchErrors);
            if (deviation < 3.0) {
                if (pitchBalance++ >= 4) {
                    flag(V.write(verbose()).str("pitch").f64(deviation).uint(pitchErrors.size()));
                    pitchBalance -= 2;
                }
            } else if (pitchBalance > 0) {
                pitchBalance = Math.max(0, pitchBalance - 0.2);
            }
            pitchErrors.clear();
        }
    }

    private static void addSample(Deque<Double> samples, double value, int sampleCount) {
        samples.addLast(value);
        if (samples.size() > sampleCount) {
            samples.removeFirst();
        }
    }

}
