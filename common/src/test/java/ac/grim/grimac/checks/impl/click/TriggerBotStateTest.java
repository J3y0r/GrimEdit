package ac.grim.grimac.checks.impl.click;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TriggerBotStateTest {
    private static final long MILLIS = 1_000_000L;

    @Test
    void classifiesInstantByDelayAndSequenceAge() {
        TriggerBotState state = state();
        state.sample(1, 0);
        assertTrue(state.attack(1, 0).instant());

        state.reset();
        state.sample(1, 0);
        state.sample(1, 50 * MILLIS);
        assertTrue(state.attack(1, 75 * MILLIS).instant());

        state.reset();
        state.sample(1, 0);
        state.sample(1, 25 * MILLIS);
        state.sample(1, 50 * MILLIS);
        TriggerBotState.Completion completion = state.attack(1, 70 * MILLIS);
        assertTrue(completion.quick());
        assertFalse(completion.instant());
    }

    @Test
    void classifiesQuickLateAndMiss() {
        TriggerBotState state = state();
        state.sample(1, 0);
        TriggerBotState.Completion quick = state.attack(1, 150 * MILLIS);
        assertTrue(quick.quick());
        assertFalse(quick.instant());

        state.reset();
        state.sample(1, 0);
        assertFalse(state.attack(1, 151 * MILLIS).quick());

        state.reset();
        state.sample(1, 0);
        TriggerBotState.Completion miss = state.sample(null, 50 * MILLIS);
        assertNotNull(miss);
        assertFalse(miss.quick());

        state.reset();
        state.sample(1, 0);
        TriggerBotState.Completion timeout = state.sample(1, 151 * MILLIS);
        assertNotNull(timeout);
        assertFalse(timeout.quick());
    }

    @Test
    void consumesOneAttackPerAcquisition() {
        TriggerBotState state = state();
        state.sample(1, 0);
        assertNotNull(state.attack(1, MILLIS));
        assertNull(state.attack(1, 2 * MILLIS));
        assertNull(state.sample(1, 3 * MILLIS));

        state.sample(null, 4 * MILLIS);
        state.sample(1, 5 * MILLIS);
        assertNotNull(state.attack(1, 6 * MILLIS));
        assertEquals(2, state.sampleCount());
    }

    @Test
    void rejectsUnseenAndMismatchedTargetsAndPreservesHistoryOnDiscard() {
        TriggerBotState state = state();
        assertNull(state.attack(1, 0));

        state.sample(1, 0);
        assertNull(state.attack(2, MILLIS));
        assertNotNull(state.sample(2, 2 * MILLIS));
        assertNotNull(state.attack(2, 3 * MILLIS));

        int samples = state.sampleCount();
        double confidence = state.confidence();
        state.discardAcquisition();
        assertNull(state.attack(2, 4 * MILLIS));
        assertEquals(samples, state.sampleCount());
        assertEquals(confidence, state.confidence());
    }

    @Test
    void enforcesFlagThresholdsAndCooldownWithoutClearingRing() {
        TriggerBotState state = state();
        addInstantSamples(state, 11, 0);
        assertNull(state.flagSnapshot(100 * MILLIS));

        addInstantSamples(state, 1, 200 * MILLIS);
        assertNotNull(state.flagSnapshot(300 * MILLIS));
        state.recordFlag(300 * MILLIS);
        assertEquals(12, state.sampleCount());
        assertEquals(6.0, state.confidence());
        assertNull(state.flagSnapshot(1_299 * MILLIS));
        assertNotNull(state.flagSnapshot(1_300 * MILLIS));
    }

    @Test
    void enforcesInstantRatioConfidenceAndRingLimits() {
        TriggerBotState tooFewInstant = state();
        addSamples(tooFewInstant, 3, 9, 0, 0);
        assertNull(tooFewInstant.flagSnapshot(1_000 * MILLIS));

        TriggerBotState lowRatio = state();
        addSamples(lowRatio, 7, 0, 5, 0);
        assertNull(lowRatio.flagSnapshot(1_000 * MILLIS));

        TriggerBotState lowConfidence = new TriggerBotState(150, 24, 0.50);
        addSamples(lowConfidence, 4, 2, 6, 0);
        assertNull(lowConfidence.flagSnapshot(1_000 * MILLIS));

        TriggerBotState ring = new TriggerBotState(150, 12, 0.65);
        addInstantSamples(ring, 30, 0);
        assertEquals(12, ring.sampleCount());
        assertEquals(16.0, ring.confidence());
    }

    @Test
    void declaresMetadataAndPacketFamilies() throws IOException {
        String source = Files.readString(Path.of(
                "src/main/java/ac/grim/grimac/checks/impl/click/TriggerBot.java"));
        assertTrue(source.contains("alternativeName = \"Autoclicker\""));
        assertTrue(source.contains("experimental = false"));
        assertTrue(source.contains("setback = -1"));
        assertTrue(source.contains("PacketType.Play.Client.ATTACK"));
        assertTrue(source.contains("PacketType.Play.Client.INTERACT_ENTITY"));
        assertFalse(source.contains("packetType == PacketType.Play.Client.ANIMATION"));
    }

    private static TriggerBotState state() {
        return new TriggerBotState(150, 24, 0.65);
    }

    private static void addInstantSamples(TriggerBotState state, int count, long start) {
        addSamples(state, count, 0, 0, start);
    }

    private static void addSamples(TriggerBotState state, int instant, int quick, int late, long start) {
        long now = start;
        int target = 1;
        for (int i = 0; i < instant; i++) {
            state.sample(target, now);
            state.attack(target, now);
            state.sample(null, now + MILLIS);
            now += 10 * MILLIS;
            target++;
        }
        for (int i = 0; i < quick; i++) {
            state.sample(target, now);
            state.attack(target, now + 100 * MILLIS);
            state.sample(null, now + 101 * MILLIS);
            now += 110 * MILLIS;
            target++;
        }
        for (int i = 0; i < late; i++) {
            state.sample(target, now);
            state.attack(target, now + 151 * MILLIS);
            state.sample(null, now + 152 * MILLIS);
            now += 160 * MILLIS;
            target++;
        }
    }
}
