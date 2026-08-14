package ac.grim.grimac.checks.impl.click;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;

import java.util.LinkedList;
import java.util.List;

public final class AutoClickerProcessor extends Check implements PacketReceiveListener {
    static final int HISTORY_LENGTH = 40;

    private final List<TickAction> tickActions = new LinkedList<>();
    private final List<Integer> tickIntensity = new LinkedList<>();
    private boolean breakingBlock;
    private long lastBreak;
    private int clicks;
    private int attacks;
    private int places;
    private int tickCount;
    private boolean historyReady;

    public AutoClickerProcessor(final GrimPlayer player) {
        super(player);

        for (int i = 0; i < HISTORY_LENGTH; i++) {
            tickActions.add(TickAction.NOTHING);
            tickIntensity.add(0);
        }
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        final PacketTypeCommon packetType = event.getPacketType();

        if (packetType == PacketType.Play.Client.INTERACT_ENTITY) {
            if (new WrapperPlayClientInteractEntity(event).getAction()
                    == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                attacks++;
            }
        } else if (packetType == PacketType.Play.Client.ATTACK) {
            attacks++;
        } else if (packetType == PacketType.Play.Client.ANIMATION) {
            clicks++;
        } else if (packetType == PacketType.Play.Client.PLAYER_DIGGING) {
            final DiggingAction action = new WrapperPlayClientPlayerDigging(event).getAction();
            lastBreak = System.currentTimeMillis();
            if (action == DiggingAction.START_DIGGING) {
                breakingBlock = true;
            } else if (action == DiggingAction.FINISHED_DIGGING || action == DiggingAction.CANCELLED_DIGGING) {
                breakingBlock = false;
            }

            if (action != DiggingAction.DROP_ITEM || player.inventory.getHeldItem().getType() != ItemTypes.AIR) {
                places++;
            }
        }

        if (!WrapperPlayClientPlayerFlying.isFlying(packetType)) {
            return;
        }

        TickAction action = TickAction.NOTHING;
        int intensity = 0;
        if (clicks > 0) {
            action = TickAction.CLICK;
            intensity = clicks;
        }
        if (attacks > 0) {
            action = TickAction.ATTACK;
            intensity = attacks;
        } else if (places > 0) {
            action = TickAction.PLACE;
            intensity = places;
        }

        tickActions.remove(0);
        tickActions.add(action);
        tickIntensity.remove(0);
        tickIntensity.add(intensity);
        attacks = clicks = places = 0;

        historyReady = ++tickCount % HISTORY_LENGTH == 0;
    }

    boolean isDeactivated(final long swingDifference) {
        return swingDifference > 4000
                || breakingBlock
                || System.currentTimeMillis() - lastBreak < 3000
                || player.inventory.getHeldItem().getType() == ItemTypes.FISHING_ROD;
    }

    boolean takeHistoryReady() {
        final boolean ready = historyReady;
        historyReady = false;
        return ready;
    }

    boolean isBreakingBlock() {
        return breakingBlock;
    }

    List<TickAction> tickActions() {
        return tickActions;
    }

    List<Integer> tickIntensity() {
        return tickIntensity;
    }

    enum TickAction {
        NOTHING('_'),
        CLICK('C'),
        ATTACK('A'),
        PLACE('P');

        private final char representation;

        TickAction(final char representation) {
            this.representation = representation;
        }

        char representation() {
            return representation;
        }
    }
}
