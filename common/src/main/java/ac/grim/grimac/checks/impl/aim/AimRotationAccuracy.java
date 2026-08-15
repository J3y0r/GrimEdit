package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;

@CheckData(name = "AimRotationAccuracy", stableKey = "grim.aim.rotation_accuracy",
        description = "Maintained unusually precise aim at a moving target", experimental = true, setback = -1)
public final class AimRotationAccuracy extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("yawError={f32} yawDelta={f32} balance={f64}");

    private double followBalance;
    private double accuracyBalance;
    private int longTermAccuracy;

    public AimRotationAccuracy(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !target.moving() || !processor.hasRecentAttack(900)) {
            decayBalances();
            return;
        }

        float yawDelta = rotationUpdate.getDeltaXRotABS();
        if (yawDelta < 2.5F) {
            decayBalances();
            return;
        }

        double yawError = target.yawError();
        double followIncrease = Math.max(-1.25, Math.min(2.25, (1.5 - yawError) * Math.min(4, yawDelta)));
        followBalance = Math.max(0, followBalance + followIncrease);
        accuracyBalance = Math.max(0, accuracyBalance + 1.6 - yawError / 0.9);

        if (followBalance > 20) {
            flag(V.write(verbose()).f32((float) yawError).f32(yawDelta).f64(followBalance));
            followBalance = 12;
        }

        if (accuracyBalance > 14) {
            flag(V.write(verbose()).f32((float) yawError).f32(yawDelta).f64(accuracyBalance));
            accuracyBalance = 8;
        }

        if (yawError < 3.25) {
            if (++longTermAccuracy > 55) {
                flag(V.write(verbose()).f32((float) yawError).f32(yawDelta).f64(longTermAccuracy));
                longTermAccuracy = 25;
            }
        } else {
            longTermAccuracy = 0;
        }
    }

    private void decayBalances() {
        followBalance = Math.max(0, followBalance - 0.4);
        accuracyBalance = Math.max(0, accuracyBalance - 0.25);
        longTermAccuracy = Math.max(0, longTermAccuracy - 2);
        reward();
    }
}
