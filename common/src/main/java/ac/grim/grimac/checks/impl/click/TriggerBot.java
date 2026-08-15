package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityArmorStand;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import ac.grim.grimac.utils.nmsutil.WorldRayTrace;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying.isFlying;

@CheckData(name = "TriggerBot", configName = "TriggerBot", alternativeName = "Autoclicker",
        stableKey = "grim.click.triggerbot", experimental = false, setback = -1,
        description = "Attacked immediately after acquiring an entity")
public final class TriggerBot extends Check implements PacketReceiveListener {
    private static final Verbose V = Verbose.of("target={sint} delay={ulong} quick-ratio={f64} instant={uint} samples={uint}");

    private static final int DEFAULT_ACQUISITION_WINDOW_MS = 150;
    private static final int DEFAULT_SAMPLE_WINDOW = 24;
    private static final double DEFAULT_FLAG_RATIO = 0.65;
    private static final int MIN_ACQUISITION_WINDOW_MS = 75;
    private static final int MAX_ACQUISITION_WINDOW_MS = 300;
    private static final int MIN_SAMPLE_WINDOW = 12;
    private static final int MAX_SAMPLE_WINDOW = 64;
    private static final double MIN_FLAG_RATIO = 0.50;
    private static final double MAX_FLAG_RATIO = 0.95;
    private static final double EPSILON = 1.0E-7;

    private final TriggerBotState state;
    private PacketEntity observedSelf;
    private String observedWorld;
    private int acquisitionWindowMs;
    private int sampleWindow;
    private double flagRatio;

    public TriggerBot(final GrimPlayer player) {
        super(player);
        state = new TriggerBotState(acquisitionWindowMs, sampleWindow, flagRatio);
        observedSelf = player.compensatedEntities.self;
        observedWorld = player.worldName;
    }

    @Override
    public void onReload(final ConfigManager config) {
        acquisitionWindowMs = GrimMath.clamp(config.getIntElse("TriggerBot.acquisition-window-ms", DEFAULT_ACQUISITION_WINDOW_MS),
                MIN_ACQUISITION_WINDOW_MS, MAX_ACQUISITION_WINDOW_MS);
        sampleWindow = GrimMath.clamp(config.getIntElse("TriggerBot.sample-window", DEFAULT_SAMPLE_WINDOW),
                MIN_SAMPLE_WINDOW, MAX_SAMPLE_WINDOW);
        flagRatio = GrimMath.clamp(config.getDoubleElse("TriggerBot.flag-ratio", DEFAULT_FLAG_RATIO),
                MIN_FLAG_RATIO, MAX_FLAG_RATIO);
        if (state != null) {
            state.configure(acquisitionWindowMs, sampleWindow, flagRatio);
        }
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        observeLifecycle();

        if (event.isCancelled() || isUnreliableContext() || hasInvalidCurrentTarget()) {
            state.discardAcquisition();
            return;
        }

        final PacketTypeCommon packetType = event.getPacketType();
        final long now = System.nanoTime();

        if (isAttackPacket(packetType)) {
            handleAttack(event, now);
            return;
        }

        if (!isSamplePacket(packetType)) {
            return;
        }

        Target target = findTarget();
        handleCompletion(state.sample(target == null ? null : target.id, now), now);
    }

    private void observeLifecycle() {
        PacketEntity self = player.compensatedEntities.self;
        if (observedSelf != null && observedSelf != self
                || !Objects.equals(observedWorld, player.worldName)) {
            state.reset();
        }
        observedSelf = self;
        observedWorld = player.worldName;
    }

    private boolean isUnreliableContext() {
        if (player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate
                || player.inVehicle()
                || player.isFlying
                || player.isGliding
                || !player.cameraEntity.isSelf()
                || player.gamemode == GameMode.CREATIVE
                || player.gamemode == GameMode.SPECTATOR
                || player.compensatedEntities.self.isDead
                || player.compensatedEntities.self.transitionalPose != null
                || player.canSkipTicks() && !player.isTickingReliablyFor(3)) {
            return true;
        }
        return false;
    }

    private boolean hasInvalidCurrentTarget() {
        Integer targetId = state.currentTargetId();
        if (targetId == null) return false;
        PacketEntity entity = player.compensatedEntities.entityMap.get(targetId.intValue());
        return !isValidTarget(targetId.intValue(), entity);
    }

