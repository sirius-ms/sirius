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

public class MolecularFormulaAddTest {
    private static final String[] FORMULAS = {
            "C6H12O6", "H2O", "CO2", "C17H19ClN2S", "HCl", "C9H8BrNO2", "C10H16N5O13P3", "Na", "C41H80NO8P", "NH3", "C2H4"
    };

    @Test
    public void sumsMatchElementwiseCountsAndCanonicalFormulas() {
        PeriodicTable table = PeriodicTable.getInstance();
        for (String l : FORMULAS) {
            for (String r : FORMULAS) {
                MolecularFormula left = MolecularFormula.parseOrThrow(l);
                MolecularFormula right = MolecularFormula.parseOrThrow(r);
                MolecularFormula sum = left.add(right);
                for (Element element : table)
                    assertEquals(l + "+" + r + " " + element, left.numberOf(element) + right.numberOf(element), sum.numberOf(element));
                MolecularFormula reparsed = MolecularFormula.parseOrThrow(sum.toString());
                assertEquals(reparsed, sum);
                assertEquals(reparsed.hashCode(), sum.hashCode());
                assertEquals(Double.doubleToLongBits(reparsed.getMass()), Double.doubleToLongBits(sum.getMass()));
                assertCanonical(sum);
            }
        }
    }

    @Test
    public void cancellingSumIsTrimmed() {
        MolecularFormula left = MolecularFormula.parseOrThrow("C6H12O6");
        MolecularFormula cancelling = MolecularFormula.parseOrThrow("O6").negate();
        MolecularFormula sum = left.add(cancelling);
        assertEquals(MolecularFormula.parseOrThrow("C6H12"), sum);
        assertCanonical(sum);
        assertTrue(left.add(left.negate()).isEmpty());
        assertEquals(0, left.add(left.negate()).buffer().length);
    }

    @Test
    public void sumDoesNotShareCountsWithItsOperands() {
        MutableMolecularFormula left = new MutableMolecularFormula(MolecularFormula.parseOrThrow("C6H12O6"));
        MutableMolecularFormula right = new MutableMolecularFormula(MolecularFormula.parseOrThrow("C2H4O"));
        MolecularFormula sum = left.add(right);
        short[] before = sum.buffer().clone();
        for (int i = 0; i < left.buffer().length; ++i) left.setAt(i, 99);
        for (int i = 0; i < right.buffer().length; ++i) right.setAt(i, 99);
        assertArrayEquals(before, sum.buffer());

        MolecularFormula a = MolecularFormula.parseOrThrow("C6H12O6");
        MolecularFormula b = MolecularFormula.parseOrThrow("C2H4O");
        MolecularFormula s = a.add(b);
        assertNotSame(a.buffer(), s.buffer());
        assertNotSame(b.buffer(), s.buffer());
    }

    private static void assertCanonical(MolecularFormula formula) {
        short[] buffer = formula.buffer();
        assertTrue(Arrays.toString(buffer), buffer.length == 0 || buffer[buffer.length - 1] != 0);
    }
}
