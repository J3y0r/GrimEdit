package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

/*
 * Portions adapted from Intave's RotationModuloResetHeuristic with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/heuristics/combatpatterns/rotation/RotationModuloResetHeuristic.java
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
@CheckData(name = "AimRotationModuloReset", stableKey = "grim.aim.rotation_modulo_reset",
        description = "Reset rotation before returning to an attacked target", experimental = true, setback = -1)
public final class AimRotationModuloReset extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("from={f32} to={f32}");

    private boolean awaitingTargetLook;

    public AimRotationModuloReset(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !processor.isPastTeleport(100) || !processor.hasRecentAttack(1_000)
                || processor.getLastAttackReach() <= 1 || processor.hasRecentlySwitchedTarget(5_000)) {
            awaitingTargetLook = false;
            return;
        }

        if (awaitingTargetLook) {
            if (target.lookingAtTarget() && rotationUpdate.getFrom().yaw() != 0) {
                flag(V.write(verbose()).f32(rotationUpdate.getFrom().yaw()).f32(rotationUpdate.getTo().yaw()));
            }
            awaitingTargetLook = false;
            return;
        }

        awaitingTargetLook = AimRotationMath.isModuloReset(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw())
                && target.lookingAtTarget();
    }
}
