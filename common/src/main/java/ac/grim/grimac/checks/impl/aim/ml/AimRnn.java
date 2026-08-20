package ac.grim.grimac.checks.impl.aim.ml;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.RotationListener;
import ac.grim.grimac.ml.RnnRecordingMode;
import ac.grim.grimac.ml.RnnService;
import ac.grim.grimac.ml.RotationSequence;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.RotationUpdate;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;

import java.util.Arrays;
import java.util.Locale;

@CheckData(name = "AimRnn", stableKey = "grim.aim.rnn",
        description = "Detected unusual combat rotation sequences", experimental = true, setback = -1)
public final class AimRnn extends Check implements PacketReceiveListener, RotationListener {
    private static final int INFERENCE_SAMPLE_COUNT = 150;
    private static final int RECORDING_SAMPLE_COUNT = 600;
    private static final long ATTACK_WINDOW_NANOS = 3_000_000_000L;
    private static final double UNUSUAL_THRESHOLD = 0.60;
    private static final double STRANGE_THRESHOLD = 0.70;
    private static final double SUSPECTED_THRESHOLD = 0.80;
    private static final double HIGHLY_SUSPECTED_THRESHOLD = 0.90;
    private final double[] yawDeltas = new double[RECORDING_SAMPLE_COUNT];
    private final double[] pitchDeltas = new double[RECORDING_SAMPLE_COUNT];
    private long lastAttackNanos;
    private long generation;
    private int samples;
    private boolean inferenceInFlight;
    private RnnRecordingMode recordingMode = RnnRecordingMode.OFF;

    public AimRnn(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        syncRecordingMode();
        if (player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
            clearState();
            return;
        }

        PacketTypeCommon packetType = event.getPacketType();
        if (packetType != PacketType.Play.Client.ATTACK
                && (packetType != PacketType.Play.Client.INTERACT_ENTITY
                || new WrapperPlayClientInteractEntity(event).getAction()
                != WrapperPlayClientInteractEntity.InteractAction.ATTACK)) {
            return;
        }

        long now = System.nanoTime();
        if (isStale(now)) {
            expireAttackWindow();
        }
        lastAttackNanos = now;
    }

    @Override
    public void process(RotationUpdate rotationUpdate) {
        RnnRecordingMode mode = syncRecordingMode();
        if (player.packetStateData.lastPacketWasTeleport
                || player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
            clearState();
            return;
        }

        if (isStale(System.nanoTime())) {
            expireAttackWindow();
            return;
        }

        double yawDelta = rotationUpdate.getDeltaXRot();
        double pitchDelta = rotationUpdate.getDeltaYRot();
        if (!Double.isFinite(yawDelta) || !Double.isFinite(pitchDelta)) {
            clearState();
            return;
        }
        yawDeltas[samples] = yawDelta;
        pitchDeltas[samples] = pitchDelta;
        int targetSamples = mode == RnnRecordingMode.OFF
                ? INFERENCE_SAMPLE_COUNT : RECORDING_SAMPLE_COUNT;
        if (++samples < targetSamples) {
            return;
        }

        RotationSequence sequence = sequence(targetSamples);
        resetSamples();
        if (mode != RnnRecordingMode.OFF) {
            RnnService.INSTANCE.enqueueSample(sequence, mode);
            return;
        }
        long sequenceGeneration = ++generation;
        if (inferenceInFlight) return;

        inferenceInFlight = true;
        if (!RnnService.INSTANCE.submit(sequence, score -> player.runSafely(
                () -> handlePrediction(sequenceGeneration, score)))) {
            inferenceInFlight = false;
        }
    }

    private boolean isStale(long now) {
        return lastAttackNanos == 0 || now - lastAttackNanos > ATTACK_WINDOW_NANOS;
    }

    private void clearState() {
        lastAttackNanos = 0;
        resetSamples();
        generation++;
    }

    private void handlePrediction(long sequenceGeneration, double score) {
        inferenceInFlight = false;
        if (GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(player.getUniqueId()) != player) return;
        if (sequenceGeneration != generation) return;
        if (isStale(System.nanoTime())) {
            expireAttackWindow();
            return;
        }
        if (!Double.isFinite(score)) return;
        if (score > UNUSUAL_THRESHOLD) {
            flag(String.format(Locale.ROOT, "score=%.3f %s", score, severity(score)));
        }
    }

    private void expireAttackWindow() {
        lastAttackNanos = 0;
        generation++;
        if (recordingMode == RnnRecordingMode.OFF) resetSamples();
    }

    private RnnRecordingMode syncRecordingMode() {
        RnnRecordingMode currentMode = RnnService.INSTANCE.recordingMode(player.getUniqueId());
        if (currentMode != recordingMode) {
            clearState();
            recordingMode = currentMode;
        }
        return currentMode;
    }

    private RotationSequence sequence(int count) {
        return new RotationSequence(Arrays.copyOf(yawDeltas, count),
                Arrays.copyOf(pitchDeltas, count));
    }

    private void resetSamples() {
        Arrays.fill(yawDeltas, 0.0);
        Arrays.fill(pitchDeltas, 0.0);
        samples = 0;
    }

    private static String severity(double score) {
        if (score > HIGHLY_SUSPECTED_THRESHOLD) return "highly suspected";
        if (score > SUSPECTED_THRESHOLD) return "suspected";
        if (score > STRANGE_THRESHOLD) return "strange";
        return "unusual";
    }
}
