package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Queue;

@CheckData(name = "AutoClickerB", stableKey = "grim.click.deviation", description = "Exhibited low click deviation")
public final class AutoClickerB extends Check implements PacketReceiveListener {
    private static final int BUFFER_LENGTH = 50;

    private final Queue<Long> attacks = new ArrayDeque<>();
    private final Queue<Long> deviations = new ArrayDeque<>();
    private double vl;
    private long lastSwing;
    private long started = System.currentTimeMillis();

    public AutoClickerB(final GrimPlayer player) {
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

        final AutoClickerProcessor processor = player.checkManager.getCheck(AutoClickerProcessor.class);
        if (processor.isDeactivated(swingDifference)) {
            attacks.clear();
            return;
        }

        if (attacks.isEmpty()) {
            started = now;
        }
        attacks.add(swingDifference);

        if (attacks.size() >= BUFFER_LENGTH) {
            deviations.add((long) standardDeviation(attacks));
            attacks.clear();
        }

        if (deviations.size() >= 3) {
            final double standardDeviation = standardDeviation(deviations);
            final long length = now - started;

            if (standardDeviation < 25 && length < 4000) {
                vl += standardDeviation < 10 ? 2 : 1;
                if (vl > 2) {
                    flag("low deviation sd:" + AutoClickerStatistics.format(standardDeviation, 3)
                            + " t:" + AutoClickerStatistics.format(length / 1000D, 2));
                }
            } else if (vl > 0) {
                vl -= 0.1;
                vl *= 0.9;
            }
            deviations.clear();
        }
    }

    static double standardDeviation(final Collection<? extends Number> values) {
        return AutoClickerStatistics.standardDeviation(values);
    }
}
