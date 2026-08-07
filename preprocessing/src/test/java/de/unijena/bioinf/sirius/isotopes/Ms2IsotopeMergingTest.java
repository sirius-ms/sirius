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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the merging phase must leave behind: peaks that are certainly isotopes are gone from the spectrum and
 * recorded on their monoisotopic partner, while peaks that could be either stay, so the fragmentation tree can
 * decide them with the candidate formula in hand.
 *
 * <p>The two cases route themselves through the graph by whether a peak still exists. A peak that is gone has no
 * colour, so its score can be credited straight to the monoisotopic fragment with no node added - there is
 * nothing left to explain. A peak that stayed keeps its colour, so the graph can offer a fragment vertex and an
 * isotope node that share it, and the tree search takes exactly one of the two.
 */
public class Ms2IsotopeMergingTest {

    private static final double C13 = 1.0033548378;
    private static final double HYDROGEN = 1.00782503207;
    /**
     * Midway between the 13C step and a hydrogen. The two are 4.5 mDa apart and the scatter of a step scales
     * with mass, so they are 7.6 sigma apart at m/z 300 but under 2 sigma by m/z 800 - which is where a peak
     * genuinely cannot be assigned and has to reach the tree undecided.
     */
    private static final double UNDECIDABLE = (C13 + HYDROGEN) / 2;

    private static ProcessedInput preprocess(boolean enabled) {
        return preprocess(enabled ? IsotopeMs2Settings.Strategy.SCORE : IsotopeMs2Settings.Strategy.IGNORE);
    }

