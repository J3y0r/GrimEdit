package ac.grim.grimac.checks.impl.aim;

import ac.grim.grimac.checks.impl.aim.processor.AimRotationProcessor;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AimRotationCombatModelTest {
    @Test
    void scoresLinearConvergenceAtAttack() {
        AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(List.of(
                sample(1, 10, 10, 0, 10, 8, 0, 1),
                sample(2, 8, 8, 0, 4, 3, 0, 1),
                sample(3, 4, 4, 0, 0.1F, 0.1F, 0.1F, 1)
        ), attack(1, 3));

        assertTrue(score.total() >= 3);
        assertTrue(score.feature().contains("center"));
        assertTrue(score.feature().contains("converge"));
    }

    @Test
    void rejectsAimingThatRequiresCorrection() {
        AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(List.of(
                sample(1, 10, 10, 0, 10, 8, 0, 1),
                sample(2, 8, 8, 0, 4, 3, 0, 1),
                sample(3, -4, 4, 0, 0.1F, 0.1F, 0.1F, 1)
        ), attack(1, 3));

        assertEquals(1.5, score.total());
        assertTrue(score.feature().contains("center"));
    }

    @Test
    void ignoresRotationAfterAttack() {
        AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(List.of(
                sample(3, 4, 4, 0, 3, 0.1F, 0, 1),
                sample(4, 4, 4, 0, 0.1F, 0.1F, 0.1F, 1)
        ), attack(1, 3));

        assertEquals(0, score.total());
    }

    @Test
    void rejectsSamplesForAnotherTarget() {
        AimRotationCombatModel.CombatScore score = AimRotationCombatModel.calculateScore(List.of(
                sample(1, 10, 10, 0, 10, 8, 0, 2),
                sample(2, 8, 8, 0, 4, 3, 0, 2),
                sample(3, 4, 4, 0, 0.1F, 0.1F, 0.1F, 2)
        ), attack(1, 3));

        assertEquals(0, score.total());
    }

    private static AimRotationCombatModel.RotationSample sample(long sequence, float yawDelta, float yawSpeed,
                                                                 float pitchSpeed, float centerYawError,
                                                                 float closestYawError, float pitchError,
                                                                 int targetId) {
        return new AimRotationCombatModel.RotationSample(sequence, yawDelta, yawSpeed, pitchSpeed,
                centerYawError, closestYawError, pitchError, targetId);
    }

    private static AimRotationProcessor.CombatAttackSnapshot attack(int entityId, long rotationSequence) {
        return new AimRotationProcessor.CombatAttackSnapshot(1, entityId, false, rotationSequence, 3,
                new SimpleCollisionBox(0, 0, 0, 1, 2, 1), new double[]{1.62});
    }
}
