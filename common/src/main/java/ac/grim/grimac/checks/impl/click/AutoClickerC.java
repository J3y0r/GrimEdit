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
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;

@CheckData(name = "AutoClickerC", stableKey = "grim.click.entropy", description = "Exhibited low click entropy")
public final class AutoClickerC extends Check implements PacketReceiveListener {
    private static final int BUFFER_LENGTH = 100;

    private final Queue<Long> attacks = new ArrayDeque<>();
    private final Queue<Long> entropySamples = new ArrayDeque<>();
    private double vl;
    private long lastSwing;
    private long started = System.currentTimeMillis();

    public AutoClickerC(final GrimPlayer player) {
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
            final double entropy = entropy(attacks);
            entropySamples.add((long) entropy);

            final long length = now - started;
            if (entropy <= 1 && entropy >= 0.35 && length < 4000) {
                vl += 2;
                if (vl > 1) {
                    flag("low entropy e:" + AutoClickerStatistics.format(entropy, 3)
                            + " t:" + AutoClickerStatistics.format(length / 1000D, 2));
                }
            } else if (vl > 0) {
                vl -= 0.2;
                vl *= 0.98;
            }

            attacks.clear();
        }

        if (entropySamples.size() >= 4) {
            final double standardDeviation = AutoClickerStatistics.standardDeviation(entropySamples);
            final long length = now - started;

            if (standardDeviation < 0.3 && length < 4000) {
                vl += 2;
                if (vl > 3) {
                    flag("balanced entropy sd:" + AutoClickerStatistics.format(standardDeviation, 3)
                            + " t:" + AutoClickerStatistics.format(length / 1000D, 2));
                }
            } else if (vl > 0) {
                vl -= 0.2;
                vl *= 0.98;
            }

            entropySamples.clear();
        }
    }

    static <T extends Number> double entropy(final Collection<T> values) {
        if (values.isEmpty()) {
            return 0;
        }

        final Map<T, Integer> valueCounts = new HashMap<>();
        int totalCount = 0;
        for (T value : values) {
            if (value != null) {
                valueCounts.put(value, valueCounts.getOrDefault(value, 0) + 1);
                totalCount++;
            }
        }

        double entropy = 0;
        for (int count : valueCounts.values()) {
            final double probability = (double) count / totalCount;
            entropy -= probability * log2(probability);
        }
        return entropy;
    }

    private static double log2(final double value) {
        return Math.log(value) / Math.log(2);
    }
}
