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

package de.unijena.bioinf.ChemistryBase.chem;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

/**
 * {@link MolecularFormula#substitute(Element, Element)} has to move the count of the removed element to the replacing
 * one, also when the replacing element is not part of the formula's table selection. A selection that cannot take
 * another element is common: the selection cache keeps at most 12 elements per selection, and which elements share one
 * depends on what the process looked up before. The scorers' fluorine substitution of H relies on this (GitLab #1131).
 */
public class MolecularFormulaSubstituteTest {

    private final PeriodicTable table = PeriodicTable.getInstance();
    private final Element hydrogen = table.getByName("H");
    private final Element fluorine = table.getByName("F");

    @Test
    public void replacingElementMissingFromTheSelectionGetsTheCount() {
        // a selection of its own is not in the cache, so substitute always has to switch to another selection
        String[] withoutFluorine = {"H", "C", "N", "O", "Mg"};

        assertSubstituted("F", formula(withoutFluorine, 1, 0, 0, 0, 0));
        assertSubstituted("C2F4MgNO", formula(withoutFluorine, 4, 2, 1, 1, 1));
    }

    @Test
    public void replacingElementInTheSelectionGetsTheCountAdded() {
        assertSubstituted("C2F4", formula(new String[]{"H", "C", "F"}, 3, 2, 1));
    }

    @Test
    public void parsedFormulasAreSubstituted() {
        assertSubstituted("F2O", MolecularFormula.parseOrThrow("H2O"));
        assertSubstituted("C6F5ClO", MolecularFormula.parseOrThrow("C6H5ClO"));
    }

    @Test
    public void formulaWithoutTheRemovedElementIsReturnedAsItIs() {
        MolecularFormula carbonDioxide = MolecularFormula.parseOrThrow("CO2");
        assertSame(carbonDioxide, carbonDioxide.substitute(hydrogen, fluorine));
    }

    private void assertSubstituted(String expected, MolecularFormula formula) {
        MolecularFormula substituted = formula.substitute(hydrogen, fluorine);
        MolecularFormula expectedFormula = MolecularFormula.parseOrThrow(expected);
        assertEquals(formula + " with H replaced by F", expectedFormula, substituted);
        assertEquals(expectedFormula.getMass(), substituted.getMass(), 1e-9);
    }

    private MolecularFormula formula(String[] symbols, int... counts) {
        TableSelection selection = new TableSelection(table, Arrays.asList(table.getAllByName(symbols)), true);
        short[] buffer = new short[selection.size()];
        for (int i = 0; i < symbols.length; ++i)
            buffer[selection.indexOf(table.getByName(symbols[i]))] = (short) counts[i];
        return MolecularFormula.fromCompomer(selection, buffer);
    }
}
