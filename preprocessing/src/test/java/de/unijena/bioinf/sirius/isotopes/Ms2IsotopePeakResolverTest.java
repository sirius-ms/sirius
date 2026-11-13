package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MS2MassDeviation;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.sirius.Ms2Preprocessor;
import de.unijena.bioinf.sirius.PeakAnnotation;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        String peaks = input.getMergedPeaks().stream()
                .map(p -> String.format("%.4f", p.getMass())).collect(Collectors.joining(", "));
        String patterns = input.getMergedPeaks().stream()
                .filter(p -> !AnnotatedIsotopePattern.on(input, p).isEmpty())
                .map(p -> String.format("%.4f -> [%s]", p.getMass(), AnnotatedIsotopePattern.on(input, p).stream()
                        .map(m -> String.format("+%d at %.4f%s", m.getOffset(), m.getMass(),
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
        assertTrue(AnnotatedIsotopePattern.anyAnnotated(input), describe(input));
        List<AnnotatedIsotopePattern.Member> pattern =
                AnnotatedIsotopePattern.on(input, peakAt(input.getMergedPeaks(), chlorinePartner));
        assertEquals(1, pattern.size(), "recorded on the partner carrying more of its intensity" + describe(input));
        assertEquals(peak, pattern.get(0).getMass(), 0.0015);
        assertEquals(2, pattern.get(0).getOffset(), "with that partner's offset, not an average" + describe(input));
        assertTrue(AnnotatedIsotopePattern.on(input, peakAt(input.getMergedPeaks(), plusOnePartner)).isEmpty(),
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
        assertTrue(AnnotatedIsotopePattern.anyAnnotated(input), describe(input));
        // the merged monoisotopic peak takes the mass of either scan, 300.100 or 300.098
        ProcessedPeak monoPeak = peakAt(input.getMergedPeaks(), mono - 0.001);
        assertNotNull(monoPeak, describe(input));
        List<AnnotatedIsotopePattern.Member> pattern = AnnotatedIsotopePattern.on(input, monoPeak);
        assertEquals(2, pattern.size(), describe(input));
        assertEquals(plusOne, pattern.get(0).getMass(), 0.0015);
        assertEquals(1, pattern.get(0).getOffset());
        assertEquals(plusTwo, pattern.get(1).getMass(), 0.0015);
        assertEquals(2, pattern.get(1).getOffset(), "+1 of a +1 is +2" + describe(input));
    }

    /**
     * The noise filter runs after the resolver and removes weak peaks - isotope peaks above all - then re-indexes
     * the rest. An ambiguous member removed that way kept its old index, which by then belonged to another peak:
     * the isotope node took that peak's colour, here the precursor's.
     */
    @Test
    public void anAmbiguousMemberRemovedAsNoiseIsNoLongerReferenced() {
        double mono = 800.40;
        // between the 13C step and +H, so ambiguous; and below the 0.5% noise threshold
        double undecidable = (C13 + HYDROGEN) / 2;
        ProcessedInput input = preprocess(null, scan(mono, 25.0, mono + undecidable, 0.3));
        assertNull(peakAt(input.getMergedPeaks(), mono + undecidable), "the noise filter removes it" + describe(input));
        List<AnnotatedIsotopePattern.Member> pattern =
                AnnotatedIsotopePattern.on(input, peakAt(input.getMergedPeaks(), mono));
        assertEquals(1, pattern.size(), "the pattern keeps it" + describe(input));
        assertFalse(pattern.get(0).isAmbiguous(),
                "but as a peak with no place in the spectrum, not as a reference to whichever peak inherited its index"
                        + describe(input));
    }

    /** Every peak id an annotation holds must point at a peak of the mass it recorded. */
    @Test
    public void everyAnnotatedPeakIdPointsAtItsOwnPeak() {
        double mono = 800.40, undecidable = (C13 + HYDROGEN) / 2;
        ProcessedInput input = preprocess(null, scan(mono, 25.0, mono + undecidable, 0.3, 500.20, 30.0, 500.20 + undecidable, 3.0));
        PeakAnnotation<ExtractedMs2IsotopePattern> annotation = input.getPeakAnnotations().get(ExtractedMs2IsotopePattern.class);
        assertNotNull(annotation, describe(input));
        for (ProcessedPeak peak : input.getMergedPeaks()) {
            ExtractedMs2IsotopePattern pattern = annotation.get(peak);
            if (pattern == null) continue;
            for (int k = 0; k < pattern.size(); ++k) {
                if (pattern.getPeakId(k) < 0) continue;
                assertEquals(pattern.getPattern().getMzAt(k), input.getMergedPeaks().get(pattern.getPeakId(k)).getMass(),
                        1e-9, "peak id " + pattern.getPeakId(k) + describe(input));
            }
        }
    }

    /**
     * Recalibration clones the ProcessedInput and builds its graph from the clone. The patterns have to be on the
     * clone's own peaks, with peak ids that resolve in the clone.
     */
    @Test
    public void aCloneCarriesThePatternsOnItsOwnPeaks() {
        double mono = 300.10;
        ProcessedInput input = preprocess(null, scan(mono, 100.0, mono + C13, 12.0, 800.40, 25.0, 800.40 + (C13 + HYDROGEN) / 2, 9.0));
        ProcessedInput clone = input.clone();
        for (int k = 0; k < input.getMergedPeaks().size(); ++k) {
            List<AnnotatedIsotopePattern.Member> original = AnnotatedIsotopePattern.on(input, input.getMergedPeaks().get(k));
            List<AnnotatedIsotopePattern.Member> cloned = AnnotatedIsotopePattern.on(clone, clone.getMergedPeaks().get(k));
            assertEquals(original.size(), cloned.size(), "peak " + k + describe(input));
            for (int m = 0; m < original.size(); ++m) {
                assertEquals(original.get(m).getMass(), cloned.get(m).getMass(), 0d);
                assertEquals(original.get(m).isAmbiguous(), cloned.get(m).isAmbiguous());
                if (cloned.get(m).isAmbiguous())
                    assertTrue(clone.getMergedPeaks().contains(cloned.get(m).getRetainedPeak()),
                            "an ambiguous member must resolve to the clone's own peak");
            }
        }
        assertTrue(AnnotatedIsotopePattern.anyAnnotated(clone), describe(clone));
    }

    @Test
    public void filterAnnotatesNoPattern() {
        double mono = 300.10;
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(PRECURSOR);
        experiment.getMs2Spectra().add(scan(mono, 100.0, mono + C13, 12.0));
        experiment.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.FILTER));
        ProcessedInput input = new Ms2Preprocessor().preprocess(experiment);
        assertNull(peakAt(input.getMergedPeaks(), mono + C13), "FILTER still removes the certain isotope peak");
        assertFalse(AnnotatedIsotopePattern.anyAnnotated(input), "but nothing reads a pattern under FILTER");
    }

    private static void assertOneMemberPerOffset(Double ms2Ppm) {
        double mono = 600.30;
        ProcessedInput input = preprocess(ms2Ppm, scan(mono, 100.0, mono + C13, 8.0, mono + HYDROGEN, 6.0));
        assertTrue(AnnotatedIsotopePattern.anyAnnotated(input), describe(input));
        ProcessedPeak monoPeak = peakAt(input.getMergedPeaks(), mono);
        assertNotNull(monoPeak, describe(input));
        Map<Integer, Long> membersPerOffset = AnnotatedIsotopePattern.on(input, monoPeak).stream()
                .collect(Collectors.groupingBy(AnnotatedIsotopePattern.Member::getOffset, Collectors.counting()));
        assertTrue(membersPerOffset.values().stream().allMatch(n -> n == 1),
                "members per offset " + membersPerOffset + describe(input));
    }
}
