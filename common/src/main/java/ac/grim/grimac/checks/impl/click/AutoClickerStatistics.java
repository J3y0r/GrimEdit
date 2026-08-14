package ac.grim.grimac.checks.impl.click;

import java.util.Collection;
import java.util.Locale;

final class AutoClickerStatistics {
    private AutoClickerStatistics() {}

    static double standardDeviation(final Collection<? extends Number> values) {
        double sum = 0;
        double newSum = 0;
        for (Number value : values) {
            sum += value.doubleValue();
        }
        final double mean = sum / values.size();
        for (Number value : values) {
            newSum += (value.doubleValue() - mean) * (value.doubleValue() - mean);
        }
        return Math.sqrt(newSum / values.size());
    }

    static double cpsOf(final Collection<? extends Number> values) {
        return 20D / sumOf(values) * 50D;
    }

    static double sumOf(final Collection<? extends Number> values) {
        double value = 0;
        for (Number number : values) {
            value += number.doubleValue();
        }
        return value;
    }

    static String format(final double value, final int places) {
        return String.format(Locale.ROOT, "%1$." + places + "f", value);
    }
}
