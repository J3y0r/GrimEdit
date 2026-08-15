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

@CheckData(name = "AimRotationStandardDeviation", stableKey = "grim.aim.rotation_standard_deviation",
        description = "Maintained unusually low aim deviation at a moving target", experimental = true, setback = -1)
public final class AimRotationStandardDeviation extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("axis={str} deviation={f64} samples={uint}");
    private static final int SAMPLE_COUNT = 9;

    private final Deque<Double> yawErrors = new ArrayDeque<>();
    private final Deque<Double> pitchErrors = new ArrayDeque<>();
    private int yawBalance;
    private int pitchBalance;

    public AimRotationStandardDeviation(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();
        if (target == null || !target.moving() || !processor.hasRecentAttack(750)) {
            clearSamples();
            return;
        }

        if (rotationUpdate.getDeltaXRotABS() > 2.4F) {
            addSample(yawErrors, (double) target.yawError());
        }
        if (rotationUpdate.getDeltaYRotABS() > 0.7F && rotationUpdate.getDeltaXRotABS() > 2.4F) {
            addSample(pitchErrors, (double) target.pitchError());
        }

        if (yawErrors.size() == SAMPLE_COUNT) {
            double deviation = AimRotationMath.standardDeviation(yawErrors);
            yawBalance = AimRotationMath.updateBalance(yawBalance, deviation < 0.9);
            if (yawBalance >= 3) {
                flag(V.write(verbose()).str("yaw").f64(deviation).uint(yawErrors.size()));
                yawBalance = 1;
            }
            yawErrors.clear();
        }

        if (pitchErrors.size() == SAMPLE_COUNT) {
            double deviation = AimRotationMath.standardDeviation(pitchErrors);
            pitchBalance = AimRotationMath.updateBalance(pitchBalance, deviation < 2.4);
            if (pitchBalance >= 4) {
                flag(V.write(verbose()).str("pitch").f64(deviation).uint(pitchErrors.size()));
                pitchBalance = 2;
            }
            pitchErrors.clear();
        }
    }

    private static void addSample(Deque<Double> samples, double value) {
        samples.addLast(value);
        if (samples.size() > SAMPLE_COUNT) {
            samples.removeFirst();
        }
    }

    private void clearSamples() {
        yawErrors.clear();
        pitchErrors.clear();
        yawBalance = Math.max(0, yawBalance - 1);
        pitchBalance = Math.max(0, pitchBalance - 1);
    }
}