    private static ProcessedInput preprocess(IsotopeMs2Settings.Strategy strategy) {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(900.10);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.setMsLevel(2);
        // a contaminated measurement: every intense peak carries its 13C partner
        spectrum.addPeak(900.10, 100.0);
        spectrum.addPeak(900.10 + C13, 12.0);
        spectrum.addPeak(200.05, 80.0);
        spectrum.addPeak(200.05 + C13, 9.0);
        spectrum.addPeak(180.04, 60.0);
        spectrum.addPeak(180.04 + C13, 7.0);
        spectrum.addPeak(150.03, 40.0);
        spectrum.addPeak(150.03 + C13, 5.0);
        // a real fragment one hydrogen above another peak - must survive
        spectrum.addPeak(120.02, 30.0);
        spectrum.addPeak(120.02 + HYDROGEN, 14.0);
        // a peak no mass measurement can assign at this mass - must survive, for the tree
        spectrum.addPeak(800.40, 25.0);
        spectrum.addPeak(800.40 + UNDECIDABLE, 9.0);

        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(900.10);
        experiment.getMs2Spectra().add(spectrum);
        experiment.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(strategy));
        return new Ms2Preprocessor().preprocess(experiment);
    }

    private static boolean hasPeakAt(List<ProcessedPeak> peaks, double mass) {
        return peaks.stream().anyMatch(peak -> Math.abs(peak.getMass() - mass) < 0.002);
    }

    private static ProcessedPeak peakAt(List<ProcessedPeak> peaks, double mass) {
        return peaks.stream().filter(peak -> Math.abs(peak.getMass() - mass) < 0.002).findFirst().orElse(null);
    }

    @Test
    public void certainIsotopePeaksLeaveTheSpectrum() {
        ProcessedInput input = preprocess(true);
        List<ProcessedPeak> peaks = input.getMergedPeaks();
        assertFalse(hasPeakAt(peaks, 200.05 + C13),
                "a peak at a clean neutron step, explainable no other way, is not a fragment and must be removed");
        assertTrue(hasPeakAt(peaks, 200.05), "its monoisotopic partner obviously stays");
    }

    @Test
    public void aRemovedIsotopePeakIsRecordedOnItsPartner() {
        ProcessedInput input = preprocess(true);
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, "the patterns have to survive the removal, or the evidence is simply lost");
        ProcessedPeak monoisotopic = peakAt(input.getMergedPeaks(), 200.05);
        List<Ms2IsotopePatternCandidates.Member> pattern = candidates.getPattern(monoisotopic);
        assertEquals(1, pattern.size());
        assertEquals(200.05 + C13, pattern.get(0).getMass(), 0.002);
        assertEquals(1, pattern.get(0).getOffset());
        assertFalse(pattern.get(0).isAmbiguous(),
                "a removed peak must be marked as gone, so the graph credits it for free instead of "
                        + "competing with a fragment");
    }

    @Test
    public void aFragmentOneHydrogenUpSurvives() {
        ProcessedInput input = preprocess(true);
        assertTrue(hasPeakAt(input.getMergedPeaks(), 120.02 + HYDROGEN),
                "a peak one hydrogen above another is a real fragment; deleting it would destroy information");
    }

    @Test
    public void anUndecidablePeakSurvivesAndIsOfferedToTheTree() {
        ProcessedInput input = preprocess(true);
        assertTrue(hasPeakAt(input.getMergedPeaks(), 800.40 + UNDECIDABLE),
                "a peak that could be either must keep its peak, so the tree can still explain it as a fragment");
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates);
        List<Ms2IsotopePatternCandidates.Member> pattern =
                candidates.getPattern(peakAt(input.getMergedPeaks(), 800.40));
        assertEquals(1, pattern.size(), "and it must also be offered as an isotope reading");
        assertTrue(pattern.get(0).isAmbiguous(),
                "marked ambiguous, so the graph offers both readings under one colour and the tree picks one");
        assertNotNull(pattern.get(0).getRetainedPeak());
    }

    @Test
    public void theShippedDefaultChangesNothing() {
        ProcessedInput enabled = preprocess(true);
        ProcessedInput untouched = preprocess(false);
        assertTrue(hasPeakAt(untouched.getMergedPeaks(), 200.05 + C13),
                "under the default strategy every peak reaches the tree builder exactly as before");
        assertTrue(untouched.getMergedPeaks().size() > enabled.getMergedPeaks().size(),
                "which means more peaks than when isotope handling is switched on");
    }

    /**
     * FILTER used to be dead - nothing read it, so it behaved exactly like IGNORE. It now means "detect, and
     * delete the certain ones", which is the half of SCORE that needs no fragmentation tree. These pin that the
     * two strategies agree on what leaves the spectrum, and that IGNORE still touches nothing.
     */
    @Test
    public void filterDeletesTheCertainIsotopePeaksJustAsScoreDoes() {
        List<ProcessedPeak> filtered = preprocess(IsotopeMs2Settings.Strategy.FILTER).getMergedPeaks();
        List<ProcessedPeak> scored = preprocess(IsotopeMs2Settings.Strategy.SCORE).getMergedPeaks();
        assertEquals(scored.size(), filtered.size(),
                "FILTER and SCORE must remove the same peaks; they differ only in what the tree is later told");
        assertFalse(hasPeakAt(filtered, 200.05 + C13), "a certain isotope peak must be deleted under FILTER");
        assertFalse(hasPeakAt(filtered, 180.04 + C13));
        assertFalse(hasPeakAt(filtered, 150.03 + C13));
    }

    @Test
    public void filterLeavesTheDoubtfulPeaksAlone() {
        List<ProcessedPeak> filtered = preprocess(IsotopeMs2Settings.Strategy.FILTER).getMergedPeaks();
        assertTrue(hasPeakAt(filtered, 800.40 + UNDECIDABLE),
                "a peak the mass cannot decide is not certain, so FILTER must keep it");
        assertTrue(hasPeakAt(filtered, 120.02 + HYDROGEN),
                "a fragment one hydrogen above another peak is not an isotope peak at all");
    }

    @Test
    public void ignoreStillTouchesNothing() {
        List<ProcessedPeak> ignored = preprocess(IsotopeMs2Settings.Strategy.IGNORE).getMergedPeaks();
        assertTrue(hasPeakAt(ignored, 200.05 + C13), "IGNORE must leave even a certain isotope peak in place");
        assertTrue(hasPeakAt(ignored, 800.40 + UNDECIDABLE));
        assertTrue(ignored.size() > preprocess(IsotopeMs2Settings.Strategy.FILTER).getMergedPeaks().size());
    }
}
