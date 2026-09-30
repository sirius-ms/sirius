package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.sirius.ProcessedInput;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The detector has to separate two readings that are 4.5 mDa apart: an isotope peak one neutron above its
 * partner (+1.003355) and a real fragment carrying one more hydrogen (+1.007825). That distinction is the whole
 * point of judging peaks before they are merged, since merging averages peaks within its window and leaves a
 * mass that fits neither reading.
 *
 * <p>Fragments differing by one hydrogen are not an edge case: measured over 149,542 fragments of 4,722
 * compounds, 21.7% of all explained fragments have another explained fragment exactly 1.00783 above them,
 * because a normal loss and its radical counterpart differ by exactly that.
 */
public class IsotopePatternInRawMs2DetectorTest {

    private static final double C13 = 1.0033548378;
    private static final double HYDROGEN = 1.00782503207;
    private static final double CL37 = 1.9970499425;

    /** A spectrum whose peaks all carry a 13C partner - a measurement that transmitted isotopes. */
    private static MutableMs2Spectrum contaminatedScan() {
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
        spectrum.addPeak(100.0, 20.0);
        spectrum.addPeak(100.0 + C13, 2.2);
        return spectrum;
    }

    private static RawMs2IsotopeFlags run(MutableMs2Spectrum... spectra) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(300.0);
        for (MutableMs2Spectrum spectrum : spectra) experiment.getMs2Spectra().add(spectrum);
        ProcessedInput input = new ProcessedInput(experiment, experiment);
        input.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        new IsotopePatternInRawMs2Detector().process(input, experiment);
        return input.getAnnotationOrNull(RawMs2IsotopeFlags.class);
    }

    @Test
    public void aNeutronStepAboveAPeakIsAnIsotope() {
        MutableMs2Spectrum spectrum = contaminatedScan();
        RawMs2IsotopeFlags flags = run(spectrum);
        assertTrue(flags.isIsotopesTransmitted(),
                "every intense peak carries a partner, so the measurement transmitted isotopes");
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 200.0 + C13));
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 200.0),
                "the monoisotopic peak itself is not an isotope peak");
        assertEquals(200.0, flags.monoisotopicPartnerOf(spectrum, 200.0 + C13), 1e-9,
                "the isotope peak has to remember which peak it belongs to");
    }

    @Test
    public void aHydrogenStepAboveAPeakIsNotAnIsotope() {
        MutableMs2Spectrum spectrum = contaminatedScan();
        // the radical counterpart of a loss: a REAL fragment, an order of magnitude stronger than the 13C peak
        // it shares a nominal spacing with
        spectrum.addPeak(200.0 + HYDROGEN, 25.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 200.0 + C13),
                "the peak one neutron up is still recognised as the isotope peak");
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 200.0 + HYDROGEN),
                "the peak one hydrogen up is a fragment and must not be taken for an isotope");
    }

    @Test
    public void anIsotopePeakTooIntenseForAnyFormulaIsRejected() {
        MutableMs2Spectrum spectrum = contaminatedScan();
        // at m/z 100 a fragment holds at most 8 carbons, so its 13C peak cannot exceed ~9% of it - a peak at 150%
        // of its supposed partner is impossible whatever the formula
        spectrum.addPeak(50.0, 10.0);
        spectrum.addPeak(50.0 + C13, 15.0);
        RawMs2IsotopeFlags flags = run(spectrum);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 50.0 + C13),
                "an isotope peak more intense than its own monoisotopic peak breaks the abundance bound");
    }

    @Test
    public void aChlorineStepIsAcceptedWithoutAPrecedingPeak() {
        MutableMs2Spectrum spectrum = contaminatedScan();
        // a chlorinated fragment whose 13C peak sits below the noise floor while its 37Cl peak is at 32%: giving
        // up on it would discard the strongest isotope peaks there are (measured: 31% of visible halogen +2
        // patterns have no visible +1 peak)
        spectrum.addPeak(160.0, 50.0);
        spectrum.addPeak(160.0 + CL37, 16.0);
        RawMs2IsotopeFlags flags = run(spectrum);
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 160.0 + CL37),
                "a halogen +2 peak may stand alone, without a +1 peak below it");
    }

    @Test
    public void aSecondOrderCarbonStepNeedsThePeakBelowIt() {
        MutableMs2Spectrum spectrum = contaminatedScan();
        // two 13C substitutions land at +2.006710, but that peak is weaker than the +1 peak by construction, so
        // it is only credible as the continuation of a pattern - never on its own
        spectrum.addPeak(170.0, 50.0);
        spectrum.addPeak(170.0 + 2.0067096756, 4.0);
        RawMs2IsotopeFlags flags = run(spectrum);
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 170.0 + 2.0067096756),
                "a 13C2 peak without a 13C peak below it is not a pattern");
    }

    @Test
    public void aSeparationBetweenTwoReadingsIsLeftToTheTree() {
        // Both readings get the same 5 ppm window centred on themselves, and the hydrogen sits 4.47 mDa above the
        // 13C step, so there are two crossover masses. From m/z 447 the two windows touch and a peak MIDWAY
        // between them falls inside both - undecidable. Only from m/z 894 does the hydrogen window reach the 13C
        // position itself, so below that an exact 13C peak is still decided. This spectrum is at m/z 600, between
        // the two crossings, where both verdicts must appear.
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(700.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.addPeak(600.0, 100.0);
        spectrum.addPeak(600.0 + C13, 30.0);
        spectrum.addPeak(590.0, 60.0);
        spectrum.addPeak(590.0 + C13, 18.0);
        spectrum.addPeak(580.0, 40.0);
        // midway between the two readings: inside both windows at this mass
        spectrum.addPeak(580.0 + (C13 + HYDROGEN) / 2, 12.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertEquals(RawMs2IsotopeFlags.Flag.AMBIGUOUS, flags.flagOf(spectrum, 580.0 + (C13 + HYDROGEN) / 2),
                "a peak inside both windows stays undecided and is left to the tree");
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 600.0 + C13),
                "while a peak on the 13C step is still decided at this mass - the hydrogen window only reaches "
                        + "the 13C position above m/z 894");
    }

    @Test
    public void aPeakNearButNotOnTheNeutronStepIsAdmittedAsAmbiguous() {
        // A badly calibrated library measures its 13C steps around 1 mDa off, which is outside the 5 ppm decision
        // window at low mass but well inside the 10 ppm admission window. Such a peak must not be discarded: it
        // stays undecided for the tree, and it still counts as evidence that the isolation window transmitted
        // isotopes.
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.addPeak(204.0, 100.0);
        spectrum.addPeak(204.0 + C13 + 0.0015, 12.0);
        spectrum.addPeak(180.0, 50.0);
        spectrum.addPeak(180.0 + C13 + 0.0015, 6.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertEquals(RawMs2IsotopeFlags.Flag.AMBIGUOUS, flags.flagOf(spectrum, 204.0 + C13 + 0.0015),
                "1.5 mDa off the 13C step is beyond the decision window but inside the admission window");
        assertTrue(flags.isIsotopesTransmitted(),
                "and an ambiguous verdict is perfectly good evidence about the isolation window");
    }

    @Test
    public void aPlusOnePeakTooIntenseForAnyFormulaIsNotAnIsotope() {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        // a neutron-spaced pair whose upper peak carries 80% of the lower one. At m/z 251 no formula gets past
        // 0.23 (21 carbons), and the bound with its slack is 0.45, so this is a fragment pair - one that the
        // old slack of 5 (bound 1.13) read as an isotope and FILTER then deleted
        spectrum.addPeak(250.0, 100.0);
        spectrum.addPeak(250.0 + C13, 80.0);
        // real patterns around it, so the guard rail passes and the bound is what decides
        spectrum.addPeak(200.0, 90.0);
        spectrum.addPeak(200.0 + C13, 11.0);
        spectrum.addPeak(180.0, 70.0);
        spectrum.addPeak(180.0 + C13, 8.0);
        spectrum.addPeak(150.0, 50.0);
        spectrum.addPeak(150.0 + C13, 6.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertTrue(flags.isIsotopesTransmitted());
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 250.0 + C13),
                "a +1 peak at 80% of its partner exceeds what any formula at this mass permits");
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 200.0 + C13),
                "while an ordinary 12% partner is untouched by the tightened bound");
    }

    @Test
    public void aBrominePlusTwoPeakNearlyTwiceItsPartnerIsStillAnIsotope() {
        final double BR = 1.9957959855;
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        // Br2: the +2 peak predicts 1.95x the monoisotopic one, and MS/MS transmission pushes it higher still
        spectrum.addPeak(200.0, 100.0);
        spectrum.addPeak(200.0 + BR, 190.0);
        // single bromine, ordinary ratio
        spectrum.addPeak(180.0, 90.0);
        spectrum.addPeak(180.0 + BR, 85.0);
        spectrum.addPeak(170.0, 80.0);
        spectrum.addPeak(170.0 + BR, 75.0);
        // and a pair on the bromine step where the upper peak is three times the lower: no bromine count that
        // fits in 2.02 Da of search window produces that, so it is a fragment pair
        spectrum.addPeak(150.0, 40.0);
        spectrum.addPeak(150.0 + BR, 120.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertTrue(flags.isIsotopesTransmitted());
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 200.0 + BR),
                "a Br2 pattern must survive the +2 cap");
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 180.0 + BR));
        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 150.0 + BR),
                "three times its partner is beyond any halogen pattern");
    }

    @Test
    public void aLonePartnerAmongPartnerlessIntensePeaksFailsTheGuardRail() {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        // three intense peaks without a partner, and one neutron-spaced pair far down the ranking: four peaks
        // are inspected and one carries, which is below CONTAMINATION_THRESHOLD, so the guard rail discards
        // every verdict. That is the population rule; there is deliberately no per-peak "weaker than the
        // strongest partner-less peak" revocation, see the CONTAMINATION_THRESHOLD javadoc.
        spectrum.addPeak(200.0, 100.0);
        spectrum.addPeak(180.0, 60.0);
        spectrum.addPeak(150.0, 40.0);
        spectrum.addPeak(90.0, 4.0);
        spectrum.addPeak(90.0 + C13, 0.4);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertEquals(RawMs2IsotopeFlags.Flag.NONE, flags.flagOf(spectrum, 90.0 + C13),
                "one carrying peak among four inspected is below the contamination threshold");
        assertFalse(flags.isIsotopesTransmitted(),
                "and with the guard rail failed, the measurement transmitted no isotopes");
    }

    @Test
    public void aPartnerOnAStrongPeakStandsEvenIfWeakerPeaksHaveNone() {
        MutableMs2Spectrum spectrum = new MutableMs2Spectrum();
        spectrum.setPrecursorMz(300.0);
        spectrum.setCollisionEnergy(CollisionEnergy.none());
        spectrum.addPeak(200.0, 100.0);
        spectrum.addPeak(200.0 + C13, 12.0);
        spectrum.addPeak(180.0, 90.0);
        spectrum.addPeak(180.0 + C13, 10.0);
        // weaker peaks without partners are expected: their isotope peaks simply fall below the noise floor, and
        // they must not be allowed to veto the partners of the peaks above them
        spectrum.addPeak(120.0, 8.0);
        spectrum.addPeak(100.0, 5.0);
        RawMs2IsotopeFlags flags = run(spectrum);

        assertTrue(flags.isIsotopesTransmitted());
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 200.0 + C13),
                "the strongest peaks carry their partners, so the window plainly transmitted isotopes");
        assertEquals(RawMs2IsotopeFlags.Flag.ISOTOPE, flags.flagOf(spectrum, 180.0 + C13));
    }

    private static ProcessedInput detectUnder(IsotopeMs2Settings.Strategy strategy) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setIonMass(300.0);
        experiment.getMs2Spectra().add(contaminatedScan());
        if (strategy != null) experiment.setAnnotation(IsotopeMs2Settings.class, new IsotopeMs2Settings(strategy));
        ProcessedInput input = new ProcessedInput(experiment, experiment);
        new IsotopePatternInRawMs2Detector().process(input, experiment);
        return input;
    }

    @Test
    public void onlyIgnoreLeavesEverythingUntouched() {
        assertNull(detectUnder(IsotopeMs2Settings.Strategy.IGNORE).getAnnotationOrNull(RawMs2IsotopeFlags.class),
                "IGNORE must not touch anything");
        // FILTER and SCORE share the detection; they differ only in what happens to the doubtful peaks later
        assertNotNull(detectUnder(IsotopeMs2Settings.Strategy.FILTER).getAnnotationOrNull(RawMs2IsotopeFlags.class),
                "FILTER needs the verdicts too - it deletes the certain isotope peaks");
        assertNotNull(detectUnder(IsotopeMs2Settings.Strategy.SCORE).getAnnotationOrNull(RawMs2IsotopeFlags.class));
    }

    @Test
    public void theShippedDefaultIsFilter() {
        // IGNORE until the mechanism was measured to help, then briefly SCORE, and now FILTER. Measured on 2,960
        // compounds of a co-isolation-heavy library: IGNORE 77.8% top-1 formula accuracy, FILTER 81.7%, SCORE
        // 81.1%. Deleting the isotope peaks the detector is sure of is what earns the +3.9; scoring the doubtful
        // ones on top hands 0.6 of it back and produces 15 more regressions for the same number of improvements.
        assertEquals(IsotopeMs2Settings.Strategy.FILTER, new IsotopeMs2Settings().value);
        // the default must still engage the DETECTOR - FILTER needs the verdicts in order to delete anything
        assertNotNull(detectUnder(null).getAnnotationOrNull(RawMs2IsotopeFlags.class),
                "with no annotation set, the default must still engage the detector");
    }
}
