package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.FormulaConstraints;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.Whiteset;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.elementdetection.DetectedFormulaConstraints;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * How intense a +2 isotope peak may be depends on which heavy element produces it - 34S adds about 4.5% per atom,
 * 37Cl 32% and 81Br 97% - and the three steps lie within the detector's mass window of each other, so only the
 * intensity can tell them apart. The elements a compound may contain are known before the detector runs, from the
 * MS1 element detection, a given formula or the formula whiteset; when none of them says anything, the bound stays
 * as permissive as bromine requires.
 *
 * <p>Measured over 7,529 reference compounds: a +2 peak far more intense than any possible element allows was the
 * commonest wrong isotope verdict, most of them real fragment pairs whose mass difference happens to sit on the
 * sulphur or chlorine step.
 */
public class PlusTwoIntensityBoundTest {

    private static final double C13 = 1.0033548378;
    private static final double CL37 = 1.9970499425;
    private static final double C13_TWICE = 2 * C13;

    /** a measurement that transmitted isotopes, plus one pair under test */
    private static MutableMs2Spectrum scanWith(double... peaks) {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.addPeak(200.0, 100.0);
        spectrum.addPeak(200.0 + C13, 12.0);
        spectrum.addPeak(180.0, 60.0);
        spectrum.addPeak(180.0 + C13, 7.0);
        spectrum.addPeak(150.0, 40.0);
        spectrum.addPeak(150.0 + C13, 5.0);
        spectrum.addPeak(120.0, 30.0);
        spectrum.addPeak(120.0 + C13, 3.5);
        for (int k = 0; k < peaks.length; k += 2) spectrum.addPeak(peaks[k], peaks[k + 1]);
        return spectrum;
    }

    /**
     * @param alphabet          the formula constraints preprocessing ended up with, or null for none at all
     * @param detectionPerformed whether MS1 element detection produced them
     * @param whitesetFormula   a formula in the whiteset, or null for an empty one
     */
    private static RawMs2IsotopeFlags run(MutableMs2Spectrum spectrum, String alphabet, boolean detectionPerformed,
                                          String whitesetFormula) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(300.0);
        experiment.getMs2Spectra().add(spectrum);
        ProcessedInput input = new ProcessedInput(experiment, experiment);
        input.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.FILTER));
        if (alphabet != null)
            input.setAnnotation(FormulaConstraints.class,
                    new DetectedFormulaConstraints(new FormulaConstraints(alphabet), detectionPerformed));
        if (whitesetFormula != null)
            input.setAnnotation(Whiteset.class, Whiteset.ofNeutralizedFormulas(
                    Set.of(MolecularFormula.parseOrThrow(whitesetFormula)), PlusTwoIntensityBoundTest.class));
        new IsotopePatternInRawMs2Detector().process(input, experiment);
        return input.getAnnotationOrNull(RawMs2IsotopeFlags.class);
    }

    @Test
    public void whenOnlySulphurIsPossibleAChlorineSizedPlusTwoIsNoIsotope() {
        // 32% of its partner: a single chlorine, or a fragment pair - and chlorine is ruled out
        MutableMs2Spectrum spectrum = scanWith(160.0, 50.0, 160.0 + CL37, 16.0);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, run(spectrum, "CHNOPS", true, null).flagOf(spectrum, 160.0 + CL37));
    }

    @Test
    public void whenOnlySulphurIsPossibleASulphurSizedPlusTwoIsStillAnIsotope() {
        MutableMs2Spectrum spectrum = scanWith(160.0, 50.0, 160.0 + CL37, 4.0);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(spectrum, "CHNOPS", true, null).flagOf(spectrum, 160.0 + CL37));
    }

    @Test
    public void whenChlorineIsPossibleAChlorinePlusTwoIsAnIsotopeButABromineSizedOneIsNot() {
        MutableMs2Spectrum chlorine = scanWith(160.0, 50.0, 160.0 + CL37, 16.0);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(chlorine, "CHNOPSCl", true, null).flagOf(chlorine, 160.0 + CL37));
        MutableMs2Spectrum tooIntense = scanWith(160.0, 50.0, 160.0 + CL37, 75.0);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, run(tooIntense, "CHNOPSCl", true, null).flagOf(tooIntense, 160.0 + CL37),
                "1.5 times the partner needs more chlorines than a fragment of this size carries");
    }

    @Test
    public void whenBromineIsPossibleATwoBrominePlusTwoIsAnIsotope() {
        MutableMs2Spectrum spectrum = scanWith(160.0, 50.0, 160.0 + CL37, 95.0);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(spectrum, "CHNOPSBr", true, null).flagOf(spectrum, 160.0 + CL37));
    }

    @Test
    public void withoutDetectionOrWhitesetTheBoundStaysAsPermissiveAsBromineNeeds() {
        // MS/MS-only data: the fallback alphabet says nothing about halogens, which may still enter through the
        // bottom-up search later, so nothing is ruled out here
        MutableMs2Spectrum spectrum = scanWith(160.0, 50.0, 160.0 + CL37, 95.0);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(spectrum, "CHNOPS", false, null).flagOf(spectrum, 160.0 + CL37));
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(spectrum, null, false, null).flagOf(spectrum, 160.0 + CL37));
    }

    @Test
    public void aWhitesetFormulaMakesItsHalogenPossible() {
        MutableMs2Spectrum chlorine = scanWith(160.0, 50.0, 160.0 + CL37, 16.0);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE,
                run(chlorine, "CHNOPS", false, "C12H13ClN2O3S").flagOf(chlorine, 160.0 + CL37));
        MutableMs2Spectrum tooIntense = scanWith(160.0, 50.0, 160.0 + CL37, 75.0);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE,
                run(tooIntense, "CHNOPS", false, "C12H13ClN2O3S").flagOf(tooIntense, 160.0 + CL37),
                "a whiteset without bromine bounds the +2 peak like a detected alphabet does");
    }

    @Test
    public void theBoundAppliesAlsoWhenAPlusOnePeakIsPresent() {
        MutableMs2Spectrum spectrum = scanWith(160.0, 50.0, 160.0 + C13, 4.0, 160.0 + CL37, 16.0);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, run(spectrum, "CHNOPS", true, null).flagOf(spectrum, 160.0 + CL37));
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(spectrum, "CHNOPS", true, null).flagOf(spectrum, 160.0 + C13),
                "the +1 peak is unaffected");
    }

    @Test
    public void aSecondOrderCarbonPeakMustBeWellBelowThePlusOnePeak() {
        // 13C2 is the square of the 13C probability: at any realistic carbon count it stays far below the +1 peak
        MutableMs2Spectrum tooIntense = scanWith(160.0, 50.0, 160.0 + C13, 6.0, 160.0 + C13_TWICE, 5.0);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, run(tooIntense, null, false, null).flagOf(tooIntense, 160.0 + C13_TWICE),
                "five sixths of the +1 peak is no 13C2 peak");
        MutableMs2Spectrum plausible = scanWith(160.0, 50.0, 160.0 + C13, 6.0, 160.0 + C13_TWICE, 0.5);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, run(plausible, null, false, null).flagOf(plausible, 160.0 + C13_TWICE));
    }
}
