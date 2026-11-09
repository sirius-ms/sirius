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

import de.unijena.bioinf.ChemistryBase.ms.Peak;
import de.unijena.bioinf.ChemistryBase.ms.ft.Ms2IsotopePattern;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.ms.annotations.DataAnnotation;

/**
 * The isotope pattern measured above one MS/MS peak, annotated on that (monoisotopic) peak.
 *
 * <p>Immutable, so that clones of a ProcessedInput may share it: the peaks of a clone copy their annotations by
 * reference.
 */
public final class ExtractedMs2IsotopePattern implements DataAnnotation {

    private final SimpleSpectrum pattern;
    private final int[] peakIds;

    /**
     * @param pattern the monoisotopic peak followed by its isotope peaks, in ascending mass order
     * @param peakIds for each peak of the pattern, the index of the merged peak it occupies, or -1 when it is no
     *                longer in the spectrum
     */
    public ExtractedMs2IsotopePattern(SimpleSpectrum pattern, int[] peakIds) {
        if (pattern.size() != peakIds.length)
            throw new IllegalArgumentException("one peak id per pattern peak expected, got " + peakIds.length
                    + " for " + pattern.size() + " peaks");
        this.pattern = pattern;
        this.peakIds = peakIds.clone();
    }

    public SimpleSpectrum getPattern() {
        return pattern;
    }

    public int size() {
        return pattern.size();
    }

    /** index of the merged peak the k-th pattern peak occupies, or -1 when it is no longer in the spectrum */
    public int getPeakId(int k) {
        return peakIds[k];
    }

    public Ms2IsotopePattern done(int numberOfPeaks, double score) {
        final Peak[] peaks = new Peak[numberOfPeaks];
        for (int k = 0; k < numberOfPeaks; ++k) peaks[k] = pattern.getPeakAt(k);
        return new Ms2IsotopePattern(peaks, score);
    }
}
