package ac.grim.grimac.ml;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class RnnModelTest {

    private static final int EXPECTED_PARAMETER_COUNT = 81_266;
    private static final int EXPECTED_SERIALIZED_SIZE = 650_482;
    private static final int INPUT_SIZE_OFFSET = 8;
    private static final int FIRST_ARRAY_LENGTH_OFFSET = 97;

    @Test
    void bundledMxModelLoadsAndPredicts() throws IOException {
        RnnModel model;
        try (InputStream input = RnnModelTest.class.getResourceAsStream("/ml/m1-rnn.dat")) {
            assertNotNull(input, "bundled MX model resource");
            model = RnnModel.load(input);
        }

        double probability = model.predict(deterministicSequence(150));

        assertAll(
                () -> assertEquals(EXPECTED_PARAMETER_COUNT, model.parameterCount()),
                () -> assertTrue(Double.isFinite(probability)),
                () -> assertTrue(probability >= 0.0 && probability <= 1.0));
    }

    @Test
    void saveLoadRoundTripPreservesV6StructureAndPrediction() throws IOException {
        byte[] bundled = bundledModelBytes();
        RnnModel model = load(bundled);
        RotationSequence sequence = deterministicSequence(150);
        double expectedPrediction = model.predict(sequence);

        byte[] serialized = save(model);
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(serialized))) {
            assertAll(
                    () -> assertEquals(RnnModel.FILE_MAGIC, input.readInt()),
                    () -> assertEquals(RnnModel.FILE_VERSION, input.readInt()),
                    () -> assertEquals(RnnCore.INPUT_SIZE, input.readInt()),
                    () -> assertEquals(RnnCore.HIDDEN_SIZE, input.readInt()),
                    () -> assertEquals(RnnCore.LAYER_COUNT, input.readInt()),
                    () -> assertEquals(RnnCore.BIDIRECTIONAL, input.readBoolean()),
                    () -> assertEquals(2, input.readInt()),
                    () -> assertEquals(3, input.readInt()));
        }

        RnnModel reloaded = RnnModel.load(new ByteArrayInputStream(serialized));

        assertAll(
                () -> assertEquals(EXPECTED_SERIALIZED_SIZE, serialized.length),
                () -> assertArrayEquals(bundled, serialized),
                () -> assertEquals(EXPECTED_PARAMETER_COUNT, reloaded.parameterCount()),
                () -> assertEquals(expectedPrediction, reloaded.predict(sequence), 0.0),
                () -> assertArrayEquals(serialized, save(reloaded)));
    }

    @Test
    void malformedModelsAreRejectedInsteadOfFallingBackToRandomWeights() throws IOException {
        byte[] valid = save(new RnnModel());
        byte[] badMagic = valid.clone();
        putInt(badMagic, 0, 0x12345678);
        byte[] badArchitecture = valid.clone();
        putInt(badArchitecture, INPUT_SIZE_OFFSET, RnnCore.INPUT_SIZE + 1);
        byte[] badArrayLength = valid.clone();
        putInt(badArrayLength, FIRST_ARRAY_LENGTH_OFFSET, RnnCore.INPUT_SIZE + 1);
        byte[] truncated = Arrays.copyOf(valid, valid.length - 1);

        assertAll(
                () -> assertThrows(ModelFormatException.class, () -> load(badMagic)),
                () -> assertThrows(ModelFormatException.class, () -> load(badArchitecture)),
                () -> assertThrows(ModelFormatException.class, () -> load(badArrayLength)),
                () -> assertThrows(ModelFormatException.class, () -> load(truncated)));
    }

    private static RnnModel loadBundledModel() throws IOException {
        return load(bundledModelBytes());
    }

    private static byte[] bundledModelBytes() throws IOException {
        try (InputStream input = RnnModelTest.class.getResourceAsStream("/ml/m1-rnn.dat")) {
            assertNotNull(input, "bundled MX model resource");
            return input.readAllBytes();
        }
    }

    private static RnnModel load(byte[] bytes) throws IOException {
        return RnnModel.load(new ByteArrayInputStream(bytes));
    }

    private static byte[] save(RnnModel model) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        model.save(output);
        return output.toByteArray();
    }

    private static void putInt(byte[] bytes, int offset, int value) {
        ByteBuffer.wrap(bytes).putInt(offset, value);
    }

    private static RotationSequence deterministicSequence(int length) {
        double[] yaw = new double[length];
        double[] pitch = new double[length];
        for (int index = 0; index < length; index++) {
            yaw[index] = Math.sin(index * 0.17) * 4.0 + (index % 7) * 0.125;
            pitch[index] = Math.cos(index * 0.11) * 2.0 - (index % 5) * 0.075;
        }
        return new RotationSequence(yaw, pitch);
    }
}
