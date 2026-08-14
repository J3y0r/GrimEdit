package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.math.Location;

@CheckData(name = "AimStep", stableKey = "grim.aim.step", description = "Sent step-like aim movements")
public class AimStep extends Check implements RotationListener {
    private static final Verbose V = Verbose.of("yaw={f32} pitch={f32}");
    private static final float NO_MOVE_DELTA_THRESHOLD = 0.00001F;
    private static final float STEP_MOVE_DELTA_THRESHOLD = 1.0F;
    private static final int FAILS_TO_FLAG = 8;

    private int fails;

    public AimStep(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(final RotationUpdate rotationUpdate) {
        if (player.inVehicle() || player.isFlying || player.isGliding) return;

        final float yawDelta = Math.abs(Location.normalizeYaw(rotationUpdate.getDeltaXRot()));
        final float pitchDelta = rotationUpdate.getDeltaYRotABS();

        if (pitchDelta < NO_MOVE_DELTA_THRESHOLD && Math.abs(rotationUpdate.getTo().pitch()) == 90.0F) return;

        if (isAimStep(yawDelta, pitchDelta) || isAimStep(pitchDelta, yawDelta)) {
            if (++fails >= FAILS_TO_FLAG) {
                flag(V.write(verbose()).f32(yawDelta).f32(pitchDelta));
            }
        } else {
            fails = Math.max(0, fails - 1);
        }
    }

    private static boolean isAimStep(float deltaOne, float deltaTwo) {
        return deltaOne < NO_MOVE_DELTA_THRESHOLD && deltaTwo > STEP_MOVE_DELTA_THRESHOLD;
    }
}
