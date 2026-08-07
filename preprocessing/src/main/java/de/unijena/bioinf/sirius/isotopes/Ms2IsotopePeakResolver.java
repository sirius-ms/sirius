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
import de.unijena.bioinf.sirius.MS2Peak;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Second half of the MS/MS isotope decision, run by {@link de.unijena.bioinf.sirius.Ms2Preprocessor} once the
 * scans have been merged.
 *
 * <p>{@link IsotopePatternInRawMs2Detector} judges peaks per scan, while the masses are still exact. This carries
 * those verdicts across to the merged peaks and acts on them. It has to sit between merging and renormalisation:
 * it needs the merged peaks, and it deletes some of them, which moves both the base peak and the indices
 * renormalisation assigns.
 */
public class Ms2IsotopePeakResolver {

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
        final double[] monoisotopicMasses = new double[mergedPeaks.size()];
        final int[] offsets = new int[mergedPeaks.size()];
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            resolveOnePeak(flags, mergedPeaks.get(k), k, verdicts, monoisotopicMasses, offsets);
        }

        final Ms2IsotopePatternCandidates candidates = new Ms2IsotopePatternCandidates();
        final Set<ProcessedPeak> removable = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            if (verdicts[k] == null || verdicts[k] == RawMs2IsotopeFlags.Flag.NONE) continue;
            final ProcessedPeak peak = mergedPeaks.get(k);
            final ProcessedPeak monoisotopic = findPeak(mergedPeaks, monoisotopicMasses[k], input);
            if (monoisotopic == null || monoisotopic == peak) continue;
            final boolean remove = verdicts[k] == RawMs2IsotopeFlags.Flag.ISOTOPE
                    && peak != input.getParentPeak();
            candidates.add(monoisotopic, monoisotopic.getRelativeIntensity(),
                    new Ms2IsotopePatternCandidates.Member(peak.getMass(), peak.getRelativeIntensity(),
                            offsets[k], remove ? null : peak));
            if (remove) removable.add(peak);
        }
        if (!candidates.isEmpty()) input.setAnnotation(Ms2IsotopePatternCandidates.class, candidates);
        if (!removable.isEmpty()) mergedPeaks.removeIf(removable::contains);
    }

    /** The verdict a merged peak inherits from its raw peaks, weighted by their intensity. */
    private void resolveOnePeak(RawMs2IsotopeFlags flags, ProcessedPeak peak, int index,
                                RawMs2IsotopeFlags.Flag[] verdicts, double[] monoisotopicMasses, int[] offsets) {
        double isotopeWeight = 0d, ambiguousWeight = 0d, noneWeight = 0d, monoisotopicSum = 0d, offsetSum = 0d;
        for (MS2Peak original : peak.getOriginalPeaks()) {
            final RawMs2IsotopeFlags.ScanFlags scan = flags.getScanFlags(original.getSpectrum());
            if (scan == null) continue;
            final int position = scan.indexOf(original.getMz());
            if (position < 0) continue;
            final double weight = Math.max(original.getIntensity(), 1e-12);
            switch (scan.getFlag(position)) {
                case ISOTOPE:
                    isotopeWeight += weight;
                    monoisotopicSum += weight * scan.getMonoisotopicMass(position);
                    offsetSum += weight * scan.getOffset(position);
                    break;
                case AMBIGUOUS:
                    ambiguousWeight += weight;
                    monoisotopicSum += weight * scan.getMonoisotopicMass(position);
                    offsetSum += weight * scan.getOffset(position);
                    break;
                default:
                    noneWeight += weight;
            }
        }
        final double flagged = isotopeWeight + ambiguousWeight;
        if (flagged <= 0) {
            verdicts[index] = RawMs2IsotopeFlags.Flag.NONE;
            return;
        }
        monoisotopicMasses[index] = monoisotopicSum / flagged;
        offsets[index] = (int) Math.round(offsetSum / flagged);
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
