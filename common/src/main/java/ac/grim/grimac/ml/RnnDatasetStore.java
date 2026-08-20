package ac.grim.grimac.ml;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

public final class RnnDatasetStore {

    public static final int FILE_MAGIC = 0x47524453;
    public static final int FILE_VERSION = 1;
    public static final int MAX_DELTA_COUNT = 100_000;

    private static final String FILE_SUFFIX = ".rnn-sample";
    private static final int LEGIT_LABEL = 0;
    private static final int CHEAT_LABEL = 1;

    private final Path directory;

    public RnnDatasetStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    public int count() throws IOException {
        if (!Files.exists(directory)) return 0;
        try (Stream<Path> files = Files.list(directory)) {
            long count = files.filter(this::isSampleFile).count();
            if (count > Integer.MAX_VALUE) {
                throw new IOException("RNN dataset contains too many samples: " + count);
            }
            return (int) count;
        }
    }

    public List<RnnTrainingSample> load() throws IOException {
        if (!Files.exists(directory)) return List.of();
        List<Path> files;
        try (Stream<Path> paths = Files.list(directory)) {
            files = paths.filter(this::isSampleFile)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }

        List<RnnTrainingSample> samples = new ArrayList<>(files.size());
        for (Path file : files) samples.add(loadSample(file));
        return List.copyOf(samples);
    }

    Path save(RnnTrainingSample sample) throws IOException {
        Objects.requireNonNull(sample, "sample");
        RotationSequence sequence = sample.sequence();
        validateCount(sequence.length(), "sample");
        Files.createDirectories(directory);

        Path temporary = Files.createTempFile(directory, ".rnn-sample-", ".tmp");
        boolean moved = false;
        try {
            try (DataOutputStream output = new DataOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(temporary)))) {
                output.writeInt(FILE_MAGIC);
                output.writeInt(FILE_VERSION);
                output.writeByte(sample.positive() ? CHEAT_LABEL : LEGIT_LABEL);
                output.writeInt(sequence.length());
                for (int index = 0; index < sequence.length(); index++) {
                    output.writeDouble(sequence.yawDeltaAt(index));
                    output.writeDouble(sequence.pitchDeltaAt(index));
                }
            }

            for (int attempt = 0; attempt < 10; attempt++) {
                Path destination = directory.resolve(System.currentTimeMillis() + "-"
                        + UUID.randomUUID() + FILE_SUFFIX);
                try {
                    moveNewFile(temporary, destination);
                    moved = true;
                    return destination;
                } catch (FileAlreadyExistsException exception) {
                    if (attempt == 9) throw exception;
                }
            }
            throw new IOException("Unable to allocate an RNN dataset filename");
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    private RnnTrainingSample loadSample(Path file) throws IOException {
        try (DataInputStream input = new DataInputStream(
                new BufferedInputStream(Files.newInputStream(file)))) {
            int magic = input.readInt();
            if (magic != FILE_MAGIC) {
                throw formatError(file, String.format("invalid magic 0x%08X", magic));
            }
            int version = input.readInt();
            if (version != FILE_VERSION) {
                throw formatError(file, "unsupported version " + version);
            }
            int label = input.readUnsignedByte();
            if (label != LEGIT_LABEL && label != CHEAT_LABEL) {
                throw formatError(file, "invalid label " + label);
            }
            int count = input.readInt();
            validateCount(count, file.toString());
            double[] yaw = new double[count];
            double[] pitch = new double[count];
            for (int index = 0; index < count; index++) {
                yaw[index] = readFinite(input, file, "yaw", index);
                pitch[index] = readFinite(input, file, "pitch", index);
            }
            if (input.read() != -1) throw formatError(file, "trailing data");
            return new RnnTrainingSample(new RotationSequence(yaw, pitch), label == CHEAT_LABEL);
        } catch (EOFException exception) {
            throw new IOException("Truncated RNN dataset sample: " + file, exception);
        }
    }

    private boolean isSampleFile(Path path) {
        return Files.isRegularFile(path) && path.getFileName().toString().endsWith(FILE_SUFFIX);
    }

    private static double readFinite(DataInputStream input, Path file, String axis, int index)
            throws IOException {
        double value = input.readDouble();
        if (!Double.isFinite(value)) {
            throw formatError(file, "non-finite " + axis + " delta at index " + index);
        }
        return value;
    }

    private static void validateCount(int count, String source) throws IOException {
        if (count < 2 || count > MAX_DELTA_COUNT) {
            throw new IOException("Invalid RNN dataset delta count in " + source + ": " + count);
        }
    }

    private static IOException formatError(Path file, String detail) {
        return new IOException("Invalid RNN dataset sample " + file + ": " + detail);
    }

    private static void moveNewFile(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, destination);
        }
    }
}
