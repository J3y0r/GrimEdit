package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.ArrayDeque;
import java.util.Queue;

@CheckData(name = "AutoClickerD", stableKey = "grim.click.fluctuation", description = "Exhibited balanced click randomization")
public final class AutoClickerD extends Check implements PacketReceiveListener {
    private static final int BUFFER_LENGTH = 10;

    private final Queue<Long> attacks = new ArrayDeque<>();
    private final Queue<Long> spikeTimestamps = new ArrayDeque<>();
    private final Queue<Long> dropTimestamps = new ArrayDeque<>();
    private double vl;
    private double lastCPS;
    private long lastSwing;

    public AutoClickerD(final GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isOlderThan(ClientVersion.V_1_13);
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.ANIMATION) {
            return;
        }

        final long now = System.currentTimeMillis();
        final long swingDifference = now - lastSwing;
        lastSwing = now;

        if (swingDifference > 10000) {
            spikeTimestamps.clear();
            dropTimestamps.clear();
        }
        if (swingDifference > 3000) {
            return;
        }

        final AutoClickerProcessor processor = player.checkManager.getCheck(AutoClickerProcessor.class);
        if (processor.isDeactivated(swingDifference)) {
            attacks.clear();
            return;
        }

        attacks.add(swingDifference);
        if (attacks.size() >= BUFFER_LENGTH) {
            final double cps = AutoClickerStatistics.cpsOf(attacks);
            final double difference = cps - lastCPS;
            if (difference > 0.45) {
                spikeTimestamps.add(now);
            }
            if (difference < -0.45) {
                dropTimestamps.add(now);
            }
            lastCPS = cps;
            attacks.clear();
        }

        checkTimestamps(spikeTimestamps);
        checkTimestamps(dropTimestamps);
    }

    private void checkTimestamps(final Queue<Long> timestamps) {
        if (timestamps.size() < 3) {
            return;
        }

        final double standardDeviation = AutoClickerStatistics.standardDeviation(timestamps);
        timestamps.clear();
        if (standardDeviation < 1200) {
            if (++vl > 3) {
                flag("balanced randomization std:" + AutoClickerStatistics.format(standardDeviation / 1000D, 3));
            }
        } else if (vl > 0) {
            vl -= 0.2;
            vl *= 0.98;
        }
    }
}
