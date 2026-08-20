package ac.grim.grimac.ml;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RnnDatasetStoreTest {

    private static final String SAMPLE_SUFFIX = ".rnn-sample";

    @TempDir
    Path temporaryDirectory;

    @Test
    void saveLoadRoundTripPreservesHeaderLabelsDataAndSortedOrder() throws IOException {
        RnnDatasetStore store = new RnnDatasetStore(temporaryDirectory);
        RnnTrainingSample legit = sample(false, 1.0);
        RnnTrainingSample cheat = sample(true, 10.0);

        Path legitPath = store.save(legit);
        Path cheatPath = store.save(cheat);
        assertHeader(Files.readAllBytes(legitPath), 0, legit.sequence().length());
        assertHeader(Files.readAllBytes(cheatPath), 1, cheat.sequence().length());
        Files.move(legitPath, temporaryDirectory.resolve("z-legit" + SAMPLE_SUFFIX),
                StandardCopyOption.ATOMIC_MOVE);
        Files.move(cheatPath, temporaryDirectory.resolve("a-cheat" + SAMPLE_SUFFIX),
                StandardCopyOption.ATOMIC_MOVE);
        Files.writeString(temporaryDirectory.resolve("ignored.txt"), "not a sample");

        List<RnnTrainingSample> loaded = store.load();

        assertAll(
                () -> assertEquals(2, store.count()),
                () -> assertEquals(2, loaded.size()),
                () -> assertTrue(loaded.get(0).positive()),
                () -> assertFalse(loaded.get(1).positive()),
                () -> assertSequenceEquals(cheat.sequence(), loaded.get(0).sequence()),
                () -> assertSequenceEquals(legit.sequence(), loaded.get(1).sequence()));
    }

    @Test
    void malformedSamplesAreRejected() throws IOException {
        byte[] valid = sampleBytes(0, new double[] {1.0, 2.0}, new double[] {3.0, 4.0});
        byte[] badMagic = valid.clone();
        putInt(badMagic, 0, 0x12345678);
        byte[] badVersion = valid.clone();
        putInt(badVersion, 4, RnnDatasetStore.FILE_VERSION + 1);
        byte[] badLabel = valid.clone();
        badLabel[8] = 2;
        byte[] tooShort = valid.clone();
        putInt(tooShort, 9, 1);
        byte[] tooLong = valid.clone();
        putInt(tooLong, 9, RnnDatasetStore.MAX_DELTA_COUNT + 1);

        assertAll(
                () -> assertRejected("bad-magic", badMagic),
                () -> assertRejected("bad-version", badVersion),
                () -> assertRejected("bad-label", badLabel),
                () -> assertRejected("short-count", tooShort),
                () -> assertRejected("long-count", tooLong));
    }

    @Test
    void trailingNonFiniteAndTruncatedSamplesAreRejected() throws IOException {
        byte[] valid = sampleBytes(1, new double[] {1.0, 2.0}, new double[] {3.0, 4.0});
        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        trailing[trailing.length - 1] = 1;
        byte[] nonFiniteYaw = valid.clone();
        putDouble(nonFiniteYaw, 13, Double.NaN);
        byte[] nonFinitePitch = valid.clone();
        putDouble(nonFinitePitch, 21, Double.POSITIVE_INFINITY);
        byte[] truncated = Arrays.copyOf(valid, valid.length - 1);

        assertAll(
                () -> assertRejected("trailing", trailing),
                () -> assertRejected("non-finite-yaw", nonFiniteYaw),
                () -> assertRejected("non-finite-pitch", nonFinitePitch),
                () -> assertRejected("truncated", truncated));
    }

    private void assertRejected(String directoryName, byte[] bytes) throws IOException {
        Path directory = temporaryDirectory.resolve(directoryName);
        Files.createDirectories(directory);
        Files.write(directory.resolve("sample" + SAMPLE_SUFFIX), bytes);
        assertThrows(IOException.class, () -> new RnnDatasetStore(directory).load());
    }

    private static void assertHeader(byte[] bytes, int label, int count) {
        ByteBuffer input = ByteBuffer.wrap(bytes);
        assertAll(
                () -> assertEquals(13 + count * 16, bytes.length),
                () -> assertEquals(RnnDatasetStore.FILE_MAGIC, input.getInt()),
                () -> assertEquals(RnnDatasetStore.FILE_VERSION, input.getInt()),
                () -> assertEquals(label, Byte.toUnsignedInt(input.get())),
                () -> assertEquals(count, input.getInt()));
    }

    private static RnnTrainingSample sample(boolean positive, double base) {
        return new RnnTrainingSample(
                new RotationSequence(
                        new double[] {base, base + 1.0, base + 2.0},
                        new double[] {-base, -base - 1.0, -base - 2.0}),
                positive);
    }

    private static byte[] sampleBytes(int label, double[] yaw, double[] pitch)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(RnnDatasetStore.FILE_MAGIC);
            output.writeInt(RnnDatasetStore.FILE_VERSION);
            output.writeByte(label);
            output.writeInt(yaw.length);
            for (int index = 0; index < yaw.length; index++) {
                output.writeDouble(yaw[index]);
                output.writeDouble(pitch[index]);
            }
        }
        return bytes.toByteArray();
    }

    private static void assertSequenceEquals(RotationSequence expected, RotationSequence actual) {
        double[] expectedYaw = new double[expected.length()];
        double[] expectedPitch = new double[expected.length()];
        double[] actualYaw = new double[actual.length()];
        double[] actualPitch = new double[actual.length()];
        for (int index = 0; index < expected.length(); index++) {
            expectedYaw[index] = expected.yawDeltaAt(index);
            expectedPitch[index] = expected.pitchDeltaAt(index);
            actualYaw[index] = actual.yawDeltaAt(index);
            actualPitch[index] = actual.pitchDeltaAt(index);
        }
        assertAll(
                () -> assertArrayEquals(expectedYaw, actualYaw),
                () -> assertArrayEquals(expectedPitch, actualPitch));
    }

    private static void putInt(byte[] bytes, int offset, int value) {
        ByteBuffer.wrap(bytes).putInt(offset, value);
    }

    private static void putDouble(byte[] bytes, int offset, double value) {
        ByteBuffer.wrap(bytes).putDouble(offset, value);
    }
}
