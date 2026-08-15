package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.math.GrimMath;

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
        if (processor.getTarget() == null || !processor.hasRecentAttack(250)) {
            inconsistencyBalance = Math.max(0, inconsistencyBalance - 2);
            return;
        }

        double gcd = rotationUpdate.getProcessor().divisorY;
        if (gcd <= GrimMath.MINIMUM_DIVISOR || rotationUpdate.getDeltaYRotABS() <= 0) {
            return;
        }

        if (previousGcd > 0) {
            double difference = Math.abs(gcd - previousGcd);
            if (difference > 0.0015 && rotationUpdate.getDeltaYRotABS() > 1.2F) {
                inconsistencyBalance += rotationUpdate.getDeltaYRotABS() > 4 ? 5 : 2;
                if (inconsistencyBalance >= 90) {
                    flag(V.write(verbose()).f64(gcd).f64(difference).uint(inconsistencyBalance));
                    inconsistencyBalance = 45;
                }
            } else {
                inconsistencyBalance = Math.max(0, inconsistencyBalance - 1);
            }
        }

        previousGcd = gcd;
    }
}
