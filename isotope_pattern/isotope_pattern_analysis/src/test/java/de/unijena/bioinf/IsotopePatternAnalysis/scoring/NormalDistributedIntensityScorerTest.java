package de.unijena.bioinf.IsotopePatternAnalysis.scoring;

import de.unijena.bioinf.ChemistryBase.ms.Normalization;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleMutableSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.IsotopePatternAnalysis.IsotopicIntensitySettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The two sigmas of {@link NormalDistributedIntensityScorer} do NOT scale the score of a well-matched peak - they
 * set how badly a peak may match and still score positively. That distinction decides which way to move them, and
 * it is easy to get backwards, so it is pinned here.
 *
 * <p>With LOGODDS on, the density prefactor cancels between the term and its reference and the per-peak score is
 * {@code (sigmaRef^2 - delta^2) / (2*(sigmaA^2 + m^2*sigmaR^2))} with {@code sigmaRef = 2*m*sigmaR + 2*sigmaA}.
 */
public class NormalDistributedIntensityScorerTest {

    /** Shipped defaults, an MS1 calibration (isotope_pattern_analysis.auto.config). */
    private static final double MS1_SIGMA_A = 0.02, MS1_SIGMA_R = 0.08;
    /** The fitted MS/MS isotope intensity distribution the plugin uses; see IsotopePatternInMs2Plugin. */
    private static final double MS2_SIGMA_A = 0.0072, MS2_SIGMA_R = 0.216;
    /** An arbitrary TIGHT setting. Nothing runs with it; the log-odds tests below use it because its pathologies
     * are sharpest there, and those pathologies are the point of the tests. */
    private static final double TIGHT_SIGMA_A = 0.003, TIGHT_SIGMA_R = 0.35;

    /** A typical +2 fragment isotope peak: 0.87% of its own monoisotopic peak. */
    private static final double PLUS_TWO_RATIO = 0.0087;

    private static SimpleSpectrum pattern(double isotopeRatio) {
        SimpleMutableSpectrum buffer = new SimpleMutableSpectrum();
        buffer.addPeak(300.0, 1.0);
        buffer.addPeak(302.0, isotopeRatio);
        return new SimpleSpectrum(buffer);
    }

