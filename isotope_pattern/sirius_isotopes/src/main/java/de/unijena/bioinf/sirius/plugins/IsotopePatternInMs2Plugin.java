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

package de.unijena.bioinf.sirius.plugins;

import de.unijena.bioinf.ChemistryBase.algorithm.Called;
import de.unijena.bioinf.ChemistryBase.algorithm.ParameterHelper;
import de.unijena.bioinf.ChemistryBase.chem.*;
import de.unijena.bioinf.ChemistryBase.data.DataDocument;
import de.unijena.bioinf.ChemistryBase.ms.*;
import de.unijena.bioinf.ChemistryBase.ms.ft.*;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleMutableSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.SiriusPlugin;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.scoring.FragmentScorer;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.scoring.LossScorer;
import de.unijena.bioinf.IsotopePatternAnalysis.generation.FastIsotopePatternGenerator;
import de.unijena.bioinf.IsotopePatternAnalysis.generation.FragmentIsotopeGenerator;
import de.unijena.bioinf.IsotopePatternAnalysis.scoring.MassDeviationScorer;
import de.unijena.bioinf.IsotopePatternAnalysis.scoring.MassDifferenceDeviationScorer;
import de.unijena.bioinf.IsotopePatternAnalysis.scoring.NormalDistributedIntensityScorer;
import de.unijena.bioinf.IsotopePatternAnalysis.util.FixedIntensity;
import de.unijena.bioinf.IsotopePatternAnalysis.util.IntensityDependency;
import de.unijena.bioinf.ms.annotations.DataAnnotation;
import de.unijena.bioinf.sirius.MS2Peak;
import de.unijena.bioinf.sirius.PeakAnnotation;
import de.unijena.bioinf.sirius.isotopes.Ms2IsotopePatternCandidates;
import java.util.Map;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import de.unijena.bioinf.sirius.deisotope.TargetedIsotopePatternDetection;
import gnu.trove.map.hash.TIntIntHashMap;
import gnu.trove.set.hash.TIntHashSet;
import org.apache.commons.lang3.Range;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class IsotopePatternInMs2Plugin extends SiriusPlugin {

    /**
     * FLOOR on the precision the isotope hypothesis may claim for a mass STEP, in ppm - used only for this plugin's
     * chance-hit reference, never for MS1.
     *
     * <p>IT DOES NOT BIND AT THE SHIPPED DEFAULTS, and that is intended. The chance-hit bonus is
     * {@code log(window / effectiveSigma)} with
     * {@code effectiveSigma = max(massDifferenceDeviation * dependency, this)}, so with the configured 5 ppm and a
     * flat dependency the effective sigma is 5 ppm and this constant is never selected. It exists for the case
     * where {@code massDifferenceDeviation} is tightened below 2.5 ppm: at 1 ppm the bonus would otherwise reach
     * log(10/1) = 2.3 nats per peak, which is precisely the unearned reward the rest of this comment argues
     * against. An inactive safety floor, not dead code.
     *
     * <p>Differencing two peak masses cancels the instrument's systematic calibration error, so a step is far
     * more precisely measured than an absolute m/z: over 60,571 isotope peaks confirmed by an independent
     * co-occurrence oracle, the +1 step deviates from theory with sigma 1.1 ppm and no bias, and
     * halogen-dominated +2 steps match it (37Cl 1.05 ppm, 81Br 1.24 ppm) - against a ~3 ppm median absolute
     * offset corpus-wide and ~20 ppm on libraries published without recalibration.
     *
     * <p>This is intentionally NOT taken from {@code MS1MassDeviation.massDifferenceDeviation} (5 ppm by
     * default): that setting is shared with MS1 isotope scoring, and this plugin must not change MS1 results.
     *
     * <p>NOT the measured 1.1 ppm, deliberately, and the reason is what the pre-merge detector leaves behind.
     * That detector already resolves - and REMOVES - every peak sitting within its 5 ppm decision window of an
     * isotope step. So the patterns whose score still decides anything are, by construction, the ones whose mass
     * is NOT precise: peaks between the decision window and the 10 ppm admission window. Measured over 19,815
     * compounds, essentially all of the ambiguous intensity is that off-step population rather than the
     * window-overlap case above m/z 447, which contributes 0.0%. Rewarding those peaks as though they had hit a
     * 1.1 ppm target is an unearned bonus of log(10/1.1) = 2.2 nats per peak, and since the score is cumulative a
     * three-peak pattern collected 6.6 nats of it - enough to make the isotope evidence 41% of a tree's total
     * weight in the worst library. At 2.5 ppm the bonus is log(10/2.5) = 1.4 nats per peak.
     *
     * <p>That argument was followed through, and it is why this constant no longer binds: the effective sigma is
     * now the detector's own 5 ppm decision window - the precision it actually certified, rather than the
     * precision of its best-calibrated subset - giving log(10/5) = 0.69 nats per peak. That is the live value.
     */
    public static final double MS2_ISOTOPE_STEP_SIGMA_PPM = 2.5;

    /** {@link #MS2_ISOTOPE_STEP_SIGMA_PPM} as a {@link Deviation}, so it floors at m/z 200 like the two it is
     * compared against. Hoisted out of the per-peak loop. */
    private static final Deviation MS2_ISOTOPE_STEP_SIGMA = new Deviation(MS2_ISOTOPE_STEP_SIGMA_PPM);

    /**
     * Multiplier on the chance-hit log-odds, the only POSITIVE term an MS/MS isotope pattern receives.
     *
     * <p>It exists because the balance between that bonus and the mass penalties is tight, and the tightness is
     * structural rather than chosen. The bonus is log(window/sigma) = log(10/5) = 0.69 per peak and both mass
     * scorers are capped at 0, so 0.69 is the most a peak can ever score. Meanwhile {@code log(erfc)} costs 1.148
     * nats at one sigma, against 0.5 for a Gaussian log-likelihood at the same deviation - it is a two-sided tail
     * probability standing in for a likelihood, and it falls away much faster. A peak therefore has to sit within
     * about 0.38 sigma on BOTH mass terms to score positive at all, which looks severe.
     *
     * <p>IT IS NOT TOO SEVERE, AND DOUBLING IT IS MUCH WORSE. Measured on 2,960 enveda compounds against a 77.8%
     * baseline: at 1.0 top-1 formula accuracy is 81.1% (208 compounds better, 89 worse); at 2.0 it is 78.3%
     * (224 better, 187 worse). Doubling the bonus loses 85% of the gain. It does make slightly more compounds
     * better, but it more than doubles the ones it makes worse - a larger bonus simply fires more often, and the
     * extra firings are mostly wrong. Same lesson as the intensity term, reached from the other side.
     */
    public static final double MS2_ISOTOPE_CHANCE_HIT_WEIGHT = 1.0;

    /**
     * Whether an isotope peak's ABSOLUTE m/z deviation is scored, on top of its mass STEP. MS2 only.
     *
     * <p>It should not be, because the two are not independent and scoring both double-counts one error. If a
     * fragment's own mass assignment is off by delta - which is exactly what distinguishes two candidate formulas
     * competing for the same peak - then every isotope peak of that fragment is off by about delta as well, since
     * the step between them is precise to about 1 ppm. The absolute term therefore charges the same delta once per
     * pattern member, on top of the fragment's own MassDeviationVertexScorer penalty, so a candidate whose formula
     * happens to sit closer to the measured mass is rewarded (patternLength - 1) EXTRA times.
     *
     * <p>That is not a rounding detail: measured over the 89 enveda compounds this mechanism ranks worse, both
     * trees explain the SAME peaks and differ only in which fragment formula they assign, and the isotope evidence
     * backs the wrong candidate's formula 57 times against 35. Amplifying a small absolute-mass advantage is
     * precisely how that happens.
     *
     * <p>The mass STEP is the one genuinely independent quantity - differencing two peaks in one scan cancels the
     * common offset - so it is what remains when this is off.
     *
     * <p>MEASURED: turning it off is FREE, not a fix. Top-1 formula accuracy on 2,960 enveda compounds is 81.0%
     * against 81.1% with it on, MRR identical at 0.880 (211 better / 98 worse against 208 / 89). So the
     * double-counting is real but is not what drives the wrong-formula preference. Off on principle - it charges
     * one error twice for a quantity that is not independent - at no measurable cost.
     */
    public static final boolean MS2_ISOTOPE_SCORE_ABSOLUTE_MASS = false;

    /**
     * Absolute error on an MS/MS isotope peak's intensity relative to its own monoisotopic peak - MS2 only, where
     * MS1 uses 0.02.
     *
     * <p>MS/MS isotope intensities are a broader distribution than MS1 ones: they pass an isolation window whose
     * transmission varies from measurement to measurement. This pair is that distribution, fitted on 11,899
     * mass-verified fragment isotope peaks. The model gives the fit directly - {@code sigma^2 = sigmaA^2 +
     * r^2*sigmaR^2} is linear in {@code r^2}, so binning by the PREDICTED ratio and regressing the robust variance
     * on it yields both parameters at once, as intercept and slope (R^2 = 0.945).
     *
     * <p>Caveat on the fit rather than on the values: the two parameters are not cleanly separable, because the
     * pattern is normalised to its own monoisotopic peak, so noise on that peak enters every ratio at once. It
     * shows up as excess variance at the smallest ratios - the lowest bin measures 0.0129 where this model predicts
     * 0.0077 - which no two-term form can absorb.
     *
     * @see #MS2_ISOTOPE_RELATIVE_INTENSITY_ERROR
     * @see #MS2_ISOTOPE_INTENSITY_PENALTY_ONLY
     */
    public static final double MS2_ISOTOPE_ABSOLUTE_INTENSITY_ERROR = 0.0072;

    /**
     * Error proportional to an MS/MS isotope peak's intensity ratio - MS2 only, MS1 default 0.08. Fitted jointly
     * with {@link #MS2_ISOTOPE_ABSOLUTE_INTENSITY_ERROR}; see there for the method.
     *
     * <p>A proportional term is the right shape, and that was tested rather than assumed: if detector noise on a
     * weak peak dominated, the error on a ratio to a weak monoisotopic peak would scale as 1/intensity and the
     * log-log slope against the fragment's own intensity would be -1. The measured slope is -0.145 at +1 and -0.350
     * at +2, so the error is essentially proportional to the ratio itself - isolation-window transmission
     * variability, not shot noise. That the fitted value is nearly three times MS1's is the same fact.
     *
     * <p>MUST STAY BELOW 0.5 if the ordinary log-odds form is ever used again. There the score turns negative only
     * once the deviation exceeds {@code 2*m*sigmaR + 2*sigmaA}, and that reference is computed from the MEASURED
     * intensity, so an over-intense peak widens its own window: it is tolerated up to
     * {@code (p + 2*sigmaA)/(1 - 2*sigmaR)} times the prediction, a bound that vanishes at 0.5. With
     * {@link #MS2_ISOTOPE_INTENSITY_PENALTY_ONLY} the constraint does not apply, since there is no such reference.
     */
    public static final double MS2_ISOTOPE_RELATIVE_INTENSITY_ERROR = 0.216;

    /**
     * Whether the intensity term contributes only a PENALTY - zero when the measured intensity matches the
     * predicted one, negative when it does not - instead of the usual log-odds. MS2 only.
     *
     * <p>The reason is that the ordinary form cannot be made harmless by widening the sigmas. Measured on 3,989
     * compounds against a 76.4% baseline, top-1 formula accuracy under the full log-odds was 70.0% at sigma
     * (0.003, 0.35), 70.6% at (0.02, 0.08), 73.3% at (0.05, 0.20) and 73.1% at (0.10, 0.45): it improves with
     * sigma and then STOPS, because the log-odds tends to a constant in [2, 4] per matched peak as sigma grows.
     * A wide sigma therefore stops the term discriminating without stopping it rewarding, and a flat per-peak
     * reward favours whichever candidate formula folds the most peaks.
     *
     * <p>Dropping that constant leaves the plain log-likelihood of the MS2 intensity distribution, shifted so its
     * maximum is zero: an assignment whose intensity is nothing like the prediction is scored down, and one that
     * merely agrees contributes nothing - while contributing nothing when
     * it merely agrees. The positive side is already carried by the mass term.
     */
    public static final boolean MS2_ISOTOPE_INTENSITY_PENALTY_ONLY = true;

    /** How many of the most intense candidate peaks the per-spectrum contamination test looks at. */
    private static final int TOP_PEAKS_TO_JUDGE = 5;
    /** Below this many candidate peaks there is no intensity trend to read, so unanimity is required instead. */
    private static final int MIN_PEAKS_TO_JUDGE = 2;
    /**
     * Share of the most intense candidate peaks that must carry an isotope pattern for the spectrum to count as
     * contaminated. Measured separation is wide (enveda 0.944 / Athens 0.642 versus gnps 0.124 / msnlib 0.072),
     * so the exact value is not critical; 0.6 sits in the empty region between the two regimes.
     */
    private static final double CONTAMINATION_THRESHOLD = 0.6;

    @Override
    public void initializePlugin(PluginInitializer initializer) {
        initializer.addLossScorer(new Ms2IsotopePatternScorer());
        initializer.addFragmentScorer(new Ms2IsotopePatternScorer());
    }

    /**
     * Turns the verdicts taken before merging into the {@link ExtractedMs2IsotopePattern} annotations the graph
     * stage consumes.
     *
     * <p>Detection itself no longer happens here. It moved to {@code IsotopePatternInRawMs2Detector}, which runs
     * on the unmerged scans, because a peak's identity as an isotope rests on its distance to another peak and
     * merging averages peaks within its window: a 13C peak sits only 4.5 mDa below a fragment carrying one more
     * hydrogen, so once the two have been merged neither mass survives. Measured on a large reference corpus,
     * only 26% of the isotope calls made after merging sat at a clean 13C step, 43% sat between the 13C and
     * hydrogen positions, and 18% sat on the hydrogen position with no isotope peak present at all.
     *
     * <p>What arrives here is therefore already decided per peak, and the two cases are distinguished by whether
     * a pattern member still owns a merged peak. A member that was removed has no peak and so no colour in the
     * graph, which lets {@link IntroduceIsotopeLosses} credit its score straight to the monoisotopic fragment
     * without adding a node. A member judged ambiguous kept its peak and its colour, so the graph offers a
     * fragment vertex and an isotope node sharing that colour and the tree search takes exactly one.
     */
    @Override
    protected void afterPreprocessing(ProcessedInput input) {
        if (input.getAnnotation(IsotopeMs2Settings.class, IsotopeMs2Settings::new).value != IsotopeMs2Settings.Strategy.SCORE)
            return;
        final Ms2IsotopePatternCandidates candidates = input.getAnnotationOrNull(Ms2IsotopePatternCandidates.class);
        if (candidates == null || candidates.isEmpty()) return;
        final PeakAnnotation<ExtractedMs2IsotopePattern> patterns =
                input.getOrCreatePeakAnnotation(ExtractedMs2IsotopePattern.class);
        for (Map.Entry<ProcessedPeak, List<Ms2IsotopePatternCandidates.Member>> entry : candidates.getPatterns().entrySet()) {
            final ProcessedPeak monoisotopic = entry.getKey();
            final List<Ms2IsotopePatternCandidates.Member> members = candidates.getPattern(monoisotopic);
            if (members.isEmpty()) continue;
            final SimpleMutableSpectrum pattern = new SimpleMutableSpectrum();
            final int[] peakIds = new int[members.size() + 1];
            // the stored intensity, not the peak's current one: the peaks were renormalised after the members
            // were read, so reading it back here would put the two on different scales
            pattern.addPeak(monoisotopic.getMass(), candidates.getMonoisotopicIntensity(monoisotopic));
            peakIds[0] = monoisotopic.getIndex();
            for (int k = 0; k < members.size(); ++k) {
                final Ms2IsotopePatternCandidates.Member member = members.get(k);
                pattern.addPeak(member.getMass(), member.getIntensity());
                // -1 marks a peak that is no longer in the spectrum, which is what tells the graph stage it may
                // be credited for free instead of competing with a fragment interpretation
                peakIds[k + 1] = member.isAmbiguous() ? member.getRetainedPeak().getIndex() : -1;
            }
            patterns.set(monoisotopic, new ExtractedMs2IsotopePattern(new SimpleSpectrum(pattern), peakIds));
        }
        // NOTE: deliberately NOT annotating the remaining peaks with a one-peak pattern. That was tried, to
        // mirror the unconditional annotation the previous detector did, and it disabled the mechanism entirely:
        // the precursor peak then always carries a pattern, so computeAndScorePattern takes its measured-root
        // branch with a single peak, every simulated pattern is truncated to length one and rejected, and no
        // isotope pattern is ever introduced. A missing annotation is the correct signal for "no measured pattern
        // here"; the call sites that read it are guarded instead.
    }

    /**
     * Only once the graph really contains isotope NODES.
     *
     * <p>The reduction rules assume every path runs from larger to smaller masses, which a synthetic isotope node
     * plainly violates, so they must be off when one is present. But they were being switched off far too eagerly:
     * the old test was whether the {@link Ms2IsotopePattern} annotation EXISTS on the graph, and
     * {@code introduceIsotopeLosses} creates that annotation unconditionally before it looks at a single fragment.
     * Any spectrum with an extracted pattern therefore lost reduction, whether or not a node was ever added.
     *
     * <p>That distinction used to be nearly free, because the mechanism rarely fired. It is not free now: the
     * scoring is deliberately strict, so the common case is a spectrum where patterns were extracted, none scored
     * positive, and the graph is an ordinary one that reduces perfectly well.
     *
     * <p>An isotope node carries {@link IsotopicMarker}, so that is what to ask about.
     */
    @Override
    public boolean isGraphReductionForbidden(FGraph graph) {
        final FragmentAnnotation<IsotopicMarker> marker = graph.getFragmentAnnotationOrNull(IsotopicMarker.class);
        if (marker == null) return false;
        for (Fragment f : graph.getFragmentsWithoutRoot())
            if (marker.get(f, IsotopicMarker::isNot).isIsotope()) return true;
        return false;
    }

    @Override
    protected void afterGraphBuilding(ProcessedInput input, FGraph graph) {
        if (input.getPeakAnnotations().containsKey(ExtractedMs2IsotopePattern.class))
            new IntroduceIsotopeLosses(input, graph).introduceIsotopeLosses();
    }

    @Override
    protected void transferAnotationsFromGraphToTree(ProcessedInput input, FGraph graph, FTree tree, IntergraphMapping graph2treeFragments) {

        // we set:
        // - Ms2IsotopePattern to monoisotopic node
        // - IsotopeMarker to each artificial loss and node (for easy deletion later)

        // two possibilities
        // 1.) A node has an isotope pattern but no artificial egdes. Easy case, just transfer annotations
        // 2.) A node has isotope children. So set the annotations right

        final FragmentAnnotation<Ms2IsotopePattern> ano = graph.getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        if (ano!=null) {
            final PeakAnnotation<ExtractedMs2IsotopePattern> peakPat = input.getPeakAnnotationOrThrow(ExtractedMs2IsotopePattern.class);
            final FragmentAnnotation<IsotopicMarker> markerTree = tree.getOrCreateFragmentAnnotation(IsotopicMarker.class);
            final LossAnnotation<IsotopicMarker> markerTreeLoss = tree.getOrCreateLossAnnotation(IsotopicMarker.class);
            final FragmentAnnotation<IsotopicMarker> markerGraph = graph.getOrCreateFragmentAnnotation(IsotopicMarker.class);
            final LossAnnotation<IsotopicScore> scoreMarker = graph.getLossAnnotationOrNull(IsotopicScore.class);
            final FragmentAnnotation<Ms2IsotopePattern> isoPatternAno = tree.getOrCreateFragmentAnnotation(Ms2IsotopePattern.class);
            // first find all artifical edges
            for (Fragment f : tree) {
                final Fragment g = graph2treeFragments.mapRightToLeft(f);
                if (f.isLeaf() && markerGraph.get(g,IsotopicMarker::isNot).isIsotope()) {
                    final IsotopicScore score = scoreMarker.get(g.getIncomingEdge());
                    double iscore = 0d;
                    // get monoisotopic node
                    Fragment mono = f;
                    while (markerGraph.get(graph2treeFragments.mapRightToLeft(mono),IsotopicMarker::isNot).isIsotope()) {
                        markerTree.set(mono,IsotopicMarker.is());
                        iscore += mono.getIncomingEdge().getWeight();
                        markerTreeLoss.set(mono.getIncomingEdge(),IsotopicMarker.is());
                        mono = mono.getParent();
                    }
                    final Fragment monoG = graph2treeFragments.mapRightToLeft(mono);
                    if (ano.get(monoG)!=null) iscore += ano.get(monoG).getScore();
                    // set isotope pattern
                    final ExtractedMs2IsotopePattern extr = peakPat.get(input.getMergedPeaks().get(mono.getPeakId()));
                    // guarded like the sibling call site below: a missing pattern must not cost the whole tree,
                    // and the loop that follows still recovers the annotation from the graph
                    if (extr != null) isoPatternAno.set(mono, extr.done(score.patternLength, iscore));
                }
            }

            // find all isotope patterns without artificial edges
            for (Fragment f : tree) {
                final Fragment g = graph2treeFragments.mapRightToLeft(f);
                if (isoPatternAno.get(f)==null && ano.get(g)!=null) {
                    Ms2IsotopePattern pat = ano.get(g);
                    isoPatternAno.set(f, pat);
                }
            }
        }
    }

    protected void transferAnotationsFromGraphToTree2(ProcessedInput input, FGraph graph, FTree tree, IntergraphMapping graph2treeFragments) {
        // we have to transfer the isotope score, such that we can later recalculate it...?

        // add isotope pattern to node
        final FragmentAnnotation<Ms2IsotopePattern> ano = graph.getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        final FragmentAnnotation<Ms2IsotopePattern> giso = graph.getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        final LossAnnotation<IsotopicScore> marker = graph.getLossAnnotationOrNull(IsotopicScore.class);
        final LossAnnotation<IsotopicMarker> markerTree = tree.getOrCreateLossAnnotation(IsotopicMarker.class);
        final PeakAnnotation<ExtractedMs2IsotopePattern> extrAno = input.getOrCreatePeakAnnotation(ExtractedMs2IsotopePattern.class);

        if (ano!=null) {
            final FragmentAnnotation<Ms2IsotopePattern> anoTree = tree.getOrCreateFragmentAnnotation(Ms2IsotopePattern.class);
            for (Fragment f : tree) {
                final Fragment g = graph2treeFragments.mapRightToLeft(f);
                final ExtractedMs2IsotopePattern extr = extrAno.get(input.getMergedPeaks().get(f.getPeakId()));
                if (extr!=null) {
                    // find isotopic edge
                    Loss isoEdge=null;
                    for (int k=0; k < g.getOutDegree(); ++k) {
                        Loss e = g.getOutgoingEdge(k);
                        if (marker.get(e)!=null) {
                            isoEdge = e;
                            break;
                        }
                    }
                    if (isoEdge!=null) {
                        // follow path
                        Loss out=null;
                        for (int k=0; k < f.getOutDegree(); ++k) {
                            final Loss l = f.getOutgoingEdge(k);
                            if (l.getFormula().isEmpty() && Math.abs(isoEdge.getWeight()-l.getWeight())<1e-8) {
                                out=l;
                                break;
                            }
                        }
                        if (out==null) {
                            throw new RuntimeException("Do not find isotope edge!");
                        }
                        // follow path
                        Loss isotopeTrace = out;
                        markerTree.set(out,IsotopicMarker.is());
                        double score = out.getWeight();
                        while (isotopeTrace.getTarget().getOutDegree()>0) {
                            isotopeTrace = isotopeTrace.getTarget().getOutgoingEdge(0);
                            markerTree.set(isotopeTrace,IsotopicMarker.is());
                            score += isotopeTrace.getWeight();
                            isoEdge = isoEdge.getTarget().getOutgoingEdge(0);
                        }

                        double intrinsicScoreBonus = 0d;
                        if (giso.get(f)!=null) intrinsicScoreBonus += giso.get(f).getScore();

                        anoTree.set(f, extr.done(marker.get(isoEdge).patternLength, score+intrinsicScoreBonus));

                    } else if (giso.get(g)!=null) {
                        final Ms2IsotopePattern miso = giso.get(g);
                        anoTree.set(f, extr.done(miso.getPeaks().length, miso.getScore()));
                    }
                }
            }
        }
    }

    @Override
    protected void releaseTreeToUser(ProcessedInput input, FGraph graph, FTree tree) {
        final LossAnnotation<IsotopicMarker> m = tree.getLossAnnotationOrNull(IsotopicMarker.class);
        final FragmentAnnotation<Ms2IsotopePattern> mm = tree.getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        double additionalScore = 0d;
        if (m!=null) {
            final List<Fragment> fs = new ArrayList<>(tree.getFragmentsWithoutRoot());
            for (Fragment f : fs) {
                if (f.getVertexId()<0)
                    continue; // already deleted
                if (m.get(f.getIncomingEdge(),IsotopicMarker::isNot).isIsotope()) {
                    final Fragment s = f.getIncomingEdge().getSource();
                    if (s.getInDegree()==0 || !(m.get(s.getIncomingEdge(), IsotopicMarker::isNot).isIsotope())) {
                        // collect iso scores
                        Loss l = f.getIncomingEdge();
                        double isoScore = l.getWeight();
                        while (!l.getTarget().isLeaf()) {
                            l = l.getTarget().getOutgoingEdge(0);
                            isoScore += l.getWeight();
                        }
                        // delete all edges below s
                        tree.deleteSubtree(f);
                        s.getIncomingEdge().setWeight(s.getIncomingEdge().getWeight()+isoScore);

                    }
                }
            }
        }
        tree.setTreeWeight(tree.getTreeWeight());

    }

    public static class ExtractedMs2IsotopePattern implements DataAnnotation {
        protected final SimpleSpectrum pattern;
        protected final int[] peakIds;
        protected final double score;

        public ExtractedMs2IsotopePattern(SimpleSpectrum pattern, int[] peakIds) {
            this(pattern,peakIds,0d);
        }

        public ExtractedMs2IsotopePattern(SimpleSpectrum pattern, int[] peakIds, double score) {
            this.pattern = pattern;
            this.peakIds = peakIds;
            this.score = score;
        }

        public Ms2IsotopePattern done(int numberOfPeaks,double score) {
            final Peak[] peaks = new Peak[numberOfPeaks];
            for (int k=0; k < numberOfPeaks; ++k) peaks[k] = pattern.getPeakAt(k);
            return new Ms2IsotopePattern(peaks,score);
        }
    }

    public static class IsotopicScore implements DataAnnotation  {
        private final double score;
        private final int patternLength;

        public IsotopicScore() {
            this(0,0d);
        }

        public IsotopicScore(int length, double score) {
            this.score = score;
            this.patternLength = length;
        }
    }

    @Called("MS2-Isotopes")
    public static class Ms2IsotopePatternScorer implements LossScorer<Ms2IsotopePatternScorer.Prepared>, FragmentScorer<Ms2IsotopePatternScorer.Prepared> {
        @Override
        public Ms2IsotopePatternScorer.Prepared prepare(ProcessedInput input, AbstractFragmentationGraph graph) {
            return new Prepared(graph.getLossAnnotationOrNull(IsotopicScore.class), graph.getFragmentAnnotationOrNull(Ms2IsotopePattern.class));
        }

        @Override
        public double score(Fragment fragment, ProcessedPeak correspondingPeak, boolean isRoot, Prepared precomputed) {
            double score = 0d;Ms2IsotopePattern f;
            if (precomputed.pattern!=null && (f=precomputed.pattern.get(fragment))!=null) {
                score += f.getScore();
            }
            return score;
        }

        @Override
        public double score(Loss loss, ProcessedInput input, Ms2IsotopePatternScorer.Prepared precomputed) {
            IsotopicScore s;Ms2IsotopePattern f;
            double score = 0d;
            if (precomputed.isotopicScoreLossAnnotation!=null && (s=precomputed.isotopicScoreLossAnnotation.get(loss))!=null) {
                score += s.score;
            }
            return score;
        }

        @Override
        public boolean processArtificialEdges() {
            return true;
        }

        @Override
        public <G, D, L> void importParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {

        }

        @Override
        public <G, D, L> void exportParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {

        }

        protected final static class Prepared {
            private final LossAnnotation<IsotopicScore> isotopicScoreLossAnnotation;
            private final FragmentAnnotation<Ms2IsotopePattern> pattern;

            public Prepared(LossAnnotation<IsotopicScore> isotopicScoreLossAnnotation, FragmentAnnotation<Ms2IsotopePattern> pattern) {
                this.isotopicScoreLossAnnotation = isotopicScoreLossAnnotation;
                this.pattern = pattern;
            }
        }
    }

    /**
     * A measured pattern re-indexed so that entry k IS the +k isotopologue, with zero intensity where no peak was
     * measured at that offset.
     *
     * <p>This is what the fold requires and what it never got: it reads its argument with
     * {@code getIntensityAt(k)} as the +k intensity, while an extracted pattern is merely the list of peaks that
     * happened to be measured. A halogenated precursor showing monoisotopic and +2 peaks and nothing at +1 would
     * have had its +2 intensity read as +1, silently. Zero-filling is also the right value rather than a
     * placeholder: an offset with no measured peak is one the isolation window did not deliver, so the anti-diagonal
     * it constrains should be empty.
     *
     * @return null when the pattern is unusable - too short, or reaching so far that a peak was mis-assigned
     */
    public static SimpleSpectrum byOffset(SimpleSpectrum measured) {
        if (measured == null || measured.size() < 2) return null;
        final int[] offsets = nominalOffsets(measured);
        final int highest = offsets[offsets.length - 1];
        if (highest < 1 || highest > MAX_OFFSET) return null;
        final double[] intensities = new double[highest + 1];
        for (int k = 0; k < offsets.length; ++k) {
            if (offsets[k] < 0) return null;
            // two measured peaks at one nominal offset means the pattern was not a pattern; keep the stronger
            intensities[offsets[k]] = Math.max(intensities[offsets[k]], measured.getIntensityAt(k));
        }
        if (intensities[0] <= 0) return null;
        final SimpleMutableSpectrum buffer = new SimpleMutableSpectrum(intensities.length);
        for (int offset = 0; offset < intensities.length; ++offset)
            buffer.addPeak(measured.getMzAt(0) + offset, intensities[offset]);
        final SimpleSpectrum spectrum = new SimpleSpectrum(buffer);
        // a zero-intensity peak must survive, or the indexing this method exists to establish is broken again
        return spectrum.size() == intensities.length ? spectrum : null;
    }

    /** Beyond this a "pattern" is not one; guards against a mis-assembled precursor annotation. */
    private static final int MAX_OFFSET = 6;

    /**
     * The nominal distance of each peak of a pattern above its monoisotopic peak: 0, 1, 2, ... with gaps where a
     * peak was never measured. Taken from the masses, which is the only place the information survives - the
     * extracted pattern is a plain spectrum.
     */
    private static int[] nominalOffsets(SimpleSpectrum pattern) {
        final int[] offsets = new int[pattern.size()];
        for (int k = 0; k < offsets.length; ++k)
            offsets[k] = (int) Math.round(pattern.getMzAt(k) - pattern.getMzAt(0));
        return offsets;
    }

    /** Whether a pattern has a peak at every offset from 0 up to its highest, i.e. no gaps. */
    private static boolean isContiguous(SimpleSpectrum pattern) {
        final int[] offsets = nominalOffsets(pattern);
        for (int k = 0; k < offsets.length; ++k) if (offsets[k] != k) return false;
        return true;
    }

    public static class IntroduceIsotopeLosses {

        private final FGraph graph;
        private final ProcessedInput input;

        public IntroduceIsotopeLosses(ProcessedInput input, FGraph graph) {
            this.graph = graph;
            this.input = input;
        }

        /**
         * Achtung: superhacky!
         * Isotopes are implemented via two annotations:
         *  - Ms2IsotopePattern (in fragment node):
         *      - contains the full pattern with score 0
         *  - IsotopicScore (in losses between isotopic peaks)
         *      - contains score bonus for elongation of the pattern
         *
         *  we only create synthetic isotope peak nodes for peaks which are part of the graph. If a peak is NOT part of the graph
         *  we can add it for free and so add its score bonus to the last isotopic edge
         *  If we do not have an isotopic edge, the whole pattern is for free and we add its score bonus to the Ms2IsotopePattern
         *  object in the fragment node
         *
         */
        public void introduceIsotopeLosses() {
            Fragment rootNode = graph.getRoot().getOutgoingEdge(0).getTarget();
            final MolecularFormula root = rootNode.getFormula();
            final PeakAnnotation<ExtractedMs2IsotopePattern> patterns = input.getOrCreatePeakAnnotation(ExtractedMs2IsotopePattern.class);
            TIntIntHashMap peakid2color = null;
            final ExtractedMs2IsotopePattern rootPattern = patterns.get(input.getParentPeak());

            // isotopic marker is set on each artificial edge and note
            // we need this for special operations in reduction or heuristics =/
            final FragmentAnnotation<IsotopicMarker> marker = graph.getOrCreateFragmentAnnotation(IsotopicMarker.class);
            final LossAnnotation<IsotopicMarker> lossMarker = graph.getOrCreateLossAnnotation(IsotopicMarker.class);



            final FragmentAnnotation<Ms2IsotopePattern> otherMarker = graph.getOrCreateFragmentAnnotation(Ms2IsotopePattern.class);
            final LossAnnotation<IsotopicScore> edgeMarker = graph.getOrCreateLossAnnotation(IsotopicScore.class);
            for (Fragment f : graph.getFragmentsWithoutRoot()) {
                if (f.getFormula().equals(root) || marker.get(f,IsotopicMarker::isNot).isIsotope())
                    continue;
                final ExtractedMs2IsotopePattern iso = patterns.get(input.getMergedPeaks().get(f.getPeakId()));
                if (iso==null || iso.pattern.size()<=1)
                    continue;

                final double[] scoredPattern = computeAndScorePattern(f, iso, root, f.getFormula(), f.getIonization(), rootPattern);
                if (scoredPattern.length > 1 && scoredPattern[scoredPattern.length-1] > 0) {
                    if (peakid2color==null) peakid2color = buildIdColorMap();
                    // add isotope edges with corresponding loss
                    Fragment predecessor = f;
                    int peaksForFree = 1;
                    double scoreForFree = 0d;
                    for (int k=1; k < scoredPattern.length; ++k) {

                        final int peakId = iso.peakIds[k];
                        // case 1: we have to add an synthetic edge, because the isotope peak is also a possible fragment peak
                        if (peakId>=0 && peakid2color.get(peakId)>=0) {
                            // add iso node
                            final Fragment isoNode = graph.addFragment(MolecularFormula.emptyFormula(), f.getIonization());
                            isoNode.setColor(peakid2color.get(peakId));
                            isoNode.setPeakId(peakId);
                            marker.set(isoNode, IsotopicMarker.is());

                            // add iso edge
                            final Loss syntheticEdge = graph.addLoss(predecessor, isoNode);
                            lossMarker.set(syntheticEdge, IsotopicMarker.is());
                            edgeMarker.set(syntheticEdge, new IsotopicScore(k+1, scoredPattern[k]-scoredPattern[k-1]));

                            predecessor = isoNode;
                        // case 2: the isotope peak is no fragment peak, so we can add it for free
                        } else if (predecessor == f) {
                            ++peaksForFree;
                            scoreForFree += (scoredPattern[k]-scoredPattern[k-1]);
                        // case 3: like case 2, but we add the score to the previous isotope peak
                        } else {
                            assert predecessor.getInDegree()==1;
                            Loss syn = predecessor.getIncomingEdge(0);
                            // ADD the bonus to whatever this edge already carries (see the javadoc above:
                            // a peak that is not part of the graph is free, and its bonus goes to the last
                            // isotopic edge). Replacing the stored score instead of accumulating it drops
                            // the previously assigned increment.
                            IsotopicScore isotopicScore = edgeMarker.get(syn);
                            final double alreadyAssigned = isotopicScore == null ? 0d : isotopicScore.score;
                            edgeMarker.set(syn, new IsotopicScore(k+1,
                                    alreadyAssigned + (scoredPattern[k]-scoredPattern[k-1])));
                        }
                    }
                    if (peaksForFree>1) {
                        Peak[] pks = new Peak[peaksForFree];
                        for (int k=0; k < pks.length; ++k) pks[k] = iso.pattern.getPeakAt(k);
                        otherMarker.set(f, new Ms2IsotopePattern(pks, scoreForFree));
                    }
                }

            }
        }

        private TIntIntHashMap buildIdColorMap() {
            final TIntIntHashMap map = new TIntIntHashMap(input.getMergedPeaks().size(), 0.75f, -1,-1);
            for (Fragment f : graph) {
                final int peakId = f.getPeakId();
                final int color = f.getColor();
                map.putIfAbsent(peakId,color);
            }
            return map;
        }

        private double[] computeAndScorePattern(Fragment fragment, ExtractedMs2IsotopePattern iso, MolecularFormula root, MolecularFormula formula, Ionization ion, ExtractedMs2IsotopePattern rootPattern) {
            Normalization max = Normalization.Max(1d);
            // The fragment's molecular formula is known at this point (we are inside a candidate's graph), so its
            // isotope pattern can always be simulated. The measured PRECURSOR pattern is only needed to infer
            // what the isolation window transmitted - the "imperfect filter" - which is a correction, not a
            // prerequisite. So a spectrum whose precursor peak was fully fragmented, or whose precursor isotopes
            // were stripped by the depositor's processing, can still have its FRAGMENT isotope peaks scored.
            // (Measured: subdatasets differ starkly here - BAFG retains precursor isotopes in 0.5% of its
            // halogenated spectra but fragment isotopes in 22.8%.)
            //
            // The generator is deliberately reached through FragmentIsotopeGenerator, which extends
            // FastIsotopePatternGenerator: the filtered path uses the subclass method, the unfiltered fallback
            // the inherited one. Swapping in FinestructureGenerator - which resolves the individual
            // isotopologues rather than pre-merging them, and would let the merged peak's mass be taken as the
            // dominant contributor instead of the abundance-weighted mean - is a change confined to these two
            // calls.
            // AN MS2 PATTERN MAY SKIP A PEAK, so the theoretical pattern is aligned to the measured NOMINAL
            // OFFSETS rather than to its own indices.
            //
            // In MS1 a gap is good evidence against a pattern and index alignment is therefore right. In MS2 it
            // is the normal case: a single chlorine's +2 peak carries 32% of the monoisotopic intensity and two
            // carry 65%, while a seven-carbon fragment's 13C peak carries under 8%, so the +1 peak sinks below
            // the noise floor while the +2 peak is unmistakable - measured, 31% of all visible halogen +2
            // patterns have no visible +1 peak. Aligned by index, such a pattern had its measured +2 peak
            // compared against the theoretical +1 position a full Dalton away, the mass term went to negative
            // infinity, and the pattern was rejected outright. The peak had already been removed from the
            // spectrum by then, so the whole of its evidence was lost.
            final int[] offsets = nominalOffsets(iso.pattern);
            final int highestOffset = offsets[offsets.length - 1];

            // THE FRAGMENT'S PATTERN IS A FOLD OF THE FRAGMENT AND THE LOSS, not the fragment's own pattern.
            //
            // Fragmentation happens after isolation, so every isotopologue the window transmitted fragments. A
            // precursor at +k splits into a fragment at +i and a loss at +(k-i), and since the atoms of the two are
            // disjoint sets their isotopic states are independent. So with M[i][j] = P(fragment=+i)*P(loss=+j), the
            // precursor's +k abundance is the ANTI-diagonal sum over i+j=k, and the fragment's observed pattern is
            // the marginal over j once each anti-diagonal has been constrained to what was actually measured for
            // the precursor. A fragment's +0 peak is therefore fed not only by the precursor's +0 isotopologue but
            // also by its +1 and +2 ones whose heavy atoms all went into the loss - which is exactly why the
            // fragment's ratios are NOT the precursor's ratios, and why no per-offset scaling of the fragment's own
            // pattern can reproduce them.
            //
            // Constraining the anti-diagonals to the MEASURED precursor pattern is itself the transmission
            // correction; no further factor may be applied, or it would be counted twice. That is what
            // simulateFragmentPatternWithImperfectFilter does. It was previously unreachable in practice - measured
            // over 36,416 patterns, it ran for 0 of them - because it reads its argument as offset-indexed
            // (getIntensityAt(k) is the +k intensity) while the extracted pattern is merely a list of the peaks
            // that happened to be measured. Re-indexing fixes that, and also bounds a fragment's pattern to the
            // precursor's length for free, since the matrix is n x n with n = the precursor pattern's size: if the
            // window let nothing through at +2, no fragment of that measurement can show a +2 peak.
            // WHERE THE ANTI-DIAGONAL CONSTRAINT COMES FROM:
            //   1. the measured precursor pattern of this spectrum. Unbiased as measured - median
            //      measured/predicted 1.014 at +1 and 1.144 at +2 - and it enforces for free the rule that a
            //      fragment cannot show an isotope peak at an offset the precursor itself does not, since the
            //      fold's matrix is bounded by the precursor pattern's length.
            //   2. otherwise nothing, and the fragment's own pattern is used unconstrained - which is measurably
            //      BIASED (median measured/predicted 0.914 at +1, i.e. the prediction is ~9% too large, and a
            //      candidate with fewer carbons predicts a smaller ratio and so fits an attenuated observation
            //      better). That case deserves a cap on the isotope score - NOT YET IMPLEMENTED, and it is the last
            //      known gap in this mechanism.
            // A third source was built and dropped: a transmission filter learned over a whole dataset, carried as
            // an annotation. It did not beat this spectrum's own precursor pattern at +1 (median
            // |measured/predicted - 1| of 0.165 against 0.163) and was far worse at +2, because the transmission it
            // averages varies too much between measurements to be one number.
            final SimpleSpectrum rootByOffset = rootPattern == null ? null : byOffset(rootPattern.pattern);
            final FragmentIsotopeGenerator fiso = new FragmentIsotopeGenerator();
            final SimpleSpectrum unnormalizedSimulation;
            if (rootByOffset != null) {
                // the fold sizes its own generator to the precursor pattern's length, so nothing to set here
                unnormalizedSimulation = fiso.simulateFragmentPatternWithImperfectFilter(
                        rootByOffset, fragment.getFormula(), root.subtract(formula), ion);
            } else {
                // no measured precursor pattern, so nothing to constrain the fold with; the fragment's own pattern
                // is the honest fallback
                fiso.setMaximalNumberOfPeaks(highestOffset + 1);
                unnormalizedSimulation = fiso.simulatePattern(fragment.getFormula(), ion);
            }
            final SimpleSpectrum simulatedByOffset = Spectrums.getNormalizedSpectrum(unnormalizedSimulation, max);
            final SimpleSpectrum measuredPattern = Spectrums.getNormalizedSpectrum(iso.pattern, max);

            // one entry per measured peak, each paired with the theoretical peak at ITS offset. Truncated where the
            // simulation does not reach that far, which means neither the formula nor the isolation window can
            // produce a peak there.
            final SimpleMutableSpectrum simulatedBuffer = new SimpleMutableSpectrum();
            final SimpleMutableSpectrum measuredBuffer = new SimpleMutableSpectrum();
            for (int k = 0; k < offsets.length; ++k) {
                if (offsets[k] >= simulatedByOffset.size()) break;
                if (simulatedByOffset.getIntensityAt(offsets[k]) <= 0) break;
                simulatedBuffer.addPeak(simulatedByOffset.getPeakAt(offsets[k]));
                measuredBuffer.addPeak(measuredPattern.getPeakAt(k));
            }
            final SimpleSpectrum simulated = new SimpleSpectrum(simulatedBuffer);
            final SimpleSpectrum measured = new SimpleSpectrum(measuredBuffer);
            if (measured.size() <= 1) return new double[]{0d};

            // TODO: we want to remove all these constants from the profile.json anyways
            // everything which is configurable should be added to the config
            //
            // NOTE (measured 2026-07-31): both mass scorers return log(probability) and are therefore PURE
            // PENALTIES, capped at 0 for a perfect match. Tightening their sigma cannot make the mass
            // evidence count for more - it only punishes deviation harder and suppresses patterns. Tried it
            // (a 0.22 multiplier on the difference term, matching the measured ~1.1 ppm step sigma) and
            // detections FELL from 1,414 to 1,365 of 4,722 compounds. The term that can actually admit a
            // pattern is NormalDistributedIntensityScorer, whose value is a probability DENSITY and so may
            // exceed 1. Any attempt to raise recall has to go through that term or through the
            // missing-peak penalty below, not through these two.
            // NO INTENSITY-DEPENDENT MASS TOLERANCE IN MS2. The MS1 default widens the mass sd up to threefold for
            // peaks below 1% of their monoisotopic partner ({0.2, 0.1, 0.01} -> {1, 2, 3}), and applies it to BOTH
            // mass scorers so the effect compounds.
            //
            // THE DECIDING ARGUMENT IS SYMMETRY BETWEEN THE COMPETING HYPOTHESES. In MS1 an isotope peak rarely
            // competes with anything, so a generous tolerance on a weak peak is harmless. In MS2 every candidate
            // isotope peak is simultaneously a candidate FRAGMENT, and the tree picks whichever hypothesis scores
            // better. The fragment hypothesis is scored by MassDeviationVertexScorer against
            // MS2MassDeviation.standardMassDeviation with NO intensity dependency whatsoever - so scoring the
            // isotope hypothesis of the same peak against a threefold wider window means the two hypotheses are
            // not comparable, and the isotope one wins on tolerance rather than on evidence.
            //
            // The MS1 default is also empirically unfounded here: measured over 15,720 mass-verified MS/MS isotope
            // annotations, the median mass deviation is FLAT in intensity - +1 peaks run 0.378 / 0.408 / 0.327 /
            // 0.413 / 0.543 mDa from the weakest intensity bin to the strongest, i.e. the STRONGEST peaks are
            // marginally the worst, and p90 is flat at 0.80-1.18 mDa. There is nothing to compensate for.
            //
            // With a flat factor MassDeviationScorer's sd becomes MS1MassDeviation.standardMassDeviation = 10 ppm,
            // which equals MS2MassDeviation.standardMassDeviation, so the absolute-mass term now matches the
            // fragment hypothesis exactly. MassDifferenceDeviationScorer stays at the tighter 5 ppm, which is
            // legitimate rather than asymmetric: it scores a mass DIFFERENCE, which cancels the instrument's
            // systematic calibration error (measured step sigma ~1.1 ppm), and the fragment hypothesis has no
            // counterpart to it.
            //
            // COST, stated up front: this deepens the penalty for weak peaks and will cost some detections - an
            // earlier attempt to tighten the same sd by a 0.22 factor dropped them from 1,414 to 1,365 of 4,722
            // compounds. It is taken deliberately under the loss asymmetry, which prizes precision over recall.
            IntensityDependency dependency = new FixedIntensity(1d);
            final MassDifferenceDeviationScorer massdifScorer = new MassDifferenceDeviationScorer(dependency);
            final MassDeviationScorer massScorer = new MassDeviationScorer(dependency);
            // MS2-only intensity sigmas: the shipped IsotopicIntensitySettings are an MS1 calibration, and its
            // absolute term alone is several times the whole intensity of a +2 fragment isotope peak. Passing them
            // per instance keeps MS1 on the configured values - it builds its own scorer with the no-arg
            // constructor in IsotopePatternAnalysis.
            final NormalDistributedIntensityScorer normal = new NormalDistributedIntensityScorer(
                    MS2_ISOTOPE_ABSOLUTE_INTENSITY_ERROR, MS2_ISOTOPE_RELATIVE_INTENSITY_ERROR)
                    .setPenaltyOnly(MS2_ISOTOPE_INTENSITY_PENALTY_ONLY);

            final double[] scores = new double[measured.size()];
            if (MS2_ISOTOPE_SCORE_ABSOLUTE_MASS) {
                massScorer.score(scores, measured, simulated, max, input.getExperimentInformation());
                // Do not double-score the monoisotopic peak: its mass deviation is already scored by
                // MassDeviationVertexScorer on the fragment itself. These scorers write CUMULATIVE scores
                // (scores[k] = score for deciding that the first k peaks are isotopes), so the monoisotopic
                // term has to be removed from EVERY entry - zeroing scores[0] alone would leave it inside
                // every isotope peak's score. The array is zero-initialized and massScorer is the first
                // writer, so scores[0] is exactly that term right now.
                final double monoisotopicMassScore = scores[0];
                for (int k = 0; k < scores.length; ++k) scores[k] -= monoisotopicMassScore;
            }
            massdifScorer.score(scores, measured, simulated, max, input.getExperimentInformation());
            // The intensity term is scored SEPARATELY so it can be weighted. Its log-odds reference,
            // sigma_ref = 2*m*sigmaR + 2*sigmaA, depends only on the MEASURED intensity, never on the candidate
            // formula - so in MS1, where every candidate is scored against the same measured pattern, the whole
            // odds contribution is a constant shift that cancels in the ranking. It is inert there by
            // construction. In MS2 it is NOT, because different candidates fold different NUMBERS of peaks, so an
            // inert normaliser becomes a reward of 2 to 4 nats per folded peak - and that reward cannot be reduced
            // by the sigmas, since the reference is denominated in them (sigma_ref/sigma is always in [2, 2*sqrt2],
            // making the whole expression scale-invariant).
            // Measured against a sigma-FREE null - the intensity distribution of peaks that sit at an isotope
            // position but fail an exact-mass check - the observation is worth about +0.36 nats at +1 and +1.13 at
            // +2, against the +2.24 / +2.10 the current construction awards.
            final double[] intensityScores = new double[measured.size()];
            normal.score(intensityScores, measured, simulated, max, input.getExperimentInformation());
            for (int k = 0; k < scores.length; ++k)
                scores[k] += intensityScores[k];

            // NO MISSING-PEAK PENALTY IN MS2.
            //
            // MS1 patterns are expected to be complete, so a simulated peak with no measured counterpart is
            // evidence against the formula and the penalty (lambda = 50, scaled by the missing peak's simulated
            // intensity relative to the base peak) is justified there. In MS2 the opposite holds: a fragment's
            // isotope peaks arrive only to the extent that the isolation window transmitted the precursor's
            // isotopologues - measured at a median 57% of expectation - and each isotope peak is roughly a
            // hundredth of its monoisotopic peak, so the pattern is TRUNCATED BY THE NOISE FLOOR as a matter of
            // course. Measured: 31% of the visible halogen +2 patterns have no visible +1 peak at all.
            // Penalising incompleteness here penalises the normal case, so the term is omitted rather than
            // retuned.

            // Turn the MASS terms into log-ODDS as well.
            //
            // MassDeviationScorer and MassDifferenceDeviationScorer return log(probability), so they are pure
            // penalties: capped at 0 for a perfect match, negative otherwise. NormalDistributedIntensityScorer
            // already corrects for this itself (LOGODDS = true), but the mass terms did not. A term that can
            // only ever be negative cannot make the isotope interpretation WIN against explaining the same
            // peak as a fragment - it can only ever subtract - and that is what kept the mechanism from firing:
            // measured recall against an independent co-occurrence oracle was 3% on ambiguous peaks and 8% on
            // unexplainable ones, at 86-94% precision. Tightening the sigma (the naive way to strengthen the
            // mass evidence) made it worse, not better, dropping detections from 1,414 to 1,365 of 4,722
            // compounds - because it deepens the penalty instead of raising the reward.
            //
            // The null hypothesis to score against is that the peak landed at the theoretical isotope position
            // by chance. A chance peak is uniform over the allowed mass window, so it lands within ~sigma of
            // the prediction with probability sigma/window, giving a per-peak bonus of log(window/sigma). With
            // the measured step sigma (~1.1 ppm over 60,571 oracle-confirmed isotope peaks, and 1.05/1.24 ppm
            // for 37Cl/81Br-dominated +2 peaks) against a 10 ppm window that is ~2.2 nats per isotope peak.
            // `scores` is CUMULATIVE - scores[k] is the score for deciding the first k peaks are isotopes - so
            // peak k carries k times the bonus.
            // The sigma used here is MS2_ISOTOPE_STEP_SIGMA_PPM, NOT MS1MassDeviation.massDifferenceDeviation.
            // That is deliberate and must stay that way: the configured value is shared with MS1 isotope
            // scoring, so tightening it there to match this measurement would change MS1 results. Only the
            // window (which merely bounds where a chance peak could land) is read from the configuration.
            // THE BONUS MUST USE THE SIGMA THE PEAK IS ACTUALLY JUDGED AGAINST, per peak. Both mass scorers widen
            // their sd by `dependency` - up to 3x for a peak below 1% of its monoisotopic partner - so a weak peak
            // was being rewarded for hitting a 2.5 ppm target while being penalized against a 15 ppm one. That
            // inconsistency was worth +1.39 nats to every weak isotope peak, and weak is what a +2 peak always is.
            // Measured budget at the edge of the detector's 10 ppm admission window: both mass scorers together can
            // only reach -0.99 for such a peak (against -4.24 for a strong one), so with a flat +1.39 bonus and the
            // +2..+4 from the intensity term, NO admitted peak could ever be rejected on mass grounds.
            // Flooring at 1 inside the log is not a clamp but the correct log-odds: once the effective sigma
            // reaches the window, a chance peak lands "within sigma" with probability 1, so the mass carries no
            // information and the bonus is 0 rather than negative.
            final MS1MassDeviation deviations = input.getAnnotationOrDefault(MS1MassDeviation.class);
            double cumulativeChanceHitLogOdds = 0d;
            for (int k = 1; k < scores.length; ++k) {
                final double window = deviations.allowedMassDeviation.absoluteFor(measured.getMzAt(k));
                // the floor goes through a Deviation for the same reason the other two terms do: Deviation stops
                // scaling below m/z 200 and holds its value there, so expressing the floor as a bare ppm would
                // make the bonus mass-dependent at low m/z on the day this actually binds. As it is, window and
                // sigma share that behaviour exactly and the mass cancels: the bonus is log(10/5) at every mass.
                final double effectiveSigma = Math.max(
                        deviations.massDifferenceDeviation.absoluteFor(measured.getMzAt(k))
                                * dependency.getValueAt(measured.getIntensityAt(k)),
                        MS2_ISOTOPE_STEP_SIGMA.absoluteFor(measured.getMzAt(k)));
                cumulativeChanceHitLogOdds += MS2_ISOTOPE_CHANCE_HIT_WEIGHT
                        * Math.log(Math.max(window / Math.max(effectiveSigma, 1e-8), 1d));
                scores[k] += cumulativeChanceHitLogOdds;
            }

            // first peak has always score of 0
            scores[0]=0d;

            // cut off scores from the right
            int maxScore = 0;
            for (int k=1; k < scores.length; ++k) {
                if (scores[k] > scores[maxScore]) {
                    maxScore = k;
                }
            }

            if (maxScore < scores.length) {
                return Arrays.copyOf(scores, maxScore+1);
            } else {
                return scores;
            }
        }
    }


    // The detector that used to live here has been removed: detection now happens before merging, in
    // IsotopePatternInRawMs2Detector, where the per-scan masses are still intact. Its window was built from the
    // extremes of the chemical alphabet, which reaches 2H at +1.006277 and so admitted a hydrogen-differing
    // fragment as an isotope peak, and it then merged everything inside that window into one intensity-weighted
    // peak - destroying both masses and inflating the intensity.
}
