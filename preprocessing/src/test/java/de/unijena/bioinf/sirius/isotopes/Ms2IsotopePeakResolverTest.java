package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MS2MassDeviation;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.sirius.Ms2Preprocessor;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How {@link Ms2IsotopePeakResolver} turns the per-scan verdicts into patterns on the merged peaks, in the cases
 * where the scans, or the peaks within one scan, do not tell a single consistent story.
 */
public class Ms2IsotopePeakResolverTest {

    private static final double C13 = 1.0033548378;
    private static final double HYDROGEN = 1.00782503207;
    private static final double CL37 = 1.9970499425;
    private static final double PRECURSOR = 900.0;

    private static MutableMs2Spectrum scan(double... mzIntensity) {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(PRECURSOR);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.setMsLevel(2);
        // strong peaks that all carry a 13C partner, so the guard rail accepts the measurement as one that
        // transmitted isotopes
        double[] contamination = {
                200.05, 100.0, 200.05 + C13, 9.0,
                180.04, 90.0, 180.04 + C13, 7.0,
                150.03, 80.0, 150.03 + C13, 5.0,
                PRECURSOR, 50.0,
        };
        for (double[] peaks : new double[][]{contamination, mzIntensity})
            for (int k = 0; k < peaks.length; k += 2) spectrum.addPeak(peaks[k], peaks[k + 1]);
        return spectrum;
    }

