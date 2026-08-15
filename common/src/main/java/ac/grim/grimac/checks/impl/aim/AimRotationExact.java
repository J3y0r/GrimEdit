package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

@CheckData(name = "AimRotationExact", stableKey = "grim.aim.rotation_exact",
        description = "Repeatedly aligned exactly with a moving target", experimental = true, setback = -1)
public final class AimRotationExact extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("axis={str} error={f32} delta={f32} samples={uint}");

    private int exactYaw;
    private int exactPitch;

    public AimRotationExact(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !target.moving() || !processor.hasRecentAttack(900)) {
            exactYaw = Math.max(0, exactYaw - 1);
            exactPitch = Math.max(0, exactPitch - 1);
            return;
        }

        float yawDelta = rotationUpdate.getDeltaXRotABS();
        float pitchDelta = rotationUpdate.getDeltaYRotABS();
        exactYaw = AimRotationMath.updateExactSamples(exactYaw, yawDelta, target.yawError());
        exactPitch = AimRotationMath.updateExactSamples(exactPitch, pitchDelta, target.pitchError());

        if (exactYaw >= 3) {
            flag(V.write(verbose()).str("yaw").f32(target.yawError()).f32(yawDelta).uint(exactYaw));
            exactYaw = 1;
        }
        if (exactPitch >= 3) {
            flag(V.write(verbose()).str("pitch").f32(target.pitchError()).f32(pitchDelta).uint(exactPitch));
            exactPitch = 1;
        }
    }

}
