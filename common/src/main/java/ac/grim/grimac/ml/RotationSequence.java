package ac.grim.grimac.ml;

import java.util.List;
import java.util.Objects;

public final class RotationSequence {

    private final double[] yawDeltas;
    private final double[] pitchDeltas;

    public RotationSequence(double[] yawDeltas, double[] pitchDeltas) {
        Objects.requireNonNull(yawDeltas, "yawDeltas");
        Objects.requireNonNull(pitchDeltas, "pitchDeltas");
        if (yawDeltas.length != pitchDeltas.length) {
            throw new IllegalArgumentException("Yaw and pitch sequences must have equal lengths");
        }
        if (yawDeltas.length < 2) {
            throw new IllegalArgumentException(
                    "A rotation sequence must contain at least two deltas");
        }
        this.yawDeltas = yawDeltas.clone();
        this.pitchDeltas = pitchDeltas.clone();
        validateFinite(this.yawDeltas, "yawDeltas");
        validateFinite(this.pitchDeltas, "pitchDeltas");
    }

    public static RotationSequence fromLists(List<? extends Number> yawDeltas,
                                             List<? extends Number> pitchDeltas) {
        Objects.requireNonNull(yawDeltas, "yawDeltas");
        Objects.requireNonNull(pitchDeltas, "pitchDeltas");
        double[] yaw = new double[yawDeltas.size()];
        double[] pitch = new double[pitchDeltas.size()];
        for (int i = 0; i < yaw.length; i++) {
            Number value = Objects.requireNonNull(yawDeltas.get(i), "yawDeltas[" + i + "]");
            yaw[i] = value.doubleValue();
        }
        for (int i = 0; i < pitch.length; i++) {
            Number value = Objects.requireNonNull(pitchDeltas.get(i), "pitchDeltas[" + i + "]");
            pitch[i] = value.doubleValue();
        }
        return new RotationSequence(yaw, pitch);
    }

    public int length() {
        return yawDeltas.length;
    }

    public double yawDeltaAt(int index) {
        return yawDeltas[index];
    }

    public double pitchDeltaAt(int index) {
        return pitchDeltas[index];
    }

    private static void validateFinite(double[] values, String name) {
        for (int i = 0; i < values.length; i++) {
            if (!Double.isFinite(values[i])) {
                throw new IllegalArgumentException(name + "[" + i + "] must be finite");
            }
        }
    }
}
