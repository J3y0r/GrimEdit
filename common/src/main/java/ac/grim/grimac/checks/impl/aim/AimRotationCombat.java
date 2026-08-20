package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.math.Location;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

@CheckData(name = "AimRotationCombat", stableKey = "grim.aim.rotation_combat",
        description = "Performed unnatural combat rotations", experimental = true, setback = -1)
public final class AimRotationCombat extends Check implements PacketReceiveListener, RotationListener {
    private static final Verbose V = Verbose.of(
            "feature={str} score={f64} yaw={f32} pitch={f32} error={f32} samples={uint}");
    private static final int MAX_SAMPLES = 16;
    private static final double FLAG_BALANCE = 8;

    private final Deque<RawRotationSample> samples = new ArrayDeque<>();
    private double combatBalance;

    public AimRotationCombat(GrimPlayer player) {
        super(player);
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        AimRotationProcessor processor = player.checkManager.getCheck(AimRotationProcessor.class);

        if (isExempt(processor)) {
            samples.clear();
            combatBalance = Math.max(0, combatBalance - 0.05);
            return;
        }

        float yawSpeed = AimRotationMath.yawDistance(rotationUpdate.getFrom().yaw(), rotationUpdate.getTo().yaw());
        float pitchSpeed = rotationUpdate.getDeltaYRotABS();
        samples.addLast(new RawRotationSample(processor.getRotationSequence(), rotationUpdate.getTo().yaw(),
                rotationUpdate.getTo().pitch(), Location.normalizeYaw(rotationUpdate.getDeltaXRot()),
                yawSpeed, pitchSpeed,
                player.packetStateData.lastClaimedPosition.getX(),
                player.packetStateData.lastClaimedPosition.getY(),
                player.packetStateData.lastClaimedPosition.getZ()));
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.ATTACK
                && (event.getPacketType() != PacketType.Play.Client.INTERACT_ENTITY
                || new WrapperPlayClientInteractEntity(event).getAction()
                != WrapperPlayClientInteractEntity.InteractAction.ATTACK)) {
            return;
        }

        analyzeAttacks(player.checkManager.getCheck(AimRotationProcessor.class));
    }

    private void analyzeAttacks(AimRotationProcessor processor) {
        AimRotationProcessor.CombatAttackSnapshot attack;
        while ((attack = processor.pollCombatAttackSnapshot()) != null) {
            if (isExempt(processor) || attack.reach() <= 1
                    || processor.getRotationSequence() - attack.rotationSequence() > 1) {
                combatBalance = Math.max(0, combatBalance - 0.1);
                continue;
            }

            AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(
                    toTargetSamples(attack), attack);
            if (score.total() < 3) {
                combatBalance = Math.max(0, combatBalance - 0.1);
                continue;
            }

            combatBalance += score.total();
            if (combatBalance >= FLAG_BALANCE) {
                flag(V.write(verbose()).str(score.feature()).f64(score.total()).f32(score.yawSpeed())
                        .f32(score.pitchSpeed()).f32(score.error()).uint(score.samples()));
                combatBalance -= 4;
            }
        }
    }

    private List<AimRotationCombatModel.RotationSample> toTargetSamples(
            AimRotationProcessor.CombatAttackSnapshot attack) {
        SimpleCollisionBox box = attack.targetBox();
        double centerX = (box.minX + box.maxX) * 0.5;
        double centerY = (box.minY + box.maxY) * 0.5;
        double centerZ = (box.minZ + box.maxZ) * 0.5;
        double[] eyeHeights = attack.eyeHeights();
        List<AimRotationCombatModel.RotationSample> targetSamples = new ArrayList<>(samples.size());

        for (RawRotationSample sample : samples) {
            double centerDeltaX = centerX - sample.x();
            double centerDeltaZ = centerZ - sample.z();
            float centerYawError = AimRotationMath.yawDistance(sample.yaw(),
                    AimRotationMath.yawTo(centerDeltaX, centerDeltaZ));

            double closestX = AimRotationMath.clamp(sample.x(), box.minX, box.maxX);
            double closestZ = AimRotationMath.clamp(sample.z(), box.minZ, box.maxZ);
            float closestYawError = AimRotationMath.yawDistance(sample.yaw(),
                    AimRotationMath.yawTo(closestX - sample.x(), closestZ - sample.z()));

            float pitchError = Float.MAX_VALUE;
            for (double eyeHeight : eyeHeights) {
                float targetPitch = AimRotationMath.pitchTo(centerDeltaX,
                        centerY - (sample.y() + eyeHeight), centerDeltaZ);
                pitchError = Math.min(pitchError, Math.abs(sample.pitch() - targetPitch));
            }

            targetSamples.add(new AimRotationCombatModel.RotationSample(sample.sequence(), sample.yawDelta(),
                    sample.yawSpeed(), sample.pitchSpeed(), centerYawError, closestYawError, pitchError,
                    attack.entityId()));
        }
        return targetSamples;
    }

    private boolean isExempt(AimRotationProcessor processor) {
        return !processor.isPastTeleport(10)
                || player.inVehicle()
                || player.isFlying
                || player.isGliding
                || !player.cameraEntity.isSelf()
                || player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate;
    }

    private record RawRotationSample(long sequence, float yaw, float pitch, float yawDelta, float yawSpeed,
                                     float pitchSpeed, double x, double y, double z) {}

}
