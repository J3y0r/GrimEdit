package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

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
        if (target == null || !processor.hasRecentAttack(900)) {
            awaitingTargetLook = false;
            return;
        }

        if (awaitingTargetLook) {
            if (target.lookingAtTarget()) {
                flag(V.write(verbose()).f32(rotationUpdate.getFrom().yaw()).f32(rotationUpdate.getTo().yaw()));
            }
            awaitingTargetLook = false;
            return;
        }

        awaitingTargetLook = AimRotationMath.isModuloReset(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw())
                && !target.lookingAtTarget();
    }
}
