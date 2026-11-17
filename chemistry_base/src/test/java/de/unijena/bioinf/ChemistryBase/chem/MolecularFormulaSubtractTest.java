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
 * Subtraction across different table selections must give exactly what {@code add(other.negate())} gives.
 */
public class MolecularFormulaSubtractTest {
    private static final String[][] ALPHABETS = {
            {"C", "H", "N", "O"}, {"O", "N", "C", "H"}, {"F", "Cl", "Br"}, {"P", "S", "Na", "Si"},
            {"C"}, {"H", "C", "O", "Na", "K", "Fe"}, {"Br", "C", "H", "O", "N"}
    };
    private static final int[][] COUNTS = {{0}, {1, 2, 3}, {-3, 0, 2}, {8, 0, 0}, {20, 41, 1, 7}};

    @Test
    public void mixedSelectionsMatchAddOfNegation() {
        PeriodicTable table = PeriodicTable.getInstance();
        for (String[] leftAlphabet : ALPHABETS) {
            for (String[] rightAlphabet : ALPHABETS) {
                for (int k = 0; k < COUNTS.length; ++k) {
                    MolecularFormula left = formula(table, leftAlphabet, COUNTS[k]);
                    MolecularFormula right = formula(table, rightAlphabet, COUNTS[(k + 1) % COUNTS.length]);
                    assertSameFormula(left.add(right.negate()), left.subtract(right));
                }
            }
        }
    }

    @Test
    public void parsedFormulasWithDifferentAlphabetsMatchAddOfNegation() {
        String[][] pairs = {
                {"C17H19ClN2S", "HCl"}, {"C6H12O6", "H2O"}, {"C9H8BrNO2", "CO2"}, {"C10H16N5O13P3", "H3PO4"},
                {"C41H80NO8P", "C5H14NO4P"}, {"C2H6O", "C2H6O"}, {"C8H10N4O2", "C8H10N4O2Br"}, {"Na", "C6H12O6"}
        };
        for (String[] pair : pairs) {
            MolecularFormula left = MolecularFormula.parseOrThrow(pair[0]);
            MolecularFormula right = MolecularFormula.parseOrThrow(pair[1]);
            assertSameFormula(left.add(right.negate()), left.subtract(right));
            assertEquals(left.add(right.negate()).toString(), left.subtract(right).toString());
        }
    }

    @Test
    public void resultDoesNotShareCountsWithMutableOperands() {
        PeriodicTable table = PeriodicTable.getInstance();
        MutableMolecularFormula left = new MutableMolecularFormula(formula(table, new String[]{"C", "H"}, new int[]{6, 12}));
        MutableMolecularFormula right = new MutableMolecularFormula(formula(table, new String[]{"O", "H"}, new int[]{2, 4}));
        MolecularFormula result = left.subtract(right);
        short[] before = result.buffer().clone();
        left.setAt(0, 7);
        right.setAt(0, 3);
        assertArrayEquals(before, result.buffer());
    }

    private static void assertSameFormula(MolecularFormula expected, MolecularFormula actual) {
        assertSame(expected.getTableSelection(), actual.getTableSelection());
        assertArrayEquals(expected.buffer(), actual.buffer());
        assertEquals(Double.doubleToLongBits(expected.getMass()), Double.doubleToLongBits(actual.getMass()));
        assertEquals(expected, actual);
        assertEquals(expected.hashCode(), actual.hashCode());
    }

    private static MolecularFormula formula(PeriodicTable table, String[] symbols, int[] counts) {
        TableSelection selection = new TableSelection(table, Arrays.asList(table.getAllByName(symbols)), true);
        short[] buffer = new short[selection.size()];
        for (int i = 0; i < buffer.length; ++i) buffer[i] = (short) counts[i % counts.length];
        return MolecularFormula.fromCompomer(selection, buffer);
    }
}
