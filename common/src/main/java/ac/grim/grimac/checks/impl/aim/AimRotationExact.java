package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

/*
 * Portions adapted from Intave's RotationExactHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationExactHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationExact", stableKey = "grim.aim.rotation_exact",
        description = "Repeatedly aligned exactly with a moving target", experimental = true, setback = -1)
public final class AimRotationExact extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("axis={str} error={f32} delta={f32}");

    public AimRotationExact(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !processor.isPastTeleport(20) || !target.moving()
                || !processor.hasRecentAttack(1_000)) {
            return;
        }

        float yawDelta = AimRotationMath.yawDistance(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw());
        float pitchDelta = rotationUpdate.getDeltaYRotABS();

        if (yawDelta > 1 && (target.yawError() == 0 || target.closestYawError() == 0)) {
            float error = target.yawError() == 0 ? target.yawError() : target.closestYawError();
            flag(V.write(verbose()).str("yaw").f32(error).f32(yawDelta));
        }
        if (pitchDelta > 1 && target.pitchError() == 0) {
            flag(V.write(verbose()).str("pitch").f32(target.pitchError()).f32(pitchDelta));
        }
    }

}
