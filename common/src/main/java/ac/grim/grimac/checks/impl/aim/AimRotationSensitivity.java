package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

/*
 * Portions adapted from Intave's RotationSensitivityHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationSensitivityHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationSensitivity", stableKey = "grim.aim.rotation_sensitivity",
        description = "Sent inconsistent sensitivity steps while attacking", experimental = true, setback = -1)
public final class AimRotationSensitivity extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("gcd={f64} difference={f64} balance={uint}");

    private double previousGcd;
    private int inconsistencyBalance;

    public AimRotationSensitivity(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        if (processor.getTarget() == null || !processor.isPastTeleport(20) || !processor.hasRecentAttack(200)) {
            return;
        }

        double pitchDifference = rotationUpdate.getDeltaYRotABS();
        if (pitchDifference <= 0) {
            previousGcd = 0;
            return;
        }

        if (previousGcd == 0) {
            previousGcd = pitchDifference;
            return;
        }

        double gcd = AimRotationMath.rotationGcd(previousGcd, pitchDifference);
        double difference = Math.abs(gcd - previousGcd);
        previousGcd = gcd;

        if (difference > 0.001) {
            if (pitchDifference > 1) {
                inconsistencyBalance += pitchDifference > 5 ? 10 : 5;
                if (inconsistencyBalance >= 400
                        && Math.round(inconsistencyBalance / 2D) % 50 == 0) {
                    flag(V.write(verbose()).f64(gcd).f64(difference).uint(inconsistencyBalance));
                    inconsistencyBalance = 300;
                }
            }
        } else if (inconsistencyBalance > 0) {
            inconsistencyBalance--;
        }
    }
}
