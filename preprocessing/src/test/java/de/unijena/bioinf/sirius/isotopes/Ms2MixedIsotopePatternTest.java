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
 * A pattern may be MIXED: one of its peaks decided outright, another left ambiguous. That happens routinely,
 * because the two verdicts are reached per peak and a pattern's peaks are measured independently - the +1 peak
 * can sit exactly on the 13C step while the +2 peak is a couple of mDa out, or the other way round.
 *
 * <p>The requirement is that the WHOLE pattern reaches the tree, not the decided part of it. Both members must be
 * recorded on the monoisotopic peak, in ascending mass order, each carrying its own routing: the decided one with
 * no peak left in the spectrum, the ambiguous one still owning its merged peak. Dropping either member would
 * silently shorten the pattern, and pattern length is what the isotope scoring accumulates over.
 *
 * <p>Both orders are tested separately, because they take different paths through the graph stage: a decided peak
 * BEFORE an ambiguous one can be credited to the monoisotopic fragment directly, while a decided peak AFTER an
 * ambiguous one has to attach to that ambiguous peak's isotope edge.
 */
public class Ms2MixedIsotopePatternTest {

    private static final double C13 = 1.0033548378;
    /** 37Cl - 35Cl: a +2 step that stands on its own, so it needs no +1 peak below it to be credible. */
    private static final double CL37 = 1.9970499425;
    /** 13C2, a second-order +2 step - only considered once a +1 peak has been accepted. */
    private static final double C13_TWICE = 2.0067096756;

    /**
     * Enough to leave the 5 ppm decision window but stay inside the 10 ppm admission window. At m/z ~300 the
     * decision half-width is about 1.5 mDa and the admission half-width about 3.0 mDa, so 2.2 mDa is
     * comfortably between the two and the verdict must come out ambiguous.
     */
    private static final double OFF_STEP = 0.0022;

    /**
     * A contaminated measurement whose most intense peaks all carry partners, so the guard rail opens, plus one
     * mono peak whose pattern is mixed. {@code ambiguousFirst} switches which member of that pattern is the
     * undecided one.
     */
    private static ProcessedInput preprocess(boolean ambiguousFirst) {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(400.20);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.setMsLevel(2);

        // context: intense peaks with clean patterns, so the measurement is judged to transmit isotopes
        spectrum.addPeak(400.20, 100.0);
        spectrum.addPeak(400.20 + C13, 14.0);
        spectrum.addPeak(250.10, 70.0);
        spectrum.addPeak(250.10 + C13, 9.0);
        spectrum.addPeak(220.08, 55.0);
        spectrum.addPeak(220.08 + C13, 7.0);

        // the mixed pattern
        spectrum.addPeak(300.15, 90.0);
        if (ambiguousFirst) {
            // +1 a little off the neutron step - undecidable; +2 exactly on a chlorine step - decided
            spectrum.addPeak(300.15 + C13 + OFF_STEP, 11.0);
            spectrum.addPeak(300.15 + CL37, 30.0);
        } else {
            // +1 exactly on the neutron step - decided; +2 a little off 13C2 - undecidable
            spectrum.addPeak(300.15 + C13, 11.0);
            spectrum.addPeak(300.15 + C13_TWICE + OFF_STEP, 2.0);
        }

        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(400.20);
        experiment.getMs2Spectra().add(spectrum);
        experiment.setAnnotation(IsotopeMs2Settings.class,
                new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        return new Ms2Preprocessor().preprocess(experiment);
    }

    private static ProcessedPeak peakAt(List<ProcessedPeak> peaks, double mass) {
        return peaks.stream().filter(peak -> Math.abs(peak.getMass() - mass) < 0.002).findFirst().orElse(null);
    }

    private static boolean hasPeakAt(List<ProcessedPeak> peaks, double mass) {
        return peakAt(peaks, mass) != null;
    }

    private static List<Ms2IsotopePatternCandidates.Member> mixedPattern(ProcessedInput input) {
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, "the guard rail has to open on a measurement this plainly contaminated");
        ProcessedPeak monoisotopic = peakAt(input.getMergedPeaks(), 300.15);
        assertNotNull(monoisotopic, "the monoisotopic peak is a fragment and must never be removed");
        return candidates.getPattern(monoisotopic);
    }

    @Test
    public void aDecidedPeakFollowedByAnAmbiguousOneKeepsBothMembers() {
        ProcessedInput input = preprocess(false);
        List<Ms2IsotopePatternCandidates.Member> pattern = mixedPattern(input);
        assertEquals(2, pattern.size(),
                "the pattern is two peaks long; recording only the decided one shortens it silently");
        assertEquals(1, pattern.get(0).getOffset(), "members come in ascending mass order");
        assertEquals(2, pattern.get(1).getOffset());
        assertFalse(pattern.get(0).isAmbiguous(), "the +1 peak sits exactly on the neutron step");
        assertTrue(pattern.get(1).isAmbiguous(), "the +2 peak is 2.2 mDa out, which no mass test can decide");
    }

    @Test
    public void anAmbiguousPeakFollowedByADecidedOneKeepsBothMembers() {
        ProcessedInput input = preprocess(true);
        List<Ms2IsotopePatternCandidates.Member> pattern = mixedPattern(input);
        assertEquals(2, pattern.size(),
                "a decided peak ABOVE an ambiguous one must not be lost - it is the stronger evidence of the two");
        assertEquals(1, pattern.get(0).getOffset());
        assertEquals(2, pattern.get(1).getOffset());
        assertTrue(pattern.get(0).isAmbiguous(), "the +1 peak is 2.2 mDa off the neutron step");
        assertFalse(pattern.get(1).isAmbiguous(), "the +2 peak sits exactly on a chlorine step");
    }

    @Test
    public void onlyTheDecidedMemberLeavesTheSpectrum() {
        ProcessedInput input = preprocess(false);
        List<ProcessedPeak> peaks = input.getMergedPeaks();
        assertFalse(hasPeakAt(peaks, 300.15 + C13),
                "a decided isotope peak is not a fragment, so it must not stay and be explained as one");
        assertTrue(hasPeakAt(peaks, 300.15 + C13_TWICE + OFF_STEP),
                "the ambiguous peak keeps its colour, or the tree gets no chance to call it a fragment");
    }

    @Test
    public void theAmbiguousMemberSurvivesInTheOtherOrderToo() {
        ProcessedInput input = preprocess(true);
        List<ProcessedPeak> peaks = input.getMergedPeaks();
        assertTrue(hasPeakAt(peaks, 300.15 + C13 + OFF_STEP), "the undecided +1 peak has to reach the tree");
        assertFalse(hasPeakAt(peaks, 300.15 + CL37), "while the decided +2 peak is removed");
    }

    @Test
    public void theRetainedPeakOfAnAmbiguousMemberIsTheActualMergedPeak() {
        // the graph stage looks the member's peak up by index, so it has to be the object still in the list -
        // a stale copy would point the isotope node at the wrong colour
        ProcessedInput input = preprocess(false);
        List<Ms2IsotopePatternCandidates.Member> pattern = mixedPattern(input);
        ProcessedPeak retained = pattern.get(1).getRetainedPeak();
        assertNotNull(retained);
        assertTrue(input.getMergedPeaks().stream().anyMatch(peak -> peak == retained),
                "the member must reference the peak that is still in the merged list");
        assertEquals(retained, input.getMergedPeaks().get(retained.getIndex()),
                "and its stored index must address it, since that index becomes the isotope node's peak id");
    }
}
