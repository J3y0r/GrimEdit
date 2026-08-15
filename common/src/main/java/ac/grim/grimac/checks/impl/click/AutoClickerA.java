package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.math.GrimMath;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Client.*;

/*
 * Algorithm adapted from Intave's ClickSpeedLimiter with written permission from Intave.
 * Source: https://github.com/intave/intave/blob/master/src/main/java/de/jpx3/intave/check/combat/ClickSpeedLimiter.java
 */
@CheckData(name = "AutoClickerA", alternativeName = "Autoclicker", configName = "AutoClickerA", stableKey = "grim.click.speed_limiter", description = "Attacked too quickly")
public final class AutoClickerA extends Check implements PacketReceiveListener {
    private static final Verbose V = Verbose.of("cps={uint}");

    private static final int DEFAULT_CPS = 20;

    private final ClickWindow clickWindow = new ClickWindow(System.currentTimeMillis());
    private int maxCPS;
    private long lastFlag;

    public AutoClickerA(final GrimPlayer player) {
        super(player);
    }

    @Override
    public void onReload(final ConfigManager config) {
        maxCPS = AutoClickerASettings.clampCps(config.getIntElse(getConfigName() + ".max-cps", DEFAULT_CPS));
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        final PacketTypeCommon packetType = event.getPacketType();
        final long now = System.currentTimeMillis();

        if (isEntityUsePacket(packetType)) {
            if (isAttackPacket(event, packetType)) {
                clickWindow.recordAttack(now, isLegacyClient());
            }

            if (AutoClickerASettings.isWithinBlockWindow(now, lastFlag) && shouldModifyPackets()) {
                event.setCancelled(true);
                player.onPacketCancel();
            }
            return;
        }

        if (!isTickPacket(packetType) || player.gamemode == GameMode.SPECTATOR) {
            return;
        }

        final MovementType movementType = movementType(packetType);
        if (movementType == null) {
            return;
        }

        final int cps = clickWindow.advance(now, isLegacyClient(), movementType);
        if (cps <= maxCPS) {
            return;
        }

        final int flags = clickWindow.accuratePositionPackets() > 20 ? 3 : 1;
        boolean flagged = false;
        for (int i = 0; i < flags; i++) {
            flagged |= flag(V.write(verbose()).uint(cps));
        }

        if (flagged && shouldModifyPackets()) {
            lastFlag = now;
        }
    }

    private boolean isLegacyClient() {
        return player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8);
    }

    private static boolean isEntityUsePacket(final PacketTypeCommon packetType) {
        return packetType == INTERACT_ENTITY || packetType == ATTACK;
    }

    private static boolean isAttackPacket(final PacketReceiveEvent event, final PacketTypeCommon packetType) {
        if (packetType == ATTACK) {
            return true;
        }

        return new WrapperPlayClientInteractEntity(event).getAction()
                == WrapperPlayClientInteractEntity.InteractAction.ATTACK;
    }

    private static MovementType movementType(final PacketTypeCommon packetType) {
        if (packetType == PLAYER_FLYING || packetType == CLIENT_TICK_END) {
            return MovementType.FLYING;
        }
        if (packetType == PLAYER_ROTATION) {
            return MovementType.LOOK;
        }
        if (packetType == PLAYER_POSITION) {
            return MovementType.POSITION;
        }
        if (packetType == PLAYER_POSITION_AND_ROTATION) {
            return MovementType.POSITION_LOOK;
        }
        return null;
    }

    enum MovementType {
        FLYING,
        LOOK,
        POSITION,
        POSITION_LOOK
    }

    static final class ClickWindow {
        private static final int WINDOW_SIZE = 20;
        private static final long TICK_MILLIS = 50L;

        private final List<Long> pendingAttacks = new ArrayList<>();
        private final int[] attackCounts = new int[WINDOW_SIZE];
        private int attackArrayIndex;
        private long lastTickTimestamp;
        private MovementType lastMovementType;
        private int accuratePositionPackets;

        ClickWindow(final long initialTimestamp) {
            lastTickTimestamp = initialTimestamp;
        }

        void recordAttack(final long timestamp, final boolean legacyClient) {
            if (legacyClient) {
                attackCounts[attackArrayIndex]++;
            } else {
                pendingAttacks.add(timestamp);
            }
        }

        int advance(final long now, final boolean legacyClient, final MovementType currentMovementType) {
            if (legacyClient) {
                accuratePositionPackets = WINDOW_SIZE;
            } else if (lastMovementType != null) {
                if (currentMovementType == MovementType.FLYING || currentMovementType == MovementType.LOOK
                        || lastMovementType == MovementType.FLYING || lastMovementType == MovementType.LOOK) {
                    accuratePositionPackets = 0;

                    final long elapsedTicks = Math.max(0L, (now - lastTickTimestamp) / TICK_MILLIS);
                    advanceIndex(elapsedTicks);
                    clearElapsedBuckets(elapsedTicks);

                    for (long timestamp : pendingAttacks) {
                        final long ageTicks = Math.max(0L, (now - timestamp) / TICK_MILLIS);
                        if (ageTicks < WINDOW_SIZE) {
                            attackCounts[indexForAge(ageTicks)]++;
                        }
                    }
                } else {
                    attackCounts[attackArrayIndex] = pendingAttacks.size();
                    accuratePositionPackets++;
                }
            }

            final int sum = sum();
            prepareNextTick(now, currentMovementType);
            return sum;
        }

        int accuratePositionPackets() {
            return accuratePositionPackets;
        }

        int sum() {
            int sum = 0;
            for (int attacks : attackCounts) {
                sum += attacks;
            }
            return sum;
        }

        private void advanceIndex(final long elapsedTicks) {
            attackArrayIndex = (int) ((attackArrayIndex + elapsedTicks) % WINDOW_SIZE);
        }

        private void clearElapsedBuckets(final long elapsedTicks) {
            if (elapsedTicks >= WINDOW_SIZE) {
                Arrays.fill(attackCounts, 0);
                return;
            }

            for (int i = 1; i <= elapsedTicks; i++) {
                attackCounts[indexForAge(i)] = 0;
            }
        }

        private int indexForAge(final long ageTicks) {
            int index = attackArrayIndex - (int) (ageTicks % WINDOW_SIZE);
            if (index < 0) {
                index += WINDOW_SIZE;
            }
            return index;
        }

        private void prepareNextTick(final long now, final MovementType currentMovementType) {
            pendingAttacks.clear();
            lastMovementType = currentMovementType;
            attackArrayIndex++;
            if (attackArrayIndex == WINDOW_SIZE) {
                attackArrayIndex = 0;
            }
            attackCounts[attackArrayIndex] = 0;
            lastTickTimestamp = now;
        }
    }
}

final class AutoClickerASettings {
    private static final int MIN_CPS = 8;
    private static final int MAX_CPS = 40;
    private static final long BLOCK_MILLIS = 1000L;

    private AutoClickerASettings() {}

    static boolean isWithinBlockWindow(final long now, final long lastFlag) {
        return now - lastFlag < BLOCK_MILLIS;
    }

    static int clampCps(final int cps) {
        return GrimMath.clamp(cps, MIN_CPS, MAX_CPS);
    }
}
