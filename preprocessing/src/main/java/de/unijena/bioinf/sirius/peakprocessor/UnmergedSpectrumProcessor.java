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

package de.unijena.bioinf.sirius.peakprocessor;

import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.sirius.ProcessedInput;

/**
 * Applies changes on the spectrum before merging
 */
public interface UnmergedSpectrumProcessor {

    /**
     * @param input      the ProcessedInput under construction. It holds no merged peaks yet, but it does accept
     *                   annotations, which is how a processor hands a per-scan result to the later stages. A
     *                   processor that only rewrites intensities may ignore it.
     * @param experiment the unmerged spectra, still carrying their original per-scan masses
     */
    public void process(ProcessedInput input, MutableMs2Experiment experiment);

}
