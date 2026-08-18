package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.math.Location;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;

@CheckData(name = "AimRotationCombat", stableKey = "grim.aim.rotation_combat",
        description = "Performed unnatural combat rotations", experimental = true, setback = -1)
public final class AimRotationCombat extends Check implements RotationListener {
    private static final Verbose V = Verbose.of(
            "feature={str} score={f64} yaw={f32} pitch={f32} error={f32} samples={uint}");
    private static final int MAX_SAMPLES = 12;
    private static final double FLAG_BALANCE = 8;

    private final Deque<AimRotationCombatModel.RotationSample> samples = new ArrayDeque<>();
    private long lastAnalyzedAttackId;
    private double combatBalance;

    public AimRotationCombat(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);
        AimRotationProcessor.TargetData target = processor.getTarget();

        if (isExempt(processor, target)) {
            samples.clear();
            combatBalance = Math.max(0, combatBalance - 0.05);
            return;
        }

        float yawSpeed = AimRotationMath.yawDistance(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw());
        float pitchSpeed = rotationUpdate.getDeltaYRotABS();
        samples.addLast(new AimRotationCombatModel.RotationSample(processor.getRotationSequence(),
                Location.normalizeYaw(rotationUpdate.getDeltaXRot()),
                yawSpeed, pitchSpeed, Math.min(target.yawError(), target.closestYawError()), target.pitchError(),
                target.moving(), target.lookingAtTarget(), target.entityId()));
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }

        AimRotationProcessor.AttackSnapshot attack = processor.getLastAttackSnapshot();
        if (attack == null || attack.id() <= lastAnalyzedAttackId) {
            combatBalance = Math.max(0, combatBalance - 0.05);
            return;
        }

        lastAnalyzedAttackId = attack.id();
        if (attack.reach() <= 1 || processor.getRotationSequence() - attack.rotationSequence() > 2) {
            combatBalance = Math.max(0, combatBalance - 0.1);
            return;
        }

        AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(
                new ArrayList<>(samples), attack);
        if (score.total() < 3) {
            combatBalance = Math.max(0, combatBalance - 0.1);
            return;
        }

        combatBalance += score.total();
        if (combatBalance >= FLAG_BALANCE) {
            flag(V.write(verbose()).str(score.feature()).f64(score.total()).f32(score.yawSpeed())
                    .f32(score.pitchSpeed()).f32(score.error()).uint(score.samples()));
            combatBalance -= 4;
        }
    }

    private boolean isExempt(AimRotationProcessor processor, AimRotationProcessor.TargetData target) {
        return target == null
                || !processor.isPastTeleport(10)
                || player.inVehicle()
                || player.isFlying
                || player.isGliding
                || !player.cameraEntity.isSelf()
                || player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate;
    }

}
