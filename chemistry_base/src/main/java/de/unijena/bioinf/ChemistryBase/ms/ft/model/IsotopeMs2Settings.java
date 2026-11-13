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

package de.unijena.bioinf.ChemistryBase.ms.ft.model;

import de.unijena.bioinf.ms.annotations.Ms2ExperimentAnnotation;
import de.unijena.bioinf.ms.properties.DefaultProperty;
import io.swagger.v3.oas.annotations.media.Schema;

@DefaultProperty
public class IsotopeMs2Settings implements Ms2ExperimentAnnotation {
    /**
     * What to do about isotope peaks that were co-isolated into an MS/MS spectrum. The three values are a ladder:
     * each does everything the one before it does, and a little more.
     */
    @Schema(name = "IsotopeMs2Strategy")
    public enum Strategy {
        /** Do nothing. Isotope peaks stay in the spectrum and the tree explains them as fragments. */
        IGNORE,
        /**
         * Detect isotope peaks and DELETE the certain ones - those whose mass matches an isotopologue step
         * closely enough that no fragment formula competes for the position. Peaks that merely might be
         * isotopes are left in the spectrum untouched.
         */
        FILTER,
        /**
         * As FILTER, and additionally hand the doubtful peaks to the fragmentation tree, which scores the
         * isotope reading against the fragment reading of the same peak and keeps whichever fits better.
         */
        SCORE;
        // SCORE is NOT the default and is measurably worse than FILTER: 81.1% against 81.7% top-1 formula
        // accuracy on 2,960 compounds, with 15 more regressions for the same number of improvements. The isotope
        // score's only discriminating channels are mass-accuracy ones, and a peak's mass is already scored by
        // MassDeviationVertexScorer. Kept for the day the scoring is given a channel of its own.
    }

    public final Strategy value;

    public IsotopeMs2Settings() {
        this.value = Strategy.FILTER;
    }
    public IsotopeMs2Settings(Strategy strategy) {
        this.value = strategy;
    }
}
