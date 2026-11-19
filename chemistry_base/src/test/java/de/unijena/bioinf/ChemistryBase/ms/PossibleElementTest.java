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
import java.util.Comparator;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PossibleElementTest {

    private static final float EPSILON = DetectedElements.POSITIVE_THRESHOLD;

    private static Element el(String symbol) {
        return PeriodicTable.getInstance().getByName(symbol);
    }

    /**
     * Two elements, ordered the way {@link PossibleElement#merge} sorts them, so a test can put duplicates in front of
     * a later element without relying on the ids of the periodic table.
     */
    private static Element[] inMergeOrder(String a, String b) {
        final Element[] elements = {el(a), el(b)};
        Arrays.sort(elements, Comparator.comparingInt(Element::getId));
        return elements;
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

    @Test
    void mergeKeepsTheBoundsOfAnElementThatFollowsAMergedDuplicate() {
        final Element[] ordered = inMergeOrder("S", "Cl");
        final Element duplicated = ordered[0], bounded = ordered[1];

        // a detection and the fallback both list the first element; only the second one carries bounds
        final PossibleElement[] merged = PossibleElement.merge(new PossibleElement[]{
                new PossibleElement(duplicated, 2f),
                new PossibleElement(duplicated, 0f),
                new PossibleElement(bounded, 0f, 1, 4)
        }, EPSILON);

        assertEquals(2, merged.length);
        assertEquals(Optional.empty(), find(merged, duplicated).getLowerbound());
        assertEquals(Optional.empty(), find(merged, duplicated).getUpperbound());
        assertEquals(Optional.of(1), find(merged, bounded).getLowerbound());
        assertEquals(Optional.of(4), find(merged, bounded).getUpperbound());
    }

    @Test
    void mergeSumsTheLogitsOfAnElementThatFollowsAMergedDuplicate() {
        final Element[] ordered = inMergeOrder("S", "Cl");

        // detection and fallback both list both elements, as with FormulaSettings.fallback = "S,Cl"
        final PossibleElement[] merged = PossibleElement.merge(new PossibleElement[]{
                new PossibleElement(ordered[0], 2f), new PossibleElement(ordered[1], -4f),
                new PossibleElement(ordered[0], 0f), new PossibleElement(ordered[1], 0f)
        }, EPSILON);

        assertEquals(2, merged.length, () -> Arrays.toString(merged));
        assertEquals(2f, find(merged, ordered[0]).getLogit());
        assertEquals(-4f, find(merged, ordered[1]).getLogit());
    }

    @Test
    void mergeDropsTheBoundsOfAnElementBelowTheThreshold() {
        final Element[] ordered = inMergeOrder("S", "Cl");
        final PossibleElement[] merged = PossibleElement.merge(new PossibleElement[]{
                new PossibleElement(ordered[0], 2f),
                new PossibleElement(ordered[0], 0f),
                new PossibleElement(ordered[1], -5f, 1, 4)
        }, EPSILON);

        assertEquals(Optional.empty(), find(merged, ordered[1]).getLowerbound());
        assertEquals(Optional.empty(), find(merged, ordered[1]).getUpperbound());
    }
}
