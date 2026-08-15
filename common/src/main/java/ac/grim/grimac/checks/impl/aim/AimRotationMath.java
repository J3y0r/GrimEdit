package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.utils.math.Location;

import java.util.Collection;

/*
 * Portions adapted from Intave's rotation heuristics with written permission from Intave.
 * Copyright 2026 Intave. Modified for GrimAC on 2026-08-15.
 * Licensed under the PolyForm Perimeter License 1.0.0; see LICENSE-INTAVE.
 * Required Notice: Copyright Intave (http://intave.ac)
 */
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
        return previous < 9 && current > 40 && next < 9;
    }

    public static boolean isModuloReset(float from, float to) {
        return Math.abs(from) <= 360 && Math.abs(to) <= 360 && Math.abs(to - from) > 100;
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static double rotationGcd(double previous, double current) {
        double first = previous;
        double second = current;
        int countdown = 100;

        while (second > 0 && first % second > Math.max(first, second) * 1.0E-3 && countdown-- >= 0) {
            double remainder = first % second;
            first = second;
            second = remainder;
        }

        return second;
    }

}
