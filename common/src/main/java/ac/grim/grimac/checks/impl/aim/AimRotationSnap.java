package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

/*
 * Portions adapted from Intave's RotationSnapHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationSnapHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationSnap", stableKey = "grim.aim.rotation_snap",
        description = "Snapped rotation around combat actions", experimental = true, setback = -1)
public final class AimRotationSnap extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("previous={f32} snap={f32} current={f32} confidence={f64}");

    private double previousYawMotion;
    private double lastYawMotion;
    private double confidence;

    public AimRotationSnap(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        double yawMotion = rotationUpdate.getDeltaXRotABS();

        if (processor.isReady() && AimRotationMath.isSnap(previousYawMotion, lastYawMotion, yawMotion)
                && (processor.hasRecentAttack(150) || processor.hasRecentSwing(150))) {
            double increase = calculateViolation(lastYawMotion,
                    processor.getTarget() != null && processor.getTarget().lookChanged(),
                    processor.hasRecentBlockPlace(150));
            confidence += increase;
            if (confidence >= 30) {
                flag(V.write(verbose()).f32((float) previousYawMotion).f32((float) lastYawMotion)
                        .f32((float) yawMotion).f64(confidence));
                confidence -= 30;
            }
        } else if (player.x != player.lastX && player.z != player.lastZ) {
            confidence = Math.max(0, confidence - 0.01);
        }

        previousYawMotion = lastYawMotion;
        lastYawMotion = yawMotion;
    }

    private double calculateViolation(double snap, boolean lookChanged, boolean blockPlace) {
        double violation;
        if (snap > 360) {
            violation = 120;
        } else if (snap > 178) {
            violation = 50;
        } else if (snap > 90) {
            violation = 20;
        } else if (snap > 50) {
            violation = 10;
        } else {
            violation = 7;
        }
        if (blockPlace) {
            violation *= 1.5;
        }
        if (lookChanged) {
            violation *= 2;
        }
        return violation / 3;
    }
}
