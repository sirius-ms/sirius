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

import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MS2MassDeviation;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.sirius.MS2Peak;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Second half of the MS/MS isotope decision, run by {@link de.unijena.bioinf.sirius.Ms2Preprocessor} once the
 * scans have been merged.
 *
 * <p>{@link IsotopePatternInRawMs2Detector} judges peaks per scan, while the masses are still exact. This carries
 * those verdicts across to the merged peaks and acts on them, in two calls on the same instance:
 * <ol>
 *   <li>{@link #resolve} between merging and renormalisation: it needs the merged peaks, and it deletes some of
 *       them, which moves both the base peak and the indices renormalisation assigns.</li>
 *   <li>{@link #annotate} at the very end of preprocessing, once no step removes or re-indexes peaks any more:
 *       it writes the patterns found as {@link ExtractedMs2IsotopePattern} peak annotations, which refer to peaks
 *       by index.</li>
 * </ol>
 * One instance per ProcessedInput.
 */
public class Ms2IsotopePeakResolver {

    private final Ms2IsotopePatternCollector patterns = new Ms2IsotopePatternCollector();

    /**
     * Carries the per-scan isotope verdicts over to the merged peaks, and takes the definite isotope peaks out of
     * the spectrum.
     *
     * <p>A merged peak inherits its verdict from the raw peaks it was built from, weighted by their intensity,
     * and disagreement between scans resolves to ambiguous - the cautious direction, since an ambiguous peak is
     * merely handed to the tree while a wrong isotope verdict deletes a real fragment. Peaks judged isotopes
     * outright are removed from the merged list and recorded on their monoisotopic partner instead: they are not
     * fragments, so leaving them in makes the tree explain them as such, which is the defect this whole path
     * exists to fix. Ambiguous peaks stay, and are recorded too, so the graph can offer both readings and let the
     * tree choose.
     *
     * <p>The precursor peak is never removed regardless of its verdict, because later stages rely on its
     * presence.
     */
    public void resolve(ProcessedInput input) {
        final RawMs2IsotopeFlags flags = input.getAnnotationOrNull(RawMs2IsotopeFlags.class);
        if (flags == null || flags.isEmpty() || !flags.isIsotopesTransmitted()) return;

        final List<ProcessedPeak> mergedPeaks = input.getMergedPeaks();
        final RawMs2IsotopeFlags.Flag[] verdicts = new RawMs2IsotopeFlags.Flag[mergedPeaks.size()];
        final ProcessedPeak[] partners = new ProcessedPeak[mergedPeaks.size()];
        final int[] offsets = new int[mergedPeaks.size()];
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            resolveOnePeak(flags, mergedPeaks, input, k, verdicts, partners, offsets);
        }

        final Map<ProcessedPeak, Integer> indexOf = new IdentityHashMap<>();
        final boolean[] removed = new boolean[mergedPeaks.size()];
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            indexOf.put(mergedPeaks.get(k), k);
            removed[k] = verdicts[k] == RawMs2IsotopeFlags.Flag.ISOTOPE && partners[k] != null
                    && mergedPeaks.get(k) != input.getParentPeak();
        }

        final Set<ProcessedPeak> removable = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            if (verdicts[k] == RawMs2IsotopeFlags.Flag.NONE || partners[k] == null) continue;
            final ProcessedPeak peak = mergedPeaks.get(k);
            // A partner that is itself removed as an isotope peak cannot carry a pattern: it is no longer in the
            // spectrum, so the tree never sees it. It can happen when a peak is ambiguous in one scan - where it
            // may anchor isotopes of its own - but certain in a stronger one. Its members then belong to ITS
            // partner, at the summed offset (+1 of a +1 is +2). The step limit guards against a cycle.
            ProcessedPeak monoisotopic = partners[k];
            int offset = offsets[k];
            for (int step = 0; step < mergedPeaks.size(); ++step) {
                final int partnerIndex = indexOf.get(monoisotopic);
                if (!removed[partnerIndex]) break;
                offset += offsets[partnerIndex];
                monoisotopic = partners[partnerIndex];
            }
            if (monoisotopic == peak || removed[indexOf.get(monoisotopic)]) continue;
            patterns.add(monoisotopic, monoisotopic.getRelativeIntensity(),
                    new Ms2IsotopePatternCollector.Member(peak.getMass(), peak.getRelativeIntensity(),
                            offset, removed[k] ? null : peak));
            if (removed[k]) removable.add(peak);
        }
        if (!removable.isEmpty()) mergedPeaks.removeIf(removable::contains);
    }

    /**
     * Writes the patterns {@link #resolve} found as {@link ExtractedMs2IsotopePattern} peak annotations on their
     * monoisotopic peaks. Only under {@link IsotopeMs2Settings.Strategy#SCORE}, the one strategy whose fragmentation
     * tree reads them; FILTER is done once {@link #resolve} has removed the certain isotope peaks.
     *
     * <p>Peak annotations are copied with the peaks when a ProcessedInput is cloned, and their peak ids stay valid
     * because a clone keeps the order and the indices of the peaks - so recalibration, which clones, sees the same
     * patterns.
     */
    public void annotate(ProcessedInput input) {
        if (input.getAnnotationOrDefault(IsotopeMs2Settings.class).value != IsotopeMs2Settings.Strategy.SCORE) return;
        patterns.annotate(input);
    }

    /**
     * The verdict a merged peak inherits from its raw peaks, weighted by their intensity, and the partner it
     * belongs to.
     *
     * <p>Scans may name different partners for the same peak - +1 of one peak in one scan, the 37Cl +2 of another
     * in the next. The partner is therefore chosen, not averaged: each raw peak's partner is looked up among the
     * merged peaks, and the one carrying the most flagged intensity wins, with its own offset. An average of two
     * partner masses lies between them, on no peak, and the isotope peak was then kept as a fragment.
     */
    private void resolveOnePeak(RawMs2IsotopeFlags flags, List<ProcessedPeak> mergedPeaks, ProcessedInput input,
                                int index, RawMs2IsotopeFlags.Flag[] verdicts, ProcessedPeak[] partners,
                                int[] offsets) {
        final ProcessedPeak peak = mergedPeaks.get(index);
        double isotopeWeight = 0d, ambiguousWeight = 0d, noneWeight = 0d;
        // per candidate partner: {flagged weight, weighted sum of offsets}
        final Map<ProcessedPeak, double[]> partnerWeights = new IdentityHashMap<>();
        for (MS2Peak original : peak.getOriginalPeaks()) {
            final RawMs2IsotopeFlags.ScanFlags scan = flags.getScanFlags(original.getSpectrum());
            if (scan == null) continue;
            final int position = scan.indexOf(original.getMz());
            if (position < 0) continue;
            final double weight = Math.max(original.getIntensity(), 1e-12);
            final RawMs2IsotopeFlags.Flag flag = scan.getFlag(position);
            if (flag == RawMs2IsotopeFlags.Flag.NONE) {
                noneWeight += weight;
                continue;
            }
            if (flag == RawMs2IsotopeFlags.Flag.ISOTOPE) isotopeWeight += weight;
            else ambiguousWeight += weight;
            final ProcessedPeak partner = findPeak(mergedPeaks, scan.getMonoisotopicMass(position), input);
            if (partner == null || partner == peak) continue;
            final double[] partnerWeight = partnerWeights.computeIfAbsent(partner, key -> new double[2]);
            partnerWeight[0] += weight;
            partnerWeight[1] += weight * scan.getOffset(position);
        }
        final double flagged = isotopeWeight + ambiguousWeight;
        if (flagged <= 0) {
            verdicts[index] = RawMs2IsotopeFlags.Flag.NONE;
            return;
        }
        double heaviest = 0d;
        for (Map.Entry<ProcessedPeak, double[]> entry : partnerWeights.entrySet()) {
            final double[] partnerWeight = entry.getValue();
            if (partnerWeight[0] > heaviest) {
                heaviest = partnerWeight[0];
                partners[index] = entry.getKey();
                offsets[index] = (int) Math.round(partnerWeight[1] / partnerWeight[0]);
            }
        }
        // an outright isotope verdict needs a clear majority of the intensity AND no scan calling it a fragment
        if (isotopeWeight > ambiguousWeight && isotopeWeight > noneWeight) {
            verdicts[index] = noneWeight > 0 ? RawMs2IsotopeFlags.Flag.AMBIGUOUS : RawMs2IsotopeFlags.Flag.ISOTOPE;
        } else if (flagged >= noneWeight) {
            verdicts[index] = RawMs2IsotopeFlags.Flag.AMBIGUOUS;
        } else {
            verdicts[index] = RawMs2IsotopeFlags.Flag.NONE;
        }
    }

    /** The merged peak at this mass, within the MS2 mass tolerance. */
    private ProcessedPeak findPeak(List<ProcessedPeak> mergedPeaks, double mass, ProcessedInput input) {
        if (Double.isNaN(mass)) return null;
        final Deviation deviation = input.getAnnotationOrDefault(MS2MassDeviation.class).allowedMassDeviation;
        ProcessedPeak best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (ProcessedPeak peak : mergedPeaks) {
            final double distance = Math.abs(peak.getMass() - mass);
            if (distance < bestDistance && deviation.inErrorWindow(peak.getMass(), mass)) {
                bestDistance = distance;
                best = peak;
            }
        }
        return best;
    }
}