    private static double score(double measuredRatio, double theoreticalRatio, double sigmaA, double sigmaR) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        // pinned so a change to the shipped config cannot silently move the "MS1 defaults" arm of this test
        experiment.setAnnotation(IsotopicIntensitySettings.class,
                new IsotopicIntensitySettings(0.01, MS1_SIGMA_A, MS1_SIGMA_R));
        double[] scores = new double[2];
        new NormalDistributedIntensityScorer(sigmaA, sigmaR).score(
                scores, pattern(measuredRatio), pattern(theoreticalRatio), Normalization.Max(1d), experiment);
        return scores[1];
    }

    @Test
    public void theNoArgConstructorStillTakesTheSigmasFromTheSettings() {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setAnnotation(IsotopicIntensitySettings.class,
                new IsotopicIntensitySettings(0.01, MS1_SIGMA_A, MS1_SIGMA_R));
        double[] fromSettings = new double[2];
        new NormalDistributedIntensityScorer().score(fromSettings, pattern(0.05), pattern(0.06),
                Normalization.Max(1d), experiment);
        // MS1 must be untouched by the override mechanism: the no-arg scorer has to agree exactly with an
        // explicit override carrying the same numbers.
        assertEquals(score(0.05, 0.06, MS1_SIGMA_A, MS1_SIGMA_R), fromSettings[1], 1e-12,
                "the no-arg constructor must behave exactly as it did before overrides existed");
    }

    @Test
    public void aPerfectMatchScoresBetweenTwoAndFourWhateverTheSigmasAre() {
        // this is why enlarging a sigma cannot suppress a spurious isotope peak's bonus
        double[][] sigmas = {{MS1_SIGMA_A, MS1_SIGMA_R}, {TIGHT_SIGMA_A, TIGHT_SIGMA_R}, {0.05, 0.08}, {1e-4, 2.0}};
        for (double[] pair : sigmas) {
            for (double ratio : new double[]{PLUS_TWO_RATIO, 0.075, 0.5}) {
                double perfect = score(ratio, ratio, pair[0], pair[1]);
                assertTrue(perfect >= 2.0 - 1e-9 && perfect <= 4.0 + 1e-9,
                        "a perfect match scored " + perfect + " for sigmaA=" + pair[0] + ", sigmaR=" + pair[1]
                                + " at ratio " + ratio + "; the bonus is structurally bounded by [2,4]");
            }
        }
    }

    @Test
    public void theDefaultsRewardAPeakFarTooWEAKToBeTheIsotope() {
        // THE DEFECT, and it is on the downward side: with sigmaA = 0.02 the acceptance window is +-0.04, which is
        // 4.6x the entire predicted +2 ratio. A peak at a tenth of the predicted intensity - which cannot be that
        // isotopologue - is therefore rewarded as if it matched, and off-mass interlopers at +2 are precisely the
        // weak population (median 0.0045 against 0.0087 for mass-verified ones).
        double farTooWeak = score(0.1 * PLUS_TWO_RATIO, PLUS_TWO_RATIO, MS1_SIGMA_A, MS1_SIGMA_R);
        assertTrue(farTooWeak > 1.5, "with the MS1 defaults a peak at 10% of the predicted +2 intensity still "
                + "scores " + farTooWeak);
    }

    @Test
    public void aTighterSigmaRejectsWhatTheDefaultsReward() {
        assertTrue(score(0.1 * PLUS_TWO_RATIO, PLUS_TWO_RATIO, TIGHT_SIGMA_A, TIGHT_SIGMA_R) < 0,
                "a tighter sigma must score a peak at 10% of the predicted +2 intensity negatively");
        // and a peak that genuinely matches is still rewarded, so this is not a blanket suppression
        assertTrue(score(PLUS_TWO_RATIO, PLUS_TWO_RATIO, TIGHT_SIGMA_A, TIGHT_SIGMA_R) > 1.0);
        // 1.5x stays acceptable: the measured spread at +2 is >=70% relative, so it must not be rejected
        assertTrue(score(1.5 * PLUS_TWO_RATIO, PLUS_TWO_RATIO, TIGHT_SIGMA_A, TIGHT_SIGMA_R) > 0,
                "a 1.5-fold deviation is inside the measured spread and must still score positively");
    }

    @Test
    public void theTermIsStructurallyBlindToStronglyOverIntensePeaks() {
        // A LIMITATION, not a target: sigmaRef is computed from the MEASURED intensity, so an over-intense peak
        // widens its own acceptance window. Positive requires m - p < 2*m*sigmaR + 2*sigmaA, i.e.
        // m < (p + 2*sigmaA) / (1 - 2*sigmaR) - so the largest tolerated over-intensity is 1/(1-2*sigmaR), and at
        // sigmaR >= 0.5 the bound VANISHES and any over-intense peak scores positive. That is why sigmaR cannot
        // simply be set to the measured +2 spread of ~0.7, and why the exact-mass check rather than this term has
        // to catch over-intense interlopers.
        assertTrue(score(5 * PLUS_TWO_RATIO, PLUS_TWO_RATIO, TIGHT_SIGMA_A, TIGHT_SIGMA_R) > 0,
                "documented blind spot: at sigmaR = 0.35 an over-intense peak is still accepted up to ~3.3x plus "
                        + "the absolute slack");
        assertTrue(score(1000 * PLUS_TWO_RATIO, PLUS_TWO_RATIO, TIGHT_SIGMA_A, 0.5) > 0,
                "at sigmaR = 0.5 the upward bound disappears entirely");
    }

    @Test
    public void enlargingTheAbsoluteSigmaWidensTheWindowInsteadOfNarrowingIt() {
        // the inverted intuition, pinned: a LARGER sigmaA admits a peak that a smaller one rejects
        double wrongPeak = 4 * PLUS_TWO_RATIO;
        assertTrue(score(wrongPeak, PLUS_TWO_RATIO, 0.05, MS1_SIGMA_R) > 0);
        assertTrue(score(wrongPeak, PLUS_TWO_RATIO, TIGHT_SIGMA_A, MS1_SIGMA_R) < 0);
    }

    private static double penaltyScore(double measuredRatio, double theoreticalRatio) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setAnnotation(IsotopicIntensitySettings.class,
                new IsotopicIntensitySettings(0.01, MS1_SIGMA_A, MS1_SIGMA_R));
        double[] scores = new double[2];
        new NormalDistributedIntensityScorer(MS2_SIGMA_A, MS2_SIGMA_R).setPenaltyOnly(true).score(
                scores, pattern(measuredRatio), pattern(theoreticalRatio), Normalization.Max(1d), experiment);
        return scores[1];
    }

    @Test
    public void penaltyOnlyNeverRewards() {
        // the whole point: intensity may rule an assignment out, never vote it in. The positive side is the mass
        // term's job, and leaving a constant here is what cost 6.4 points of top-1 formula accuracy.
        for (double ratio : new double[]{PLUS_TWO_RATIO, 0.075, 0.5}) {
            assertEquals(0.0, penaltyScore(ratio, ratio), 1e-12, "a perfect match must score exactly zero");
            assertTrue(penaltyScore(ratio * 1.2, ratio) <= 0);
            assertTrue(penaltyScore(ratio * 0.8, ratio) <= 0);
        }
    }

    @Test
    public void penaltyOnlyIgnoresOrdinarySpreadAndScoresDownAGrossMismatch() {
        // a deviation the size of the measured spread costs a fraction of a nat...
        final double ordinary = penaltyScore(0.075 * 1.25, 0.075);
        assertTrue(ordinary > -1.0, "ordinary spread cost " + ordinary + "; scoring real isotope peaks down hard "
                + "is worse than staying silent");
        // ...while an intensity nothing like the prediction is ruled out. A +2 peak at 20x its predicted 0.87% is
        // the case this exists for. The RATIO is the assertion, so it survives a re-fit of the sigmas.
        final double gross = penaltyScore(20 * PLUS_TWO_RATIO, PLUS_TWO_RATIO);
        assertTrue(gross < -1.0, "a grossly over-intense peak must be penalised, scored " + gross);
        assertTrue(gross < 10 * ordinary, "a gross mismatch must cost far more than ordinary spread: "
                + gross + " against " + ordinary);
    }

    @Test
    public void penaltyOnlyLeavesTheDefaultFormUntouched() {
        // MS1 must be unable to reach the new branch
        assertFalse(new NormalDistributedIntensityScorer().isPenaltyOnly());
        assertFalse(new NormalDistributedIntensityScorer(MS2_SIGMA_A, MS2_SIGMA_R).isPenaltyOnly());
    }

    @Test
    public void theRelativeTermScalesWithThePeakSoAStrongPeakKeepsItsTolerance() {
        // a +1 peak at 7.5% of its mono peak has a real spread of ~30%, and must not be rejected for it
        assertTrue(score(0.075 * 1.3, 0.075, MS2_SIGMA_A, MS2_SIGMA_R) > 0,
                "a 30% deviation on a +1 peak is inside the measured spread");
        // while the same RELATIVE deviation on a peak ten times weaker is also tolerated - that is the point of
        // a proportional term, and what a purely absolute sigma cannot express
        assertTrue(score(0.0075 * 1.3, 0.0075, MS2_SIGMA_A, MS2_SIGMA_R) > 0);
    }
}
