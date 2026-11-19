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
import de.unijena.bioinf.ChemistryBase.chem.PeriodicTable;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class PossibleElementTest {

    private static final float EPSILON = DetectedElements.POSITIVE_THRESHOLD;

    private static Element el(String symbol) {
        return PeriodicTable.getInstance().getByName(symbol);
    }

    private static PossibleElement find(PossibleElement[] merged, Element element) {
        return Arrays.stream(merged).filter(e -> e.getElement().equals(element)).findFirst()
                .orElseThrow(() -> new AssertionError(element + " missing from " + Arrays.toString(merged)));
    }

    @Test
    void mergeOfNoElementsIsEmpty() {
        assertEquals(0, PossibleElement.merge(new PossibleElement[0], EPSILON).length);
    }

    @Test
    void mergeSumsTheLogitsOfTheSameElement() {
        final Element s = el("S");
        final PossibleElement[] merged = PossibleElement.merge(new PossibleElement[]{
                new PossibleElement(s, 1.5f), new PossibleElement(el("Cl"), -4f), new PossibleElement(s, 0f)
        }, EPSILON);

        assertEquals(2, merged.length);
        assertEquals(1.5f, find(merged, s).getLogit());
        assertEquals(-4f, find(merged, el("Cl")).getLogit());
    }
}
