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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MolecularFormulaIsEmptyTest {

    @Test
    void emptyFormulasAreEmpty() {
        assertTrue(MolecularFormula.emptyFormula().isEmpty());
        assertTrue(MolecularFormula.parseOrThrow("").isEmpty());
        MolecularFormula ethanol = MolecularFormula.parseOrThrow("C2H6O");
        assertTrue(ethanol.subtract(ethanol).isEmpty());
    }

    @Test
    void copyOfAZeroedMutableFormulaIsEmpty() {
        // the copy keeps the mutable formula's buffer with its trailing zeros
        MutableMolecularFormula zeroed = new MutableMolecularFormula(MolecularFormula.parseOrThrow("C2H6O"));
        zeroed.setByName("C", 0);
        zeroed.setByName("H", 0);
        zeroed.setByName("O", 0);
        assertTrue(zeroed.isEmpty());
        assertTrue(MolecularFormula.from(zeroed).isEmpty());
    }

    @Test
    void formulasWithAnyNonZeroCountAreNotEmpty() {
        assertFalse(MolecularFormula.parseOrThrow("C").isEmpty());
        assertFalse(MolecularFormula.parseOrThrow("H2O").isEmpty());
        assertFalse(MolecularFormula.parseOrThrow("C2H6O").subtract(MolecularFormula.parseOrThrow("C2H6")).isEmpty());
        MutableMolecularFormula partlyZeroed = new MutableMolecularFormula(MolecularFormula.parseOrThrow("C2H6O"));
        partlyZeroed.setByName("C", 0);
        partlyZeroed.setByName("H", 0);
        assertFalse(MolecularFormula.from(partlyZeroed).isEmpty());
    }

    @Test
    void formulasWithNegativeCountsAreNotEmpty() {
        assertFalse(MolecularFormula.parseOrThrow("H").subtract(MolecularFormula.parseOrThrow("C")).isEmpty());
        assertFalse(MolecularFormula.parseOrThrow("C").subtract(MolecularFormula.parseOrThrow("H2O")).isEmpty());
    }
}
