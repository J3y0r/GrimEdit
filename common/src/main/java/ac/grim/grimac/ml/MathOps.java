package ac.grim.grimac.ml;

import java.util.Random;

final class MathOps {

    private MathOps() {
    }

    static double sigmoid(double value) {
        value = Math.max(-500.0, Math.min(500.0, value));
        return 1.0 / (1.0 + Math.exp(-value));
    }

    static double[] xavierUniform(Random random, int size, int fanIn, int fanOut) {
        double[] values = new double[size];
        double limit = Math.sqrt(6.0 / (fanIn + fanOut));
        for (int i = 0; i < size; i++) {
            values[i] = (random.nextDouble() * 2.0 - 1.0) * limit;
        }
        return values;
    }

    static double[] orthogonal(Random random, int size) {
        double[][] matrix = new double[size][size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                matrix[row][column] = random.nextGaussian();
            }
        }
        for (int row = 0; row < size; row++) {
            for (int previous = 0; previous < row; previous++) {
                double dot = 0.0;
                double norm = 0.0;
                for (int column = 0; column < size; column++) {
                    dot += matrix[row][column] * matrix[previous][column];
                    norm += matrix[previous][column] * matrix[previous][column];
                }
                if (norm > 1e-10) {
                    double scale = dot / norm;
                    for (int column = 0; column < size; column++) {
                        matrix[row][column] -= scale * matrix[previous][column];
                    }
                }
            }
            double norm = 0.0;
            for (int column = 0; column < size; column++) {
                norm += matrix[row][column] * matrix[row][column];
            }
            norm = Math.sqrt(norm);
            if (norm > 1e-10) {
                for (int column = 0; column < size; column++) {
                    matrix[row][column] /= norm;
                }
            }
        }
        double[] flattened = new double[size * size];
        for (int row = 0; row < size; row++) {
            System.arraycopy(matrix[row], 0, flattened, row * size, size);
        }
        return flattened;
    }
}
