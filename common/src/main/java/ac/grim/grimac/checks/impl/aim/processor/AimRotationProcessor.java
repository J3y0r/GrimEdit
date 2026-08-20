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
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.nmsutil.Ray;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import ac.grim.grimac.utils.nmsutil.WorldRayTrace;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;

import java.util.ArrayDeque;
import java.util.Deque;

/*
 * Portions of the target-angle and visibility model are adapted from Intave's rotation heuristics
 * with written permission from Intave. Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
public final class AimRotationProcessor extends Check implements PacketReceiveListener, RotationListener, BlockPlaceListener {
    private static final long TARGET_TIMEOUT_MILLIS = 1_000;
    private static final double TARGET_MOVEMENT_THRESHOLD = 0.05;
    private static final double BLOCK_OCCLUSION_EPSILON = 1.0E-7;
    private static final int MAX_COMBAT_ATTACK_SNAPSHOTS = 8;

    private int targetId = -1;
    private long lastAttack;
    private long lastSwing;
    private long lastBlockPlace;
    private int rotationPackets;
    private long rotationSequence;
    private long attackSequence;
    private AttackSnapshot lastAttackSnapshot;
    private final Deque<CombatAttackSnapshot> combatAttackSnapshots = new ArrayDeque<>();
    private int ticksSinceTeleport;
    private boolean hasPreviousTargetCenter;
    private double previousTargetX;
    private double previousTargetY;
    private double previousTargetZ;
    private boolean previousLookingAtTarget;
    private boolean hasPreviousLookingAtTarget;
    private long lastTargetSwitch;
    private double lastAttackReach;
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

        if (isTickPacket(event.getPacketType())) {
            ticksSinceTeleport++;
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
        rotationSequence++;

        if (isExempt()) {
            resetCombatState();
            return;
        }

        rotationPackets++;

        PacketEntity entity = player.compensatedEntities.entityMap.get(targetId);
        if (entity == null || entity.isDead || !hasRecentAttack(TARGET_TIMEOUT_MILLIS)) {
            clearTargetData();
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

        TargetAngles angles = findTargetAngles(box);
        boolean lookingAtTarget = isLookingAtTarget(box);
        double motionX = hasPreviousTargetCenter ? centerX - previousTargetX : 0;
        double motionZ = hasPreviousTargetCenter ? centerZ - previousTargetZ : 0;
        boolean lookChanged = hasPreviousLookingAtTarget && previousLookingAtTarget != lookingAtTarget;
        target = new TargetData(targetId, angles.yawError(), angles.closestYawError(), angles.pitchError(),
                angles.perfectYaw(), angles.closestPerfectYaw(), motionX, motionZ, moving, lookingAtTarget,
                lookChanged);

        previousTargetX = centerX;
        previousTargetY = centerY;
        previousTargetZ = centerZ;
        hasPreviousTargetCenter = true;
        previousLookingAtTarget = lookingAtTarget;
        hasPreviousLookingAtTarget = true;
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
        return rotationPackets > 10 && ticksSinceTeleport > 7;
    }

    public boolean isPastTeleport(int ticks) {
        return ticksSinceTeleport > ticks;
    }

    public double getLastAttackReach() {
        return lastAttackReach;
    }

    public long getRotationSequence() {
        return rotationSequence;
    }

    public AttackSnapshot getLastAttackSnapshot() {
        return lastAttackSnapshot;
    }

    public CombatAttackSnapshot pollCombatAttackSnapshot() {
        return combatAttackSnapshots.pollFirst();
    }

    public boolean hasRecentlySwitchedTarget(long millis) {
        return lastTargetSwitch != 0 && System.currentTimeMillis() - lastTargetSwitch <= millis;
    }

    private void recordAttack(int entityId) {
        long now = System.currentTimeMillis();
        PacketEntity entity = player.compensatedEntities.entityMap.get(entityId);
        if (entity == null || entity.isDead) {
            return;
        }

        boolean targetSwitched = targetId != -1 && targetId != entityId;
        if (targetId != entityId) {
            if (targetSwitched) {
                lastTargetSwitch = now;
            }
            hasPreviousTargetCenter = false;
            previousLookingAtTarget = false;
            hasPreviousLookingAtTarget = false;
        }

        targetId = entityId;
        lastAttack = now;
        SimpleCollisionBox targetBox = entity.getPossibleCollisionBoxes();
        lastAttackReach = ReachUtils.getMinReachToBox(player, targetBox);
        lastAttackSnapshot = new AttackSnapshot(++attackSequence, entityId, targetSwitched,
                rotationSequence, lastAttackReach);
        combatAttackSnapshots.addLast(new CombatAttackSnapshot(lastAttackSnapshot.id(), entityId, targetSwitched,
                rotationSequence, lastAttackReach, targetBox, player.getPossibleEyeHeights()));
        while (combatAttackSnapshots.size() > MAX_COMBAT_ATTACK_SNAPSHOTS) {
            combatAttackSnapshots.removeFirst();
        }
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
        ticksSinceTeleport = 0;
        targetId = -1;
        lastAttack = 0;
        lastAttackReach = 0;
        lastAttackSnapshot = null;
        combatAttackSnapshots.clear();
        hasPreviousTargetCenter = false;
        previousLookingAtTarget = false;
        hasPreviousLookingAtTarget = false;
        lastTargetSwitch = 0;
        target = null;
    }

    private void clearTargetData() {
        target = null;
        hasPreviousTargetCenter = false;
        previousLookingAtTarget = false;
        hasPreviousLookingAtTarget = false;
    }

    private TargetAngles findTargetAngles(SimpleCollisionBox box) {
        double bestDistance = Double.MAX_VALUE;
        TargetAngles best = new TargetAngles(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE,
                Float.MAX_VALUE, Float.MAX_VALUE);

        double centerX = (box.minX + box.maxX) * 0.5;
        double centerY = (box.minY + box.maxY) * 0.5;
        double centerZ = (box.minZ + box.maxZ) * 0.5;

        for (double eyeHeight : player.getPossibleEyeHeights()) {
            double eyeX = player.x;
            double eyeY = player.y + eyeHeight;
            double eyeZ = player.z;
            double centerDeltaX = centerX - eyeX;
            double centerDeltaY = centerY - eyeY;
            double centerDeltaZ = centerZ - eyeZ;
            double centerDistance = centerDeltaX * centerDeltaX + centerDeltaY * centerDeltaY + centerDeltaZ * centerDeltaZ;

            double closestX = AimRotationMath.clamp(eyeX, box.minX, box.maxX);
            double closestZ = AimRotationMath.clamp(eyeZ, box.minZ, box.maxZ);
            double closestDeltaX = closestX - eyeX;
            double closestDeltaZ = closestZ - eyeZ;

            if (centerDistance < bestDistance) {
                float perfectYaw = AimRotationMath.yawTo(centerDeltaX, centerDeltaZ);
                float closestPerfectYaw = AimRotationMath.yawTo(closestDeltaX, closestDeltaZ);
                float pitch = AimRotationMath.pitchTo(centerDeltaX, centerDeltaY, centerDeltaZ);
                best = new TargetAngles(AimRotationMath.yawDistance(player.yaw, perfectYaw),
                        AimRotationMath.yawDistance(player.yaw, closestPerfectYaw), Math.abs(player.pitch - pitch),
                        perfectYaw, closestPerfectYaw);
                bestDistance = centerDistance;
            }
        }

        return best;
    }

    private boolean isLookingAtTarget(SimpleCollisionBox box) {
        double range = player.compensatedEntities.self.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE) + 3;
        for (double eyeHeight : player.getPossibleEyeHeights()) {
            Vector3d eye = new Vector3d(player.x, player.y + eyeHeight, player.z);
            Ray ray = new Ray(player, eye.getX(), eye.getY(), eye.getZ(), player.yaw, player.pitch);
            Vector3d end = ray.getPointAtDistance(range);
            double targetDistance;
            if (ReachUtils.isVecInside(box, eye)) {
                targetDistance = 0;
            } else {
                Vector3d intercept = ReachUtils.calculateIntercept(box, eye, end).first();
                if (intercept == null) continue;
                targetDistance = eye.distance(intercept);
            }

            double blockDistance = WorldRayTrace.getNearestBlockHitDistance(player, eye, end);
            if (blockDistance > targetDistance + BLOCK_OCCLUSION_EPSILON) {
                return true;
            }
        }

        return false;
    }

    public record TargetData(int entityId, float yawError, float closestYawError, float pitchError,
                             float perfectYaw, float closestPerfectYaw, double motionX, double motionZ,
                             boolean moving, boolean lookingAtTarget, boolean lookChanged) {}

    public record AttackSnapshot(long id, int entityId, boolean targetSwitched,
                                 long rotationSequence, double reach) {}

    public record CombatAttackSnapshot(long id, int entityId, boolean targetSwitched,
                                       long rotationSequence, double reach, SimpleCollisionBox targetBox,
                                       double[] eyeHeights) {
        public CombatAttackSnapshot {
            targetBox = targetBox.copy();
            eyeHeights = eyeHeights.clone();
        }

        @Override
        public SimpleCollisionBox targetBox() {
            return targetBox.copy();
        }

        @Override
        public double[] eyeHeights() {
            return eyeHeights.clone();
        }
    }

    private record TargetAngles(float yawError, float closestYawError, float pitchError,
                                float perfectYaw, float closestPerfectYaw) {}
}
