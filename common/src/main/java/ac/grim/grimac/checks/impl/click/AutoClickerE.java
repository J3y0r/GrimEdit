package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.ArrayDeque;
import java.util.LinkedList;
import java.util.Queue;

@CheckData(name = "AutoClickerE", stableKey = "grim.click.repetitive", description = "Exhibited a repetitive click pattern")
public final class AutoClickerE extends Check implements PacketReceiveListener {
    private static final int BUFFER_LENGTH = 10;

    private final Queue<Long> attacks = new ArrayDeque<>();
    private final LinkedList<Double> pattern = new LinkedList<>();
    private double vl;
    private double lastCPS;
    private long lastSwing;

    public AutoClickerE(final GrimPlayer player) {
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

        attacks.add(swingDifference);
        if (attacks.size() >= BUFFER_LENGTH) {
            final double cps = AutoClickerStatistics.cpsOf(attacks);
            final double difference = cps - lastCPS;
            if (difference != 0.0) {
                pattern.add(difference);
            }
            lastCPS = cps;
            attacks.clear();
        }

        if (pattern.size() >= 100) {
            if (hasRepetitivePattern(pattern, 0.001)) {
                if (++vl > 10) {
                    flag("repetitive std:" + AutoClickerStatistics.format(pattern.getLast(), 3));
                }
            } else if (vl > 0) {
                vl -= 0.2;
                vl *= 0.98;
            }
            pattern.clear();
        }
    }

    static boolean hasRepetitivePattern(final LinkedList<Double> values, final double threshold) {
        final int length = values.size();
        for (int patternLength = 2; patternLength <= length / 2; patternLength++) {
            boolean repetitive = true;
            for (int i = 0; i < length - patternLength; i++) {
                if (!values.get(i).equals(values.get(i + patternLength))) {
                    repetitive = false;
                    break;
                }
            }
            if (repetitive) {
                return true;
            }
        }

        for (int i = 0; i < length - 1; i++) {
            if (Math.abs(values.get(i) - values.get(i + 1)) <= threshold) {
                return true;
            }
        }
        return false;
    }
}
