package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.utils.math.Location;

import java.util.Collection;

public final class AimRotationMath {
    private AimRotationMath() {}

    public static float yawDistance(float first, float second) {
        return Math.abs(Location.normalizeYaw(first - second));
    }

    public static float yawTo(double x, double z) {
        return (float) Math.toDegrees(Math.atan2(-x, z));
    }

    public static float pitchTo(double x, double y, double z) {
        return (float) -Math.toDegrees(Math.atan2(y, Math.sqrt(x * x + z * z)));
    }

    public static double standardDeviation(Collection<Double> values) {
        double sum = 0;
        for (double value : values) {
            sum += value;
        }

        double mean = sum / values.size();
        double variance = 0;
        for (double value : values) {
            double difference = value - mean;
            variance += difference * difference;
        }

        return Math.sqrt(variance / values.size());
    }

    public static boolean isSnap(double previous, double current, double next) {
        return previous < 8 && current > 35 && next < 8;
    }

    public static boolean isModuloReset(float from, float to) {
        return Math.abs(from) <= 360 && Math.abs(to) <= 360
                && Math.abs(from) > 130 && Math.abs(to) > 130
                && from * to < 0 && Math.abs(to - from) > 270;
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static int updateExactSamples(int samples, float delta, float error) {
        if (delta > 1.25F && error < 0.0001F) {
            return samples + 1;
        }
        return Math.max(0, samples - 1);
    }

    public static int updateBalance(int balance, boolean suspicious) {
        return suspicious ? balance + 1 : Math.max(0, balance - 1);
    }
}