    private static boolean isSamplePacket(PacketTypeCommon packetType) {
        return isFlying(packetType) || packetType == PacketType.Play.Client.CLIENT_TICK_END;
    }

    private static boolean isAttackPacket(PacketTypeCommon packetType) {
        return packetType == PacketType.Play.Client.ATTACK || packetType == PacketType.Play.Client.INTERACT_ENTITY;
    }

    private void handleAttack(PacketReceiveEvent event, long now) {
        final int entityId;
        if (event.getPacketType() == PacketType.Play.Client.ATTACK) {
            entityId = new WrapperPlayClientAttack(event).getEntityId();
        } else {
            WrapperPlayClientInteractEntity packet = new WrapperPlayClientInteractEntity(event);
            if (packet.getAction() != WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                return;
            }
            entityId = packet.getEntityId();
        }

        if (!isValidTarget(entityId)) return;
        handleCompletion(state.attack(entityId, now), now);
    }

    private Target findTarget() {
        double range = player.compensatedEntities.self.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        if (player.canSkipTicks()) {
            range += player.getMovementThreshold();
        }

        List<EyeRay> rays = new ArrayList<>();
        for (double eyeHeight : player.getPossibleEyeHeights()) {
            Vector3d origin = new Vector3d(player.x, player.y + eyeHeight, player.z);
            var look = ReachUtils.getLook(player, player.yaw, player.pitch);
            Vector3d end = origin.add(look.getX() * range, look.getY() * range, look.getZ() * range);
            rays.add(new EyeRay(origin, end, WorldRayTrace.getNearestBlockHitDistance(player, origin, end)));
        }

        Target best = null;
        for (Int2ObjectMap.Entry<PacketEntity> entry : player.compensatedEntities.entityMap.int2ObjectEntrySet()) {
            int entityId = entry.getIntKey();
            PacketEntity entity = entry.getValue();
            if (!isValidTarget(entityId, entity)) continue;

            SimpleCollisionBox box = entity.getPossibleCollisionBoxes();
            if (ReachUtils.getMinReachToBox(player, box) > range + EPSILON) continue;

            double nearest = Double.MAX_VALUE;
            for (EyeRay ray : rays) {
                double distance;
                if (ReachUtils.isVecInside(box, ray.origin)) {
                    distance = 0;
                } else {
                    Vector3d intercept = ReachUtils.calculateIntercept(box, ray.origin, ray.end).first();
                    if (intercept == null) continue;
                    distance = ray.origin.distance(intercept);
                }

                if (ray.blockDistance <= distance + EPSILON) continue;
                nearest = Math.min(nearest, distance);
            }

            if (nearest == Double.MAX_VALUE) continue;
            if (best == null || nearest < best.distance - EPSILON
                    || Math.abs(nearest - best.distance) <= EPSILON && entityId < best.id) {
                best = new Target(entityId, nearest);
            }
        }
        return best;
    }

    private boolean isValidTarget(int entityId) {
        return isValidTarget(entityId, player.compensatedEntities.entityMap.get(entityId));
    }

    private boolean isValidTarget(int entityId, PacketEntity entity) {
        return entity != null
                && entityId != player.entityID
                && entity != player.compensatedEntities.self
                && entity.isLivingEntity
                && !entity.isDead
                && entity.canHit()
                && !(entity instanceof PacketEntityArmorStand armorStand && armorStand.isMarker)
                && entity.riding == null
                && entity.passengers.isEmpty()
                && entity.transitionalPose == null;
    }

    private void handleCompletion(TriggerBotState.Completion completion, long now) {
        if (completion == null) return;
        if (!completion.quick()) {
            reward();
        }

        TriggerBotState.FlagSnapshot snapshot = state.flagSnapshot(now);
        if (snapshot == null) return;

        long delayMillis = TimeUnit.NANOSECONDS.toMillis(completion.delayNanos());
        if (flag(V.write(verbose()).sint(completion.targetId()).ulong(delayMillis)
                .f64(snapshot.quickRatio()).uint(snapshot.instantSamples()).uint(snapshot.samples()))) {
            state.recordFlag(now);
        }
    }

    private record Target(int id, double distance) {}

    private record EyeRay(Vector3d origin, Vector3d end, double blockDistance) {}
}
