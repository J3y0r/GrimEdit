package ac.grim.grimac.checks.impl.click;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoClickerPatternTest {
    @Test
    void entropyUsesTheSourceFrequencyFormula() {
        assertEquals(0, AutoClickerC.entropy(List.of(50L, 50L)));
        assertEquals(1, AutoClickerC.entropy(List.of(50L, 100L)));
        assertEquals(1.5, AutoClickerC.entropy(List.of(50L, 100L, 150L, 150L)), 1.0E-10);
    }

    @Test
    void repetitivePatternMatchesExactCyclesAndCloseNeighbours() {
        assertTrue(AutoClickerE.hasRepetitivePattern(new LinkedList<>(Arrays.asList(1D, 2D, 1D, 2D)), 0.001));
        assertTrue(AutoClickerE.hasRepetitivePattern(new LinkedList<>(Arrays.asList(1D, 1.0005D)), 0.001));
        assertFalse(AutoClickerE.hasRepetitivePattern(new LinkedList<>(Arrays.asList(1D, 2D, 4D, 8D)), 0.001));
    }

    @Test
    void kurtosisRetainsTheSourceFormulaForAFlatSample() {
        assertTrue(Double.isNaN(AutoClickerF.kurtosisOf(List.of(100L, 100L, 100L))));
    }

    @Test
    void burstHistoryIncludesIntensityAndTwentyTickMaximum() {
        final List<AutoClickerProcessor.TickAction> actions = new ArrayList<>();
        final List<Integer> intensity = new ArrayList<>();
        for (int i = 0; i < AutoClickerProcessor.HISTORY_LENGTH; i++) {
            actions.add(AutoClickerProcessor.TickAction.NOTHING);
            intensity.add(0);
        }
        actions.set(0, AutoClickerProcessor.TickAction.CLICK);
        intensity.set(0, 2);
        actions.set(1, AutoClickerProcessor.TickAction.ATTACK);
        intensity.set(1, 3);

        assertTrue(AutoClickerG.buildHistoryString(actions, intensity).startsWith("C!2A!3"));
        assertTrue(AutoClickerG.buildHistoryString(actions, intensity).endsWith("up to 5cps"));
    }

    @Test
    void standardDeviationAndCpsMatchTheSourceCalculations() {
        assertEquals(Math.sqrt(2D / 3D), AutoClickerB.standardDeviation(List.of(1L, 2L, 3L)), 1.0E-10);
        assertEquals(1, AutoClickerStatistics.cpsOf(List.of(100L, 100L, 100L, 100L, 100L,
                100L, 100L, 100L, 100L, 100L)));
    }
}