    /** @param ms2Ppm the MS2 tolerance, or null for the shipped default */
    private static ProcessedInput preprocess(Double ms2Ppm, MutableMs2Spectrum... scans) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(PRECURSOR);
        experiment.getMs2Spectra().addAll(Arrays.asList(scans));
        experiment.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        if (ms2Ppm != null)
            experiment.setAnnotation(MS2MassDeviation.class, new MS2MassDeviation(
                    new Deviation(ms2Ppm), new Deviation(ms2Ppm), new Deviation(ms2Ppm / 2)));
        return new Ms2Preprocessor().preprocess(experiment);
    }

    private static ProcessedPeak peakAt(List<ProcessedPeak> peaks, double mass) {
        return peaks.stream().filter(p -> Math.abs(p.getMass() - mass) < 0.0015).findFirst().orElse(null);
    }

    /** the merged peaks and the patterns on them, for assertion messages */
    private static String describe(ProcessedInput input) {
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        String peaks = input.getMergedPeaks().stream()
                .map(p -> String.format("%.4f", p.getMass())).collect(Collectors.joining(", "));
        String patterns = candidates == null ? "none" : candidates.getPatterns().entrySet().stream()
                .map(e -> String.format("%.4f%s -> [%s]", e.getKey().getMass(),
                        input.getMergedPeaks().contains(e.getKey()) ? "" : " (removed)",
                        e.getValue().stream().map(m -> String.format("+%d at %.4f%s", m.getOffset(), m.getMass(),
                                m.isAmbiguous() ? " ambiguous" : "")).collect(Collectors.joining(", "))))
                .collect(Collectors.joining("; "));
        return "\nmerged peaks: " + peaks + "\npatterns: " + patterns;
    }

    /**
     * Above m/z ~447 the admission window is wide enough to take both a 13C peak and a fragment one hydrogen up
     * as +1 of the same peak, the first as certain and the second as ambiguous. At the default tolerance the
     * merger keeps only the stronger of two peaks that close within one scan, so the question never reaches the
     * resolver. Below 5 ppm the merge window (twice the tolerance) no longer covers the 4.5 mDa between them,
     * and both arrive.
     */
    @Test
    public void aPatternHasOneMemberPerOffsetAtDefaultTolerance() {
        assertOneMemberPerOffset(null);
    }

    @Test
    public void aPatternHasOneMemberPerOffsetAtTightTolerance() {
        assertOneMemberPerOffset(3.0);
    }

    /**
     * One peak, certainly an isotope peak in both scans, but of different partners: +1 of one peak in the first
     * scan, the 37Cl +2 of another in the second. Averaging the two partner masses lands between them, on no
     * peak at all, and the peak then stayed in the spectrum as a fragment - under FILTER too.
     */
    @Test
    public void aPeakWithDifferentPartnersPerScanGoesToTheHeavierOne() {
        double peak = 301.10;
        double plusOnePartner = peak - C13, chlorinePartner = peak - CL37;
        ProcessedInput input = preprocess(null,
                scan(plusOnePartner, 100.0, peak, 10.0),
                scan(chlorinePartner, 100.0, peak, 30.0));
        assertNull(peakAt(input.getMergedPeaks(), peak),
                "every scan calls it a certain isotope peak, so it must leave the spectrum" + describe(input));
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, describe(input));
        List<Ms2IsotopePatternCandidates.Member> pattern =
                candidates.getPattern(peakAt(input.getMergedPeaks(), chlorinePartner));
        assertEquals(1, pattern.size(), "recorded on the partner carrying more of its intensity" + describe(input));
        assertEquals(peak, pattern.get(0).getMass(), 0.0015);
        assertEquals(2, pattern.get(0).getOffset(), "with that partner's offset, not an average" + describe(input));
        assertTrue(candidates.getPattern(peakAt(input.getMergedPeaks(), plusOnePartner)).isEmpty(),
                "and on that partner only" + describe(input));
    }

    /**
     * A peak can be ambiguous in one scan, where it may anchor a pattern of its own, and certain in another, whose
     * stronger intensity makes it a certain isotope peak once merged. It is then removed, and the pattern it
     * anchored was keyed on a peak no longer in the spectrum - lost to the tree. That pattern belongs one step
     * further down, to the partner of the removed peak, at the summed offset.
     */
    @Test
    public void aRemovedPeakHandsItsPatternToItsOwnPartner() {
        double mono = 300.10, plusOne = mono + C13, plusTwo = plusOne + C13;
        ProcessedInput input = preprocess(null,
                // a clean +1, and strong: the certain verdict carries the intensity majority after merging
                scan(mono, 100.0, plusOne, 20.0),
                // the monoisotopic peak 2 mDa off, so +1 is only ambiguous here and may anchor the +2
                scan(mono - 0.002, 100.0, plusOne, 5.0, plusTwo, 1.0));
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, describe(input));
        for (ProcessedPeak key : candidates.getPatterns().keySet())
            assertTrue(input.getMergedPeaks().contains(key),
                    "a pattern keyed on a removed peak is invisible to the tree" + describe(input));
        // the merged monoisotopic peak takes the mass of either scan, 300.100 or 300.098
        ProcessedPeak monoPeak = peakAt(input.getMergedPeaks(), mono - 0.001);
        assertNotNull(monoPeak, describe(input));
        List<Ms2IsotopePatternCandidates.Member> pattern = candidates.getPattern(monoPeak);
        assertEquals(2, pattern.size(), describe(input));
        assertEquals(plusOne, pattern.get(0).getMass(), 0.0015);
        assertEquals(1, pattern.get(0).getOffset());
        assertEquals(plusTwo, pattern.get(1).getMass(), 0.0015);
        assertEquals(2, pattern.get(1).getOffset(), "+1 of a +1 is +2" + describe(input));
    }

    private static void assertOneMemberPerOffset(Double ms2Ppm) {
        double mono = 600.30;
        ProcessedInput input = preprocess(ms2Ppm, scan(mono, 100.0, mono + C13, 8.0, mono + HYDROGEN, 6.0));
        Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        assertNotNull(candidates, describe(input));
        ProcessedPeak monoPeak = peakAt(input.getMergedPeaks(), mono);
        assertNotNull(monoPeak, describe(input));
        Map<Integer, Long> membersPerOffset = candidates.getPattern(monoPeak).stream()
                .collect(Collectors.groupingBy(Ms2IsotopePatternCandidates.Member::getOffset, Collectors.counting()));
        assertTrue(membersPerOffset.values().stream().allMatch(n -> n == 1),
                "members per offset " + membersPerOffset + describe(input));
    }
}
