package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.ArrayList;
import java.util.List;

@CheckData(name = "AutoClickerG", stableKey = "grim.click.bursts", description = "Exhibited click bursts")
public final class AutoClickerG extends Check implements PacketReceiveListener {
    public AutoClickerG(final GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isOlderThan(ClientVersion.V_1_13);
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        final AutoClickerProcessor processor = player.checkManager.getCheck(AutoClickerProcessor.class);
        if (processor.takeHistoryReady()) {
            analyzeClicks(processor);
        }
    }

    private void analyzeClicks(final AutoClickerProcessor processor) {
        int consecutiveClicks = 0;
        boolean cancel = processor.isBreakingBlock();

        final List<Integer> streaks = new ArrayList<>();
        final List<Boolean> doubleClick = new ArrayList<>();
        boolean doubleClickOccurred = false;

        final List<AutoClickerProcessor.TickAction> tickActions = processor.tickActions();
        final List<Integer> tickIntensity = processor.tickIntensity();
        for (int i = 0; i < tickActions.size(); i++) {
            final AutoClickerProcessor.TickAction tickAction = tickActions.get(i);
            if (tickAction == AutoClickerProcessor.TickAction.CLICK || tickAction == AutoClickerProcessor.TickAction.ATTACK) {
                consecutiveClicks++;
            } else {
                if (consecutiveClicks > 5) {
                    streaks.add(consecutiveClicks);
                    doubleClick.add(doubleClickOccurred);
                    doubleClickOccurred = false;
                }
                consecutiveClicks = 0;
            }

            if (tickIntensity.get(i) > 1) {
                doubleClickOccurred = true;
            }

            if (tickAction == AutoClickerProcessor.TickAction.PLACE) {
                cancel = true;
            }
        }

        int vl = 0;
        boolean anyDoubleClick = false;
        for (int i = 0; i < streaks.size(); i++) {
            final int streak = streaks.get(i);
            final boolean doubleClicked = doubleClick.get(i);
            vl += streak + (doubleClicked ? -1 : 2);
            if (doubleClicked) {
                anyDoubleClick = true;
            }
        }

        if (!cancel && vl >= 20) {
            flag("exhibits click bursts" + (!anyDoubleClick ? " without double clicks" : "")
                    + " pattern: " + buildHistoryString(tickActions, tickIntensity));
        }
    }

    static String buildHistoryString(final List<AutoClickerProcessor.TickAction> tickActions,
                                     final List<Integer> tickIntensity) {
        final StringBuilder builder = new StringBuilder();
        for (int i = 0; i < AutoClickerProcessor.HISTORY_LENGTH; i++) {
            final AutoClickerProcessor.TickAction action = tickActions.get(i);
            final int intensity = tickIntensity.get(i);
            builder.append(action.representation());
            if (intensity > 1) {
                builder.append('!').append(intensity);
            }
        }

        int maxCps = 0;
        for (int i = 0; i < AutoClickerProcessor.HISTORY_LENGTH - 20; i++) {
            int cps = 0;
            for (int j = i; j < i + 20; j++) {
                final AutoClickerProcessor.TickAction action = tickActions.get(j);
                if (action == AutoClickerProcessor.TickAction.CLICK || action == AutoClickerProcessor.TickAction.ATTACK) {
                    cps += tickIntensity.get(j);
                }
            }
            maxCps = Math.max(maxCps, cps);
        }
        return builder.append(" up to ").append(maxCps).append("cps").toString();
    }
}
