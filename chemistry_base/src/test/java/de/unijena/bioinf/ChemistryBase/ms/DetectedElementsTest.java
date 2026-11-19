/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Bright Giant GmbH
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
 *  You should have received a copy of the GNU General Public License along with SIRIUS.
 *  If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.ChemistryBase.ms;

import de.unijena.bioinf.ChemistryBase.chem.Element;
import de.unijena.bioinf.ChemistryBase.chem.FormulaConstraints;
import de.unijena.bioinf.ChemistryBase.chem.PeriodicTable;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DetectedElementsTest {

    private static Element el(String symbol) {
        return PeriodicTable.getInstance().getByName(symbol);
    }

    /**
     * What the isotope pattern detectors return for a compound without MS1: the source is present, but empty.
     */
    private static DetectedElements noIsotopePattern() {
        return DetectedElements.singleton(DetectedElements.Source.ISOTOPE_PATTERN_DETECTION);
    }

    @Test
    void emptyDetectionAndEmptyFallbackGiveNoConstraints() {
        final DetectedElements.DetectionResult result = noIsotopePattern().getFormulaConstraints(FormulaConstraints.fromString(","));

        assertEquals(0, result.constraints().getChemicalAlphabet().size());
        assertEquals(Set.of(), result.forbiddenElements());
    }

    @Test
    void emptyDetectionFallsBackToTheFallbackAlphabet() {
        final DetectedElements.DetectionResult result = noIsotopePattern().getFormulaConstraints(FormulaConstraints.fromString("S"));

        assertEquals(Set.of(el("S")), result.constraints().getChemicalAlphabet().toSet());
        assertEquals(Set.of(), result.forbiddenElements());
    }

    @Test
    void emptyFallbackKeepsTheDetectedElements() {
        final DetectedElements detected = DetectedElements.singleton(DetectedElements.Source.ISOTOPE_PATTERN_DETECTION,
                new PossibleElement(el("Cl"), 3f), new PossibleElement(el("Br"), -6f));

        final DetectedElements.DetectionResult result = detected.getFormulaConstraints(FormulaConstraints.fromString(","));

        assertEquals(Set.of(el("Cl")), result.constraints().getChemicalAlphabet().toSet());
        assertEquals(Set.of(el("Br")), result.forbiddenElements());
    }
}
