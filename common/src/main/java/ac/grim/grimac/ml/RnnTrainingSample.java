package ac.grim.grimac.ml;

import java.util.Objects;

public record RnnTrainingSample(RotationSequence sequence, boolean positive) {

    public RnnTrainingSample {
        Objects.requireNonNull(sequence, "sequence");
    }
}
