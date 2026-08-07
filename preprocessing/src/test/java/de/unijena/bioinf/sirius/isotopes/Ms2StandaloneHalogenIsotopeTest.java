package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.sirius.Ms2Preprocessor;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A chlorine or bromine +2 peak with NO +1 peak below it. This is the normal situation rather than a corner case:
 * one chlorine's +2 peak carries 32% of the monoisotopic intensity and two carry 65%, while a seven-carbon
 * fragment's 13C peak carries under 8% - measured on the corpus, 31% of all visible halogen +2 patterns have no
 * visible +1 peak. Demanding a +1 peak first would therefore discard a third of the strongest isotope peaks there
 * are, which is why {@code PLUS_TWO_STEPS_STANDALONE} is accepted without one.
 *
 * <p>What must happen is decided by the MASS, exactly as for any other peak, and the +2 peak's own survival is not
 * the criterion:
 * <ul>
 *   <li>ON the halogen step, within the 5 ppm decision window: the peak is an isotope peak, so it is DELETED from
 *       the merged spectrum and recorded on its monoisotopic partner. Nothing has to reach the tree - the point is
 *       that the tree must not explain it as a fragment.</li>
 *   <li>OUTSIDE that window but inside the 10 ppm admission window: undecidable on mass, so the peak STAYS and the
 *       tree judges it with the candidate formula in hand.</li>
 * </ul>
 *
 * <p>The pattern keeps the gap rather than filling it. The +1 position holds no measured peak, and inventing one
 * would assert a measurement that was never made.
 */
public class Ms2StandaloneHalogenIsotopeTest {

    private static final double C13 = 1.0033548378;
    private static final double CL37 = 1.9970499425;
    private static final double BR81 = 1.9979533800;

    /**
     * The three standalone +2 steps - 34S at 1.995796, 37Cl at 1.997050, 81Br at 1.997953 - lie within 2.2 mDa of
     * each other, closer than the decision window itself at low mass. So an offset has to clear ALL THREE to come
     * out ambiguous, which means going outside the outermost one: 1.5 mDa above the bromine step is 1.5 mDa from
     * bromine, 2.4 mDa from chlorine and 3.7 mDa from sulphur, hence outside every 1.0 mDa decision window and
     * inside bromine's 2.0 mDa admission window. Nudging the chlorine step by the same amount would NOT work - it
     * would land 0.6 mDa from the bromine step and be decided as a bromine peak.
     */
    private static final double OFF_ALL_STEPS = BR81 + 0.0015;

    /**
     * A contaminated measurement whose intense peaks carry partners, plus one fragment at m/z 190 that shows only
     * a +2 peak. Below m/z 200 the {@link de.unijena.bioinf.ChemistryBase.ms.Deviation} floor fixes the decision
     * half-width at 1.0 mDa and the admission half-width at 2.0 mDa, which is what makes the offsets above
     * behave predictably.
     */
    private static ProcessedInput preprocess(double plusTwoStep) {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(320.10);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.setMsLevel(2);

        // context, so the guard rail opens on this measurement
        spectrum.addPeak(320.10, 100.0);
        spectrum.addPeak(320.10 + C13, 13.0);
        spectrum.addPeak(260.06, 70.0);
        spectrum.addPeak(260.06 + C13, 9.0);

        // the halogenated fragment: a large +2 peak and nothing at all at +1
        spectrum.addPeak(190.04, 80.0);
        spectrum.addPeak(190.04 + plusTwoStep, 52.0);

        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(320.10);
        experiment.getMs2Spectra().add(spectrum);
        experiment.setAnnotation(IsotopeMs2Settings.class,
                new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        return new Ms2Preprocessor().preprocess(experiment);
    }

    private static ProcessedPeak peakAt(List<ProcessedPeak> peaks, double mass) {
        return peaks.stream().filter(peak -> Math.abs(peak.getMass() - mass) < 0.002).findFirst().orElse(null);
    }

    private static List<Ms2IsotopePatternCandidates.Member> patternOn190(ProcessedInput input) {
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, "the guard rail has to open on a measurement this plainly contaminated");
        ProcessedPeak monoisotopic = peakAt(input.getMergedPeaks(), 190.04);
        assertNotNull(monoisotopic, "the monoisotopic peak is a fragment and must never be removed");
        return candidates.getPattern(monoisotopic);
    }

