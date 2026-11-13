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

import de.unijena.bioinf.ChemistryBase.ms.Ms2Spectrum;
import de.unijena.bioinf.ms.annotations.DataAnnotation;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Per-peak isotope verdicts, produced by {@link IsotopePatternInRawMs2Detector} on the UNMERGED spectra and
 * consumed once the peaks have been merged.
 *
 * <p>The verdicts have to be taken before merging because merging is lossy in exactly the way that matters
 * here: peaks within the merge window are combined into one intensity-weighted peak, and a 13C peak lies only
 * 4.5 mDa below a fragment carrying one more hydrogen. Once the two have been averaged into a single peak,
 * neither mass survives and no later stage can tell them apart. Measured on a corpus of 455,737 compounds,
 * 43% of the isotope calls the old post-merge detector made sat between the two positions - the signature of
 * exactly that averaging - and a further 18% sat on the hydrogen position with no isotope peak present at all.
 *
 * <p>Three verdicts, because two are not enough:
 * <ul>
 *   <li>{@link Flag#ISOTOPE} - the separation matches an isotope step and matches no plausible formula
 *       difference. Such a peak can be dropped from the merged spectrum and folded into its monoisotopic
 *       partner's pattern.</li>
 *   <li>{@link Flag#AMBIGUOUS} - it matches both about equally well. Some formula differences are genuinely
 *       indistinguishable from an isotope step (one sits 0.04 mDa from the 13C position, a twentieth of the
 *       measured mass scatter), so deciding here would be a coin flip. These peaks stay in the spectrum and
 *       the decision is left to the fragmentation tree, which knows the candidate formula and can weigh the
 *       isotope interpretation against the competing fragment.</li>
 *   <li>{@link Flag#NONE} - not an isotope peak.</li>
 * </ul>
 *
 * <p>Flags are keyed by the spectrum they were measured in and by mass, not by peak object: the merger builds
 * fresh peak instances but keeps a reference to the spectrum each came from, and the masses are copied
 * verbatim, so (spectrum, mass) identifies a raw peak throughout.
 */
public class RawMs2IsotopeFlags implements DataAnnotation {

    public enum Flag {
        NONE, AMBIGUOUS, ISOTOPE
    }

    /** The verdicts for one scan, in ascending mass order. */
    public static class ScanFlags {
        private final double[] masses;
        private final Flag[] flags;
        /** the monoisotopic partner this peak was assigned to, NaN when the peak is not an isotope candidate */
        private final double[] monoisotopicMasses;
        /** nominal offset above that partner (1 or 2); 0 when the peak is not an isotope candidate */
        private final int[] offsets;

        public ScanFlags(double[] masses, Flag[] flags, double[] monoisotopicMasses, int[] offsets) {
            this.masses = masses;
            this.flags = flags;
            this.monoisotopicMasses = monoisotopicMasses;
            this.offsets = offsets;
        }

        public int size() {
            return masses.length;
        }

        public double getMass(int index) {
            return masses[index];
        }

        public Flag getFlag(int index) {
            return flags[index];
        }

        public double getMonoisotopicMass(int index) {
            return monoisotopicMasses[index];
        }

        public int getOffset(int index) {
            return offsets[index];
        }

        /** index of the peak at this exact mass, or -1. Masses are copied verbatim by the merger. */
        public int indexOf(double mass) {
            int index = Arrays.binarySearch(masses, mass);
            if (index >= 0) return index;
            // a defensive fallback: if some stage rewrote the mass, take the closest peak within a hair
            int insertion = -index - 1;
            int best = -1;
            double bestDistance = 1e-6;
            for (int candidate = Math.max(0, insertion - 1); candidate <= Math.min(masses.length - 1, insertion); ++candidate) {
                double distance = Math.abs(masses[candidate] - mass);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = candidate;
                }
            }
            return best;
        }
    }

    private final Map<Ms2Spectrum, ScanFlags> perScan = new IdentityHashMap<>();
    private boolean isotopesTransmitted;

    public void setScanFlags(Ms2Spectrum spectrum, ScanFlags flags) {
        perScan.put(spectrum, flags);
    }

    public ScanFlags getScanFlags(Ms2Spectrum spectrum) {
        return perScan.get(spectrum);
    }

    /**
     * Whether the guard rail concluded that this measurement transmitted isotopes at all. Isotope transmission
     * is decided by the isolation window, so it is a property of the whole measurement rather than of one peak:
     * if the intense peaks do not carry isotope partners, then no single peak should be read as an isotope
     * however well its mass fits. When this is false, every flag reads as {@link Flag#NONE}.
     */
    public boolean isIsotopesTransmitted() {
        return isotopesTransmitted;
    }

    public void setIsotopesTransmitted(boolean isotopesTransmitted) {
        this.isotopesTransmitted = isotopesTransmitted;
    }

    /** The verdict for a raw peak, already accounting for the guard rail. */
    public Flag flagOf(Ms2Spectrum spectrum, double mass) {
        if (!isotopesTransmitted) return Flag.NONE;
        ScanFlags flags = perScan.get(spectrum);
        if (flags == null) return Flag.NONE;
        int index = flags.indexOf(mass);
        return index < 0 ? Flag.NONE : flags.getFlag(index);
    }

    /** The monoisotopic partner of a raw peak, or NaN. */
    public double monoisotopicPartnerOf(Ms2Spectrum spectrum, double mass) {
        if (!isotopesTransmitted) return Double.NaN;
        ScanFlags flags = perScan.get(spectrum);
        if (flags == null) return Double.NaN;
        int index = flags.indexOf(mass);
        return index < 0 ? Double.NaN : flags.getMonoisotopicMass(index);
    }

    public boolean isEmpty() {
        return perScan.isEmpty();
    }
}
