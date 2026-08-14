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
import java.util.Deque;

@CheckData(name = "AutoClickerF", stableKey = "grim.click.kurtosis", description = "Exhibited low click kurtosis")
public final class AutoClickerF extends Check implements PacketReceiveListener {
    private static final int BUFFER_LENGTH = 25;

    private final Deque<Long> attacks = new ArrayDeque<>();
    private double vl;
    private long lastSwing;

    public AutoClickerF(final GrimPlayer player) {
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

        attacks.offerFirst(swingDifference);
        if (attacks.size() >= BUFFER_LENGTH) {
            final double kurtosis = kurtosisOf(attacks) / 1000D;
            if (kurtosis < 6) {
                if (++vl > 15) {
                    flag("kurtosis h:" + (int) kurtosis);
                    attacks.clear();
                }
            } else if (vl > 0) {
                vl -= 0.1;
                vl *= 0.98;
            }

            if (!attacks.isEmpty()) {
                attacks.removeLast();
            }
        }
    }

    static double kurtosisOf(final Collection<? extends Number> values) {
        double sum = 0;
        int amount = 0;
        for (Number value : values) {
            sum += value.doubleValue();
            amount++;
        }
        if (amount < 3.0) {
            return 0.0;
        }

        final double d2 = amount * (amount + 1.0) / ((amount - 1.0) * (amount - 2.0) * (amount - 3.0));
        final double d3 = 3.0 * Math.pow(amount - 1.0, 2.0) / ((amount - 2.0) * (amount - 3.0));
        final double average = sum / amount;
        double s2 = 0;
        double s4 = 0;
        for (Number value : values) {
            s2 += Math.pow(average - value.doubleValue(), 2);
            s4 += Math.pow(average - value.doubleValue(), 4);
        }
        return d2 * (s4 / Math.pow(s2 / sum, 2)) - d3;
    }
}
