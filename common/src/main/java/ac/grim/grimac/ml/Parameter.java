package ac.grim.grimac.ml;

import java.util.Arrays;

final class Parameter {

    final double[] values;
    final double[] gradients;
    final double[] firstMoments;
    final double[] secondMoments;

    Parameter(double[] values) {
        this.values = values;
        this.gradients = new double[values.length];
        this.firstMoments = new double[values.length];
        this.secondMoments = new double[values.length];
    }

    Parameter(int size) {
        this(new double[size]);
    }

    void clearGradients() {
        Arrays.fill(gradients, 0.0);
    }
}
