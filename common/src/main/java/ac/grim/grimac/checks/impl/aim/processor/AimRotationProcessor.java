package ac.grim.grimac.checks.impl.aim.processor;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.aim.AimRotationMath;
import ac.grim.grimac.checks.type.BlockPlaceListener;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.Pair;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.nmsutil.Ray;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;

public final class AimRotationProcessor extends Check implements PacketReceiveListener, RotationListener, BlockPlaceListener {
    private static final long TARGET_TIMEOUT_MILLIS = 1_000;
    private static final double TARGET_MOVEMENT_THRESHOLD = 0.04;

    private int targetId = -1;
    private long lastAttack;
    private long lastSwing;
    private long lastBlockPlace;
    private int rotationPackets;
    private int rotationsSinceTeleport;
    private boolean hasPreviousTargetCenter;
    private double previousTargetX;
    private double previousTargetY;
    private double previousTargetZ;
    private boolean previousLookingAtTarget;
    private TargetData target;

    public AimRotationProcessor(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (player.packetStateData.lastPacketWasTeleport || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
            resetCombatState();
            return;
        }

        if (event.getPacketType() == PacketType.Play.Client.ANIMATION) {
            lastSwing = System.currentTimeMillis();
            return;
        }

        if (event.getPacketType() == PacketType.Play.Client.ATTACK) {
            recordAttack(new WrapperPlayClientAttack(event).getEntityId());
            return;
        }

        if (event.getPacketType() == PacketType.Play.Client.INTERACT_ENTITY) {
            WrapperPlayClientInteractEntity interaction = new WrapperPlayClientInteractEntity(event);
            if (interaction.getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                recordAttack(interaction.getEntityId());
            }
        }
    }

    @Override
    public void onBlockPlace(BlockPlace place) {
        lastBlockPlace = System.currentTimeMillis();
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        if (isExempt()) {
            resetCombatState();
            return;
        }

        rotationPackets++;
        rotationsSinceTeleport++;

        PacketEntity entity = player.compensatedEntities.entityMap.get(targetId);
        if (entity == null || entity.isDead || !hasRecentAttack(TARGET_TIMEOUT_MILLIS)) {
            target = null;
            return;
        }

        SimpleCollisionBox box = entity.getPossibleCollisionBoxes();
        double centerX = (box.minX + box.maxX) * 0.5;
        double centerY = (box.minY + box.maxY) * 0.5;
        double centerZ = (box.minZ + box.maxZ) * 0.5;
        boolean moving = hasPreviousTargetCenter && Math.sqrt(
                (centerX - previousTargetX) * (centerX - previousTargetX)
                        + (centerY - previousTargetY) * (centerY - previousTargetY)
                        + (centerZ - previousTargetZ) * (centerZ - previousTargetZ)
        ) > TARGET_MOVEMENT_THRESHOLD;

        TargetAngles angles = findNearestTargetAngles(box);
        boolean lookingAtTarget = isLookingAtTarget(box);
        target = new TargetData(targetId, angles.yawError(), angles.pitchError(), moving, lookingAtTarget,
                previousLookingAtTarget != lookingAtTarget);

        previousTargetX = centerX;
        previousTargetY = centerY;
        previousTargetZ = centerZ;
        hasPreviousTargetCenter = true;
        previousLookingAtTarget = lookingAtTarget;
    }

    public TargetData getTarget() {
        return target;
    }

    public boolean hasRecentAttack(long millis) {
        return System.currentTimeMillis() - lastAttack <= millis;
    }

    public boolean hasRecentSwing(long millis) {
        return System.currentTimeMillis() - lastSwing <= millis;
    }

    public boolean hasRecentBlockPlace(long millis) {
        return System.currentTimeMillis() - lastBlockPlace <= millis;
    }

    public boolean isReady() {
        return rotationPackets > 12 && rotationsSinceTeleport > 8;
    }

    private void recordAttack(int entityId) {
        PacketEntity entity = player.compensatedEntities.entityMap.get(entityId);
        if (entity == null || entity.isDead) {
            return;
        }

        if (targetId != entityId) {
            hasPreviousTargetCenter = false;
            previousLookingAtTarget = false;
        }

        targetId = entityId;
        lastAttack = System.currentTimeMillis();
    }

    private boolean isExempt() {
        return player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate
                || player.inVehicle()
                || player.isFlying
                || player.isGliding
                || !player.cameraEntity.isSelf();
    }

    private void resetCombatState() {
        rotationsSinceTeleport = 0;
        targetId = -1;
        lastAttack = 0;
        hasPreviousTargetCenter = false;
        previousLookingAtTarget = false;
        target = null;
    }

    private TargetAngles findNearestTargetAngles(SimpleCollisionBox box) {
        double bestDistance = Double.MAX_VALUE;
        TargetAngles best = new TargetAngles(Float.MAX_VALUE, Float.MAX_VALUE);

        for (double eyeHeight : player.getPossibleEyeHeights()) {
            double eyeX = player.x;
            double eyeY = player.y + eyeHeight;
            double eyeZ = player.z;
            double targetX = AimRotationMath.clamp(eyeX, box.minX, box.maxX);
            double targetY = AimRotationMath.clamp(eyeY, box.minY, box.maxY);
            double targetZ = AimRotationMath.clamp(eyeZ, box.minZ, box.maxZ);
            double x = targetX - eyeX;
            double y = targetY - eyeY;
            double z = targetZ - eyeZ;
            double distance = x * x + y * y + z * z;

            if (distance < bestDistance && distance > 1.0E-7) {
                float yaw = AimRotationMath.yawTo(x, z);
                float pitch = AimRotationMath.pitchTo(x, y, z);
                best = new TargetAngles(AimRotationMath.yawDistance(player.yaw, yaw), Math.abs(player.pitch - pitch));
                bestDistance = distance;
            }
        }

        return best;
    }

    private boolean isLookingAtTarget(SimpleCollisionBox box) {
        double range = player.compensatedEntities.self.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE) + 3;
        for (double eyeHeight : player.getPossibleEyeHeights()) {
            Vector3d eye = new Vector3d(player.x, player.y + eyeHeight, player.z);
            Ray ray = new Ray(player, eye.getX(), eye.getY(), eye.getZ(), player.yaw, player.pitch);
            Pair<Vector3d, BlockFace> intercept = ReachUtils.calculateIntercept(box, eye, ray.getPointAtDistance(range));
            if (intercept.first() != null) {
                return true;
            }
        }

        return false;
    }

    public record TargetData(int entityId, float yawError, float pitchError, boolean moving,
                             boolean lookingAtTarget, boolean lookChanged) {}

    private record TargetAngles(float yawError, float pitchError) {}
}
