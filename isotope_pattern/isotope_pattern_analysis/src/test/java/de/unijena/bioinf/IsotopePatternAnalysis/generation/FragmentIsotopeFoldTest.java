package de.unijena.bioinf.IsotopePatternAnalysis.generation;

import de.unijena.bioinf.ChemistryBase.chem.Ionization;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.Normalization;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleMutableSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code simulateFragmentPatternWithImperfectFilter} predicts a FRAGMENT's isotope pattern in MS/MS, where the
 * pattern is not the fragment's own but a fold of the fragment against the loss.
 *
 * <p>Fragmentation happens after isolation, so every transmitted precursor isotopologue fragments. A precursor at
 * +k splits into a fragment at +i and a loss at +(k-i), and because the two formulas share no atoms their isotopic
 * states are independent - so with {@code M[i][j] = P(fragment=+i) * P(loss=+j)} the precursor's +k abundance is the
 * anti-diagonal sum over {@code i+j=k}, and the fragment's observed pattern is the marginal over j once each
 * anti-diagonal has been constrained to the MEASURED precursor intensity. That constraint IS the transmission
 * correction; nothing further may be scaled on top of it.
 *
 * <p>These tests pin the properties that make the result usable, including two that were violated: contributions
 * from precursor isotopologues beyond the measured pattern leaked in unconstrained, and an anti-diagonal that no
 * formula can produce divided by zero.
 */
public class FragmentIsotopeFoldTest {

    private static final Ionization PROTON = PrecursorIonType.fromString("[M+H]+").getIonization();

    private static SimpleSpectrum theoretical(String formula, int peaks) {
        FastIsotopePatternGenerator generator = new FastIsotopePatternGenerator(Normalization.Sum(1d));
        generator.setMaximalNumberOfPeaks(peaks);
        generator.setMinimalProbabilityThreshold(0d);
        return generator.simulatePattern(MolecularFormula.parseOrThrow(formula), PROTON);
    }

    private static SimpleSpectrum fold(SimpleSpectrum precursor, String fragment, String loss) {
        return new FragmentIsotopeGenerator().simulateFragmentPatternWithImperfectFilter(
                precursor, MolecularFormula.parseOrThrow(fragment), MolecularFormula.parseOrThrow(loss), PROTON);
    }

    private static double[] ratios(SimpleSpectrum spectrum) {
        double[] out = new double[spectrum.size()];
        for (int k = 0; k < out.length; ++k) out[k] = spectrum.getIntensityAt(k) / spectrum.getIntensityAt(0);
        return out;
    }

    /**
     * The identity case, and the one that validates the whole construction: hand it a precursor pattern that is
     * exactly what the precursor formula predicts - i.e. a window that transmitted everything faithfully - and the
     * folded fragment pattern must come back as the fragment's own theoretical pattern.
     */
    @Test
    public void anUnattenuatedPrecursorReproducesTheFragmentsOwnPattern() {
        // the precursor window must reach well beyond the offsets being compared, or the conditioning tested in
        // theTopOffsetIsConditionedOnTheLossStayingLight applies and the ratios are legitimately suppressed
        SimpleSpectrum precursor = theoretical("C20H30N2O4", 5);
        SimpleSpectrum folded = fold(precursor, "C12H18NO2", "C8H12NO2");
        double[] expected = ratios(theoretical("C12H18NO2", 5));
        double[] actual = ratios(folded);
        assertTrue(actual.length >= 3);
        for (int k = 1; k < 3; ++k)
            assertEquals(expected[k], actual[k], 0.02 * expected[k] + 1e-6,
                    "with faithful transmission the fold must return the fragment's own pattern at +" + k);
    }

    /**
     * The fold conditions on what the window transmitted, and that is a feature rather than an artefact. With a
     * precursor pattern of n peaks, the fragment's TOP offset n-1 can only come from precursor offset n-1 with the
     * loss staying light, while the fragment's +0 peak still collects from every transmitted offset whose heavy
     * atoms all went into the loss. So the top ratio is suppressed by exactly P(loss = +0) - which is also why the
     * effective attenuation of a fragment's isotope peak depends on the LOSS, and why no per-offset scaling of the
     * fragment's own pattern can reproduce it.
     */
    @Test
    public void theTopOffsetIsConditionedOnTheLossStayingLight() {
        double[] bounded = ratios(fold(theoretical("C20H30N2O4", 3), "C12H18NO2", "C8H12NO2"));
        double[] unbounded = ratios(theoretical("C12H18NO2", 3));
        // P(loss = +0), the loss pattern normalised over itself
        FastIsotopePatternGenerator generator = new FastIsotopePatternGenerator(Normalization.Sum(1d));
        generator.setMaximalNumberOfPeaks(3);
        generator.setMinimalProbabilityThreshold(0d);
        double lossStaysLight = generator.simulatePattern(
                MolecularFormula.parseOrThrow("C8H12NO2"), PROTON).getIntensityAt(0);
        assertEquals(unbounded[2] * lossStaysLight, bounded[2], 0.02 * bounded[2],
                "the top offset must be suppressed by exactly the probability that the loss carries no heavy atom");
    }

