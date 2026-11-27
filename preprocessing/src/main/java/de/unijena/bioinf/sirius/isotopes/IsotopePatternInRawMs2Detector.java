/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schilller University.
 *
 *  This library is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Lesser General Public
 *  License as published by the Free Software Foundation; either
 *  version 3 of the License, or (at your option) any later version.
 *
 *  This library is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Lesser General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ChemistryBase.chem.Element;
import de.unijena.bioinf.ChemistryBase.chem.FormulaConstraints;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PeriodicTable;
import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MS2MassDeviation;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.Whiteset;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleMutableSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.elementdetection.DetectedFormulaConstraints;
import de.unijena.bioinf.sirius.peakprocessor.UnmergedSpectrumProcessor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides, for every peak of every unmerged MS2 scan, whether it is an isotope peak of another peak in the same
 * scan, whether it is certainly not, or whether the two readings are too close to separate.
 *
 * <h2>Why this runs before merging</h2>
 * A peak's identity as an isotope rests entirely on its distance to another peak, and merging destroys exactly
 * that distance. Peaks within the merge window are replaced by one intensity-weighted peak, and the two
 * competing readings at a nominal +1 spacing - a 13C isotope at +1.003355 and a fragment carrying one more
 * hydrogen at +1.007825 - are 4.5 mDa apart. Averaging them yields a mass that fits neither. Measured on
 * 455,737 compounds: of the isotope calls the previous post-merge detector made, only 26% sat at a clean 13C
 * step, 43% sat between the two positions, and 18% sat exactly on the hydrogen position with no isotope peak
 * present at all. Distances also have to be taken WITHIN one scan, because a pair's calibration error largely
 * cancels in a difference: the measured scatter of a separation is 0.93 ppm at the median, while single masses
 * drift several ppm between scans.
 *
 * <h2>How a peak is judged</h2>
 * The measured separation is compared against two sets of positions and assigned to whichever is closer:
 * <ul>
 *   <li>the isotope steps that can actually determine an unresolved peak's position ({@link #PLUS_ONE_STEP},
 *       {@link #PLUS_TWO_STEPS_STANDALONE}, {@link #PLUS_TWO_STEPS_CHAINED}). Deliberately NOT every isotope the alphabet permits: 17O and 2H are 28x and
 *       94x weaker per atom than 13C and can never carry a detectable +1 peak, yet 2H sits 2.9 mDa above the
 *       13C position and its inclusion is what widens the window far enough to swallow a hydrogen-differing
 *       fragment;</li>
 *   <li>{@link #FRAGMENT_DIFFERENCES_PLUS_ONE} and {@link #FRAGMENT_DIFFERENCES_PLUS_TWO}, the mass differences that really occur between two fragments of one
 *       molecule. Without them a fragment pair sitting near an isotope step is read as an isotope, which
 *       destroys a real peak - the expensive error.</li>
 * </ul>
 * There are TWO windows, because admission and decision are different questions. A peak within
 * {@link #ADMISSION_DEVIATION} of an isotope step is admitted as a possible isotope peak; only one within the
 * narrower {@link #STEP_DEVIATION}, and outside that same narrow window around every competing fragment
 * difference, is decided to be one. Everything in between is left {@link RawMs2IsotopeFlags.Flag#AMBIGUOUS} rather
 * than guessed at, because the fragmentation tree can do better with the candidate formula in hand. Only the
 * decision window needs mass to be an unambiguous predictor; the admission window may be wide, and has to be,
 * since a library whose own step scatter approaches the narrow window would otherwise have most of its genuine
 * isotope peaks discarded before anything downstream could see them.
 *
 * <h2>Two further constraints</h2>
 * A +2 peak is only considered once a +1 peak has been accepted for the same monoisotopic partner, since a
 * pattern has no gaps - EXCEPT when the +2 separation matches a chlorine, bromine or sulphur step. Those peaks
 * carry 32%, 97% and 4.5% of the monoisotopic intensity respectively, so a halogenated fragment's +2 peak is
 * routinely visible while its +1 peak sits below the noise floor: measured, 31% of all visible halogen +2
 * patterns have no visible +1 peak, so demanding one would discard a third of the strongest isotope peaks there
 * are. And an isotope peak cannot be more intense than its formula permits, which bounds the +1 peak at roughly
 * (carbon count x 1.08%) of the monoisotopic peak; the carbon count is unknown here, but it cannot exceed
 * mass/12, which gives a bound usable without any formula. That bound is applied loosely - only a gross
 * violation vetoes - because MS2 isotope intensities are distorted by the ion filter ahead of the collision
 * cell and a weak peak's height is unreliable.
 *
 * <h2>The guard rail</h2>
 * Isotope transmission is decided by the isolation window and therefore holds for the whole measurement: if the
 * intense peaks do not carry isotope partners, no single peak should be read as an isotope however well its mass
 * fits. So after every peak has been judged, the share of the most intense peaks carrying an isotope or
 * ambiguous verdict is compared against {@link #CONTAMINATION_THRESHOLD}, and if it falls short every verdict is
 * discarded. The pool is taken across the whole measurement rather than per scan, because a high collision
 * energy can leave a scan with no intense peak at all. Ambiguous peaks count towards the share: a tie is weak
 * evidence about one peak but perfectly good evidence about the isolation window.
 *
 * <p>This replaces the post-merge detection that used to run inside the MS2 isotope plugin.
 */
public class IsotopePatternInRawMs2Detector implements UnmergedSpectrumProcessor {

    /** 13C - 12C. The only +1 species that can determine where an unresolved +1 peak sits. */
    public static final double PLUS_ONE_STEP = 1.0033548378;

    /**
     * The +2 steps that can determine a peak's position, with the ones that may appear WITHOUT a +1 peak first.
     * 34S/37Cl/81Br belong to a single heavy atom and reach 4.5%/32%/97% of the monoisotopic peak; 13C2 and 18O
     * are second-order or rare and stay below ~1%, so they are only credible as the continuation of a pattern.
     */
    public static final double[] PLUS_TWO_STEPS_STANDALONE = {1.9957959855, 1.9970499425, 1.9979533800};
    public static final double[] PLUS_TWO_STEPS_CHAINED = {2.0042449156, 2.0067096756};

    /**
     * Mass differences that occur between two fragments of the same molecule near a nominal 1 or 2 Da spacing,
     * as the competing explanation for a candidate isotope peak. Distilled from fragmentation trees of a large
     * reference corpus and restricted to differences frequent enough to be established chemistry.
     *
     * <p>ONLY THE COMMON ONES, and that restriction is a correctness condition rather than a simplification.
     * Measured over 3.3 million real fragment pairs, the three +1 differences below are 89% of all of them and
     * they sit 19.3, 8.1 and 4.5 mDa from the 13C step - none can be mistaken for it. Everything nearer than
     * 2 mDa is rare: 170 differences sharing 4.9% of the pairs, the largest 2.0%, the rest below 0.7%.
     *
     * <p>A rare neighbour does not merely add precision, it CAPTURES genuine isotope peaks. Real 13C steps come
     * in systematically low - measured on precursor isotope peaks, which cannot be fragments, the median offset
     * is -0.24 to -0.56 mDa in every library except the best-calibrated one - so they land nearer to a constant
     * sitting 0.7 mDa below 13C than to 13C itself. Inspecting spectra the guard had rejected showed exactly
     * that: base peaks whose partners matched their formula's expected 13C ratio to within a few percent were
     * being assigned to a difference occurring in 0.12% of pairs, ranked 27th of 999.
     *
     * <p>Several of those near neighbours are not real chemistry at all. They entered the corpus table because
     * the previous detector misannotated isotope peaks as fragments, so including them encodes that error - and
     * with one of them present the isotope reading can never win anywhere.
     */
    public static final double[] FRAGMENT_DIFFERENCES_PLUS_ONE = {
            0.984016,   // +O-HN   10.6% of all ~1 Da pairs, 19.3 mDa below the 13C step
            0.995249,   // +N-CH   20.8%,  8.1 mDa below
            1.007825,   // +H      57.6%,  4.5 mDa above - a normal loss and its radical counterpart
    };
    /**
     * The same, at +2: these four are 94% of all ~2 Da fragment pairs. The dropped entries include
     * {@code +F-HO} at 0.13 mDa from the 34S step and {@code +CH2O-N2} at 0.17 mDa from 18O, which would take
     * those isotope peaks for the same reason.
     */
    public static final double[] FRAGMENT_DIFFERENCES_PLUS_TWO = {
            1.990500,   // +N2-C2H2  2.3%
            1.991841,   // +O-N      3.1%
            2.003074,   // +N-C     11.2%
            2.015650,   // +H2      77.3%, the +2 counterpart of the hydrogen case
    };

    /**
     * The window a peak may sit in around an isotope step, as a {@link Deviation} so that the absolute tolerance
     * never collapses at low mass - {@code Deviation(ppm)} floors it at the value for m/z 200, and without that
     * floor a peak at m/z 145 gets +-0.85 mDa, which rejects textbook isotope peaks.
     *
     * <p>5 ppm is the largest value that keeps mass an UNAMBIGUOUS predictor over the usual fragment range, and
     * that ceiling is set by the hydrogen difference. After restricting the competing differences to the common
     * ones, the nearest neighbour of the 13C step is +H, 4.47 mDa above it; two equal windows centred on the two
     * stay disjoint only while the half-width is under 2.235 mDa. With the m/z 200 floor that means at most
     * 11.18 ppm for peaks below m/z 200, and above it a fixed ppm stays disjoint only up to m/z = 2235 / ppm - so
     * 5 ppm holds to m/z 447, while 8 ppm would already have the two windows touching at m/z 279.
     *
     * <p>What it costs is measured, on precursor isotope peaks (which cannot be fragments, so the population is
     * unbiased): 5 ppm admits 94% of genuine isotope steps in the best-calibrated library, 93% in enveda, 85% in
     * massbank and 66% in gnps - the last being a property of that library's own 4.5 ppm scatter rather than of
     * this choice. Perfect recall is not the aim; an unambiguous verdict is.
     */
    public static final double STEP_PPM = 5.0;
    public static final Deviation STEP_DEVIATION = new Deviation(STEP_PPM);

    /**
     * The window inside which a peak is ADMITTED as a possible isotope peak, as opposed to
     * {@link #STEP_DEVIATION}, inside which it is decided to be one. Deliberately wider, because the two windows
     * answer different questions and only the narrow one needs mass to be unambiguous: a peak between the two is
     * reported {@link RawMs2IsotopeFlags.Flag#AMBIGUOUS}, which leaves the choice to the fragmentation tree while
     * still counting as evidence for the guard rail.
     *
     * <p>Without this split the narrow window governs admission too, and then the badly calibrated libraries lose
     * roughly half of their genuine isotope peaks before the guard rail ever sees them - measured on their most
     * intense peaks, the median absolute deviation from the 13C step is 0.055 mDa in the best-calibrated library
     * but 0.70 mDa in gnps and 1.06 mDa in massbank, against a 5 ppm half-width of only 1.0 mDa at m/z 200. The
     * guard then closes on measurements that plainly did transmit isotopes.
     *
     * <p>10 ppm is where widening stops paying. Measured over the corpus, the share of a scan's most intense
     * peaks found to carry a partner rises from 65% to 75% (enveda), 34% to 41% (gnps) and 34% to 39% (massbank)
     * on going from 5 to 10 ppm, while the guard's premise - carrying peaks ranking above non-carrying ones -
     * holds equally often or better. Beyond 10 ppm the chance pairings on weak peaks grow faster than the real
     * partners on strong ones and the separation degrades in every library.
     */
    public static final double ADMISSION_PPM = 10.0;
    public static final Deviation ADMISSION_DEVIATION = new Deviation(ADMISSION_PPM);

    /** How many of the most intense peaks the guard rail inspects, pooled over the whole measurement. */
    public static final int PEAKS_TO_JUDGE = 5;

    /** Fewer candidates than this and the guard rail demands unanimity instead of a share. */
    public static final int MIN_PEAKS_TO_JUDGE = 2;

    /**
     * Share of the inspected peaks that must carry an isotope partner. At this value at least two of the five
     * inspected peaks have to agree, which is the point: a single weak coincidence must not speak for the whole
     * measurement, because one cannot plausibly see an isotope peak on one peak and on none of the peaks above
     * it. A looser 0.2 lets one peak in five decide, and while that measures slightly better in aggregate
     * (retaining 27% of true detections at an 8.2% false-positive rate against 22% at 6.2% here) it admits
     * exactly that implausible case. Both points sit on the same measured frontier, so the more defensible one is
     * taken.
     *
     * <p>A REJECTED ALTERNATIVE, recorded so it is not tried again. Isotope visibility ought to be monotone in
     * intensity - one cannot see an isotope peak on a small peak but not on a large one - which suggests a much
     * more elegant rule: take the most intense peak with no partner, and revoke every verdict on a peak weaker
     * than some fraction of it. Measured against an independent isotope class and a decidable
     * not-an-isotope class, that rule is DOMINATED by this one at every slack factor from 2 to 50, whether peaks
     * are ordered by intensity or by intensity x mass: at an equal false-positive rate of ~8% it retains 12% of
     * true detections where the share below retains 27%.
     *
     * <p>The reason is that the premise holds for TRANSMISSION but not for the observable. A +1 peak's height is
     * the peak's intensity times its carbon count times 1.08%, so a strong low-carbon fragment can show a smaller
     * isotope peak than a weak carbon-rich one, and many peaks in a genuinely contaminated spectrum have no
     * visible partner for reasons of noise floor, carbon count or overlap. The strongest partner-less peak is
     * therefore not a usable proxy for the transmission threshold, and the floor it sets removes verdicts on weak
     * peaks while the false positives - real fragment pairs that happen to sit a neutron apart - occur at every
     * intensity. Asking instead what share of the intense peaks collectively carry partners is a population
     * statistic, and it survives that per-peak variation.
     */
    public static final double CONTAMINATION_THRESHOLD = 0.4;

    /**
     * Slack on the highest +1 intensity ratio credible without knowing the formula. A +1 peak is about
     * (carbon count x 1.08%) of its monoisotopic peak and the carbon count cannot exceed mass/12. That maximum
     * is itself loose - a CHNO fragment carries roughly mass/14 to mass/18 carbons - and the measured MS2
     * distortion at +1 is a median ratio of 1.014 with a typical scatter of 16%, so a factor of 2 leaves every
     * real +1 peak far inside the bound. The previous value of 5 put the bound above 1 from m/z 222 upwards,
     * which made it inert for most fragments of interest.
     */
    public static final double INTENSITY_BOUND_SLACK = 2.0;
    private static final double PLUS_ONE_RATIO_PER_CARBON = 0.010816;

    /**
     * Highest +2 intensity ratio credible without knowing the formula. Unlike carbon, a halogen count cannot
     * be bounded by mass in any useful way (bromine at m/z 300 allows three atoms), and the three standalone
     * steps are not separable at 5 ppm above ~250 Da, so this has to be absolute. Br2 predicts 1.95 and
     * measured +2 ratios run about 14% high, so 2.2 is a real pattern. A nonsense filter only: a real
     * fragment pair on a halogen step whose upper peak is up to 2.5x stronger still passes, and catching it
     * would need the +4 peak, which this detector does not look for.
     */
    public static final double PLUS_TWO_INTENSITY_CAP = 2.5;

    /**
     * The +2 cap when chlorine but not bromine is possible: three chlorines predict 0.96, four would need a
     * fragment far larger than the ones that show such patterns.
     *
     * <p>The cap follows the heavy elements the compound may contain, because the three standalone steps lie
     * within the decision window of each other and only the intensity separates them: 34S adds about 4.5% of the
     * monoisotopic peak per atom, 37Cl 32% and 81Br 97%. Measured over 7,529 reference compounds, a +2 peak far more
     * intense than any element of its precursor allows was the commonest wrong isotope verdict - real fragment pairs
     * whose mass difference happens to sit on the sulphur or chlorine step - and with the possible elements known,
     * this cap and {@link #PLUS_TWO_INTENSITY_CAP_SULPHUR} would have kept back 731 of 2,111 such peaks, 97 of the
     * 122 above 5% of their scan's base peak, while costing 12 isotope peaks the precursor's formula supports. That
     * estimate assumes the element detection is right; it was not measured with real detections.
     *
     * @see #standalonePlusTwoCap(ProcessedInput)
     */
    public static final double PLUS_TWO_INTENSITY_CAP_CHLORINE = 1.0;

    /**
     * The +2 cap when neither chlorine nor bromine is possible, which leaves sulphur. Only 34S can put a peak on the
     * standalone step - 13C2 sits 11 mDa above it - and it adds about 4.4% per sulphur, independent of mass: of
     * 14,699 CHNOPS reference formulas 99% carry at most two sulphurs (0.089), the most carry five. 0.15 covers
     * three sulphurs, or two with room for the scatter of MS/MS isotope intensities.
     */
    public static final double PLUS_TWO_INTENSITY_CAP_SULPHUR = 0.15;

    /**
     * Highest ratio of a 13C2 or 18O peak to the +1 peak of the same pattern. 13C2 goes with the square of the 13C
     * probability, so even at 60 carbons the +2 peak stays near 0.35 of the +1 peak, and 18O adds little. Measured
     * on +2 peaks removed at these steps: the ones the precursor's formula rules out sat at a median 1.35 times their
     * +1 peak, the ones it supports at 0.05, and this cap rejects 87% of the former.
     */
    public static final double CHAINED_PLUS_TWO_TO_PLUS_ONE_CAP = 0.5;

    /**
     * The +2 cap for the standalone steps, from the heavy elements this compound may contain.
     *
     * <p>What is possible is known before this detector runs: the formula constraints the MS1 element detection
     * left, a formula given with the input, and the formula whiteset from database, library or user. When none of
     * them carries information - MS/MS-only data without a whiteset, where the alphabet is just the fallback - the
     * cap stays at {@link #PLUS_TWO_INTENSITY_CAP}, since chlorine and bromine may still enter later through the
     * bottom-up search, which runs on the spectrum this detector produces.
     */
    public static double standalonePlusTwoCap(ProcessedInput input) {
        final Set<Element> possible = new HashSet<>();
        boolean informed = false;
        final FormulaConstraints constraints = input.getAnnotationOrNull(FormulaConstraints.class);
        if (constraints != null) {
            possible.addAll(constraints.getChemicalAlphabet().getElements());
            informed = constraints instanceof DetectedFormulaConstraints detected && detected.detectionPerformed;
        }
        final Whiteset whiteset = input.getAnnotationOrNull(Whiteset.class);
        if (whiteset != null && !whiteset.isEmpty()) {
            informed = true;
            for (MolecularFormula formula : whiteset.getNeutralFormulas()) possible.addAll(formula.elements());
            for (MolecularFormula formula : whiteset.getMeasuredFormulas()) possible.addAll(formula.elements());
            for (MolecularFormula formula : whiteset.getEnforcedNeutralFormulas()) possible.addAll(formula.elements());
        }
        final MolecularFormula given = input.getOriginalInput() == null ? null : input.getOriginalInput().getMolecularFormula();
        if (given != null) {
            informed = true;
            possible.addAll(given.elements());
        }
        final PeriodicTable table = PeriodicTable.getInstance();
        if (!informed || possible.contains(table.getByName("Br"))) return PLUS_TWO_INTENSITY_CAP;
        if (possible.contains(table.getByName("Cl"))) return PLUS_TWO_INTENSITY_CAP_CHLORINE;
        return PLUS_TWO_INTENSITY_CAP_SULPHUR;
    }

    @Override
    public void process(ProcessedInput input, MutableMs2Experiment experiment) {
        // Detection itself is shared by FILTER and SCORE: both need to know which peaks are isotopes, and they
        // differ only in what happens to the DOUBTFUL ones afterwards - FILTER leaves them alone, SCORE hands
        // them to the tree. Only IGNORE skips the work.
        if (input.getAnnotationOrDefault(IsotopeMs2Settings.class).value == IsotopeMs2Settings.Strategy.IGNORE)
            return;
        if (experiment.getMs2Spectra().isEmpty()) return;

        final RawMs2IsotopeFlags result = new RawMs2IsotopeFlags();
        double globalBasePeak = 0d;
        for (MutableMs2Spectrum spectrum : experiment.getMs2Spectra())
            globalBasePeak = Math.max(globalBasePeak, Spectrums.getMaximalIntensity(spectrum));
        if (globalBasePeak <= 0) return;

        // guard-rail evidence pooled over the whole measurement, not per scan: a high collision energy can leave
        // an individual scan with no intense peak at all, and the isolation window is a property of the
        // measurement rather than of one scan
        final List<GuardRailPeak> evidence = new ArrayList<>();
        final double standaloneCap = standalonePlusTwoCap(input);
        final Deviation deviation = input.getAnnotationOrDefault(MS2MassDeviation.class).allowedMassDeviation;
        for (MutableMs2Spectrum spectrum : experiment.getMs2Spectra()) {
            final SimpleMutableSpectrum byMass = new SimpleMutableSpectrum(spectrum);
            Spectrums.sortSpectrumByMass(byMass);
            if (byMass.size() < 2) continue;
            result.setScanFlags(spectrum, judgeScan(byMass, experiment.getIonMass(), deviation,
                    globalBasePeak, standaloneCap, evidence));
        }

        result.setIsotopesTransmitted(guardRail(evidence));
        input.setAnnotation(RawMs2IsotopeFlags.class, result);
    }

    /** True when the most intense peaks of the measurement carry isotope partners often enough. */
    private boolean guardRail(List<GuardRailPeak> evidence) {
        if (evidence.isEmpty()) return false;
        evidence.sort((a, b) -> Double.compare(b.relativeIntensity, a.relativeIntensity));
        final int inspected = Math.min(PEAKS_TO_JUDGE, evidence.size());
        int carrying = 0;
        for (int k = 0; k < inspected; ++k) if (evidence.get(k).carriesPartner) ++carrying;
        if (inspected < MIN_PEAKS_TO_JUDGE) return carrying == inspected;
        return carrying / (double) inspected >= CONTAMINATION_THRESHOLD;
    }

    /** One peak's contribution to the guard rail: how intense it is, and whether it carried an isotope partner. */
    private static final class GuardRailPeak {
        final double relativeIntensity;
        final boolean carriesPartner;

        GuardRailPeak(double relativeIntensity, boolean carriesPartner) {
            this.relativeIntensity = relativeIntensity;
            this.carriesPartner = carriesPartner;
        }
    }

    /**
     * Judges one scan's peaks pairwise and collects its intense peaks as guard-rail evidence. No per-peak
     * revocation happens here: the only cross-peak rule is the guard rail over the whole measurement, see
     * {@link #CONTAMINATION_THRESHOLD} for why the monotone-in-intensity alternative was rejected.
     */
    private RawMs2IsotopeFlags.ScanFlags judgeScan(SimpleMutableSpectrum byMass, double precursorMass,
                                                   Deviation deviation, double globalBasePeak,
                                                   double standaloneCap, List<GuardRailPeak> evidence) {
        final int size = byMass.size();
        final double[] masses = new double[size];
        final RawMs2IsotopeFlags.Flag[] flags = new RawMs2IsotopeFlags.Flag[size];
        final double[] monoisotopic = new double[size];
        final int[] offsets = new int[size];
        for (int k = 0; k < size; ++k) {
            masses[k] = byMass.getMzAt(k);
            flags[k] = RawMs2IsotopeFlags.Flag.NONE;
            monoisotopic[k] = Double.NaN;
        }
        final boolean[] carriesPartner = new boolean[size];

        for (int mono = 0; mono < size; ++mono) {
            final double monoMass = masses[mono];
            final double monoIntensity = byMass.getIntensityAt(mono);
            if (monoIntensity <= 0) continue;
            // A peak already judged a definite isotope peak is not a fragment, so it has no isotopologues of its
            // own: anything above it belongs to the pattern of the peak IT belongs to. Letting it anchor a
            // pattern truncates the real one and produces an annotation keyed on a peak that is about to be
            // deleted. Concretely, with a +1 peak on the neutron step and a +2 peak a couple of mDa off 13C2,
            // that +2 is the same couple of mDa off 13C measured from the +1 peak, so the later anchor overwrote
            // the earlier one and the true monoisotopic peak kept a two-peak pattern instead of three.
            // Peaks judged AMBIGUOUS still anchor, because they may well be fragments carrying their own
            // isotopes - that is exactly what makes them ambiguous.
            // Monoisotopic peaks are visited in ascending mass order, so a peak claimed by a lower one is
            // already flagged by the time it is reached here.
            if (flags[mono] == RawMs2IsotopeFlags.Flag.ISOTOPE) continue;
            boolean plusOneAccepted = false;
            double plusOneIntensity = 0d;
            for (int upper = mono + 1; upper < size; ++upper) {
                final double separation = masses[upper] - monoMass;
                if (separation > 2.02) break;
                final int nominal = (int) Math.round(separation);
                if (nominal < 1 || nominal > 2) continue;
                final RawMs2IsotopeFlags.Flag flag = judgePair(separation, masses[upper], nominal,
                        byMass.getIntensityAt(upper) / monoIntensity,
                        plusOneAccepted ? byMass.getIntensityAt(upper) / plusOneIntensity : Double.NaN,
                        plusOneAccepted, standaloneCap);
                if (flag == RawMs2IsotopeFlags.Flag.NONE) continue;
                carriesPartner[mono] = true;
                if (nominal == 1) {
                    plusOneAccepted = true;
                    plusOneIntensity = Math.max(plusOneIntensity, byMass.getIntensityAt(upper));
                }
                // a peak may fit several partners; a definite verdict is never downgraded to an ambiguous one
                if (flags[upper] == RawMs2IsotopeFlags.Flag.ISOTOPE) continue;
                flags[upper] = flag;
                monoisotopic[upper] = monoMass;
                offsets[upper] = nominal;
            }
        }

        // a peak that is itself an isotope peak of a stronger peak says nothing about the isolation window, and
        // neither does the precursor; counting them would let the isotope peaks argue against their own existence
        for (int k = 0; k < size; ++k) {
            if (flags[k] != RawMs2IsotopeFlags.Flag.NONE) {
                final int partner = Arrays.binarySearch(masses, monoisotopic[k]);
                if (partner >= 0 && byMass.getIntensityAt(partner) > byMass.getIntensityAt(k)) continue;
            }
            if (deviation.inErrorWindow(precursorMass, masses[k])) continue;
            evidence.add(new GuardRailPeak(byMass.getIntensityAt(k) / globalBasePeak, carriesPartner[k]));
        }
        return new RawMs2IsotopeFlags.ScanFlags(masses, flags, monoisotopic, offsets);
    }

    /** The per-pair verdict: nearest reading wins, near-ties are left to the tree. */
    private RawMs2IsotopeFlags.Flag judgePair(double separation, double upperMass, int nominal,
                                              double intensityRatio, double ratioToPlusOne,
                                              boolean plusOneAccepted, double standaloneCap) {
        final double tolerance = STEP_DEVIATION.absoluteFor(upperMass);
        final double admission = ADMISSION_DEVIATION.absoluteFor(upperMass);
        double bestIsotope = Double.POSITIVE_INFINITY;
        boolean chained = false;
        if (nominal == 1) {
            bestIsotope = Math.abs(separation - PLUS_ONE_STEP);
        } else {
            for (double step : PLUS_TWO_STEPS_STANDALONE)
                bestIsotope = Math.min(bestIsotope, Math.abs(separation - step));
            if (plusOneAccepted) {
                // a second-order or rare +2 species is only credible as the continuation of a pattern
                for (double step : PLUS_TWO_STEPS_CHAINED) {
                    final double distance = Math.abs(separation - step);
                    if (distance < bestIsotope) {
                        bestIsotope = distance;
                        chained = true;
                    }
                }
            }
        }
        if (bestIsotope > admission) return RawMs2IsotopeFlags.Flag.NONE;

        // an isotope peak cannot exceed the intensity its formula permits. The formula is unknown here, but the
        // carbon count cannot exceed mass/12, and no formula below ~1100 Da puts a +1 peak above its
        // monoisotopic peak, so the +1 bound is additionally capped at 1. At +2 only an absolute cap is possible.
        if (nominal == 1) {
            final double bound = Math.min(1d, upperMass / 12d * PLUS_ONE_RATIO_PER_CARBON * INTENSITY_BOUND_SLACK);
            if (intensityRatio > bound) return RawMs2IsotopeFlags.Flag.NONE;
        } else if (chained) {
            // a 13C2 or 18O peak goes with the +1 peak below it and stays well under it
            if (ratioToPlusOne > CHAINED_PLUS_TWO_TO_PLUS_ONE_CAP) return RawMs2IsotopeFlags.Flag.NONE;
        } else if (intensityRatio > standaloneCap) {
            // the cap follows the heavy elements this compound may contain, with or without a +1 peak below
            return RawMs2IsotopeFlags.Flag.NONE;
        }

        // Inside the admission window but outside the decision window: possible, not established. Saying ISOTOPE
        // here would be the expensive error, since a wider window no longer separates the 13C step from a
        // fragment carrying one more hydrogen.
        if (bestIsotope > tolerance) return RawMs2IsotopeFlags.Flag.AMBIGUOUS;

        // The competing readings get the SAME window as the decision, centred on themselves. Below the mass where
        // the two windows start to touch this decides outright; above it they overlap and a peak inside both is
        // left undecided, which is the honest verdict there.
        double bestFragment = Double.POSITIVE_INFINITY;
        for (double difference : nominal == 1 ? FRAGMENT_DIFFERENCES_PLUS_ONE : FRAGMENT_DIFFERENCES_PLUS_TWO)
            bestFragment = Math.min(bestFragment, Math.abs(separation - difference));

        if (bestFragment <= tolerance) return RawMs2IsotopeFlags.Flag.AMBIGUOUS;
        return RawMs2IsotopeFlags.Flag.ISOTOPE;
    }

    /**
     * How far a separation lies from the nearest isotope step this detector accepts at that nominal offset. Beyond
     * +2 there is no step list, so the distance to that many 13C steps is taken.
     */
    public static double distanceToIsotopeStep(double separation, int offset) {
        if (offset == 1) return Math.abs(separation - PLUS_ONE_STEP);
        if (offset != 2) return Math.abs(separation - offset * PLUS_ONE_STEP);
        double best = Double.POSITIVE_INFINITY;
        for (double step : PLUS_TWO_STEPS_STANDALONE) best = Math.min(best, Math.abs(separation - step));
        for (double step : PLUS_TWO_STEPS_CHAINED) best = Math.min(best, Math.abs(separation - step));
        return best;
    }

    /** Whether this separation matches a +2 step that may appear without a +1 peak (chlorine, bromine, sulphur). */
    public static boolean isStandalonePlusTwo(double separation, double upperMass) {
        final double tolerance = STEP_DEVIATION.absoluteFor(upperMass);
        return Arrays.stream(PLUS_TWO_STEPS_STANDALONE).anyMatch(step -> Math.abs(separation - step) <= tolerance);
    }
}
