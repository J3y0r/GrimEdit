package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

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
                && (processor.hasRecentAttack(200) || processor.hasRecentSwing(200))) {
            double increase = 4 + Math.min(8, lastYawMotion / 35);
            AimRotationProcessor.TargetData target = processor.getTarget();
            if (target != null && target.lookChanged()) {
                increase += 5;
            }
            if (processor.hasRecentBlockPlace(150)) {
                increase += 2;
            }

            confidence += increase;
            if (confidence >= 24) {
                flag(V.write(verbose()).f32((float) previousYawMotion).f32((float) lastYawMotion)
                        .f32((float) yawMotion).f64(confidence));
                confidence = 10;
            }
        } else {
            confidence = Math.max(0, confidence - 0.3);
        }

        previousYawMotion = lastYawMotion;
        lastYawMotion = yawMotion;
    }
}