    /**
     * The measured precursor pattern is the only thing that carries transmission, so halving its +1 peak must halve
     * the fragment's +1 peak too - and nothing else may be applied on top.
     */
    @Test
    public void attenuatingThePrecursorAttenuatesTheFragment() {
        SimpleSpectrum theory = theoretical("C20H30N2O4", 3);
        SimpleMutableSpectrum attenuated = new SimpleMutableSpectrum(theory);
        attenuated.setIntensityAt(1, theory.getIntensityAt(1) * 0.5);
        attenuated.setIntensityAt(2, theory.getIntensityAt(2) * 0.25);

        double[] faithful = ratios(fold(theory, "C12H18NO2", "C8H12NO2"));
        double[] halved = ratios(fold(new SimpleSpectrum(attenuated), "C12H18NO2", "C8H12NO2"));
        assertTrue(halved[1] < faithful[1],
                "a precursor whose +1 peak is halved must yield a fragment with a weaker +1 peak");
        assertTrue(halved[2] < faithful[2]);
    }

    /**
     * A precursor pattern of n peaks bounds the fragment to n peaks. Entries of the matrix with i+j >= n describe
     * precursor isotopologues the window never transmitted; they used to escape the rescaling entirely and reach
     * the fragment's marginal with their raw abundance.
     */
    @Test
    public void nothingLeaksInFromBeyondTheMeasuredPrecursorPattern() {
        SimpleSpectrum full = theoretical("C20H30N2O4", 3);
        // the same precursor, but only mono and +1 were measured
        SimpleMutableSpectrum shortened = new SimpleMutableSpectrum();
        shortened.addPeak(full.getPeakAt(0));
        shortened.addPeak(full.getPeakAt(1));

        SimpleSpectrum folded = fold(new SimpleSpectrum(shortened), "C12H18NO2", "C8H12NO2");
        assertTrue(folded.size() <= 2,
                "a precursor measured to +1 cannot give a fragment a +2 peak; got " + folded.size() + " peaks");

        // and the +1 peak itself must not be inflated by the untransmitted i=1,j=1 term
        double[] bounded = ratios(folded);
        double[] faithful = ratios(fold(full, "C12H18NO2", "C8H12NO2"));
        assertTrue(bounded[1] <= faithful[1] * 1.02,
                "the +1 ratio must not exceed the faithfully-transmitted one; was " + bounded[1]
                        + " against " + faithful[1]);
    }

    /** A loss too small to produce an offset must not put NaN into every fragment peak. */
    @Test
    public void anImpossibleAntiDiagonalDoesNotProduceNaN() {
        SimpleSpectrum precursor = theoretical("C20H30N2O4", 4);
        // hydrogen loss: its own pattern is essentially one peak, so the higher anti-diagonals are carried by the
        // fragment alone and some may be empty
        SimpleSpectrum folded = fold(precursor, "C20H29N2O4", "H");
        for (int k = 0; k < folded.size(); ++k) {
            assertFalse(Double.isNaN(folded.getIntensityAt(k)), "peak " + k + " is NaN");
            assertFalse(Double.isInfinite(folded.getIntensityAt(k)), "peak " + k + " is infinite");
        }
        assertTrue(folded.getIntensityAt(0) > 0);
    }

    /** The pattern must stay monotonically decreasing for a carbon-dominated fragment - a sanity check on shape. */
    @Test
    public void aCarbonDominatedFragmentPatternDecreases() {
        SimpleSpectrum folded = fold(theoretical("C20H30N2O4", 3), "C12H18NO2", "C8H12NO2");
        SimpleSpectrum normalized = Spectrums.getNormalizedSpectrum(folded, Normalization.Max(1d));
        for (int k = 1; k < normalized.size(); ++k)
            assertTrue(normalized.getIntensityAt(k) <= normalized.getIntensityAt(k - 1) + 1e-9,
                    "peak " + k + " is larger than its predecessor");
    }
}