    @Test
    public void aChlorinePeakOnItsStepIsDeletedEvenWithNoPeakBelowIt() {
        ProcessedInput input = preprocess(CL37);
        assertNull(peakAt(input.getMergedPeaks(), 190.04 + CL37),
                "a peak exactly on the chlorine step is an isotope peak, so it must not stay to be explained "
                        + "as a fragment - the +1 peak's absence is expected, not disqualifying");
    }

    @Test
    public void aBrominePeakOnItsStepIsDeletedToo() {
        ProcessedInput input = preprocess(BR81);
        assertNull(peakAt(input.getMergedPeaks(), 190.04 + BR81),
                "bromine's +2 peak reaches 97% of the monoisotopic peak while its +1 peak is invisible, so this "
                        + "is the case the standalone rule exists for");
    }

    @Test
    public void theDeletedPeakIsRecordedOnItsPartnerAtOffsetTwo() {
        ProcessedInput input = preprocess(CL37);
        List<Ms2IsotopePatternCandidates.Member> pattern = patternOn190(input);
        assertEquals(1, pattern.size(), "one member - the +1 position holds no measured peak");
        assertEquals(2, pattern.get(0).getOffset(),
                "and it must be recorded at offset 2, not silently renumbered to 1: the gap is real and the "
                        + "peak's mass says +2");
        assertFalse(pattern.get(0).isAmbiguous(), "on the step, so decided");
        assertEquals(190.04 + CL37, pattern.get(0).getMass(), 1e-6,
                "the member keeps its own measured mass");
    }

    @Test
    public void aPlusTwoPeakOffEveryHalogenStepIsLeftToTheTree() {
        ProcessedInput input = preprocess(OFF_ALL_STEPS);
        assertNotNull(peakAt(input.getMergedPeaks(), 190.04 + OFF_ALL_STEPS),
                "1.5 mDa from bromine and further from chlorine and sulphur is outside the decision window, so "
                        + "mass cannot settle it and the peak has to reach the tree");
        List<Ms2IsotopePatternCandidates.Member> pattern = patternOn190(input);
        assertEquals(1, pattern.size());
        assertTrue(pattern.get(0).isAmbiguous(),
                "and it must be offered to the graph as an isotope reading as well, or the tree has only one "
                        + "of the two options to choose between");
        assertEquals(2, pattern.get(0).getOffset());
    }

    @Test
    public void theGuardStillGovernsTheStandaloneCase() {
        // an isolated pair with no supporting evidence anywhere in the measurement: the guard must close and the
        // peak must stay, however well its mass fits the chlorine step
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(320.10);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.setMsLevel(2);
        spectrum.addPeak(320.10, 100.0);
        spectrum.addPeak(260.06, 70.0);
        spectrum.addPeak(240.05, 60.0);
        spectrum.addPeak(210.03, 55.0);
        spectrum.addPeak(190.04, 8.0);
        spectrum.addPeak(190.04 + CL37, 5.0);

        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(320.10);
        experiment.getMs2Spectra().add(spectrum);
        experiment.setAnnotation(IsotopeMs2Settings.class,
                new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        ProcessedInput input = new Ms2Preprocessor().preprocess(experiment);

        assertNotNull(peakAt(input.getMergedPeaks(), 190.04 + CL37),
                "the intense peaks of this measurement carry nothing, so it transmitted no isotopes and a single "
                        + "well-fitting pair is coincidence");
    }
}
