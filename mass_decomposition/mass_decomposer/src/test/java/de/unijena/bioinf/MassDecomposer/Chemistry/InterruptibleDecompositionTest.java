/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Chair of Bioinformatics, Friedrich-Schilller University.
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
 *  You should have received a copy of the GNU Lesser General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.MassDecomposer.Chemistry;

import de.unijena.bioinf.ChemistryBase.chem.FormulaConstraints;
import de.unijena.bioinf.ChemistryBase.chem.Ionization;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class InterruptibleDecompositionTest {
    private static final Ionization PROTONATION = PrecursorIonType.fromString("[M+H]+").getIonization();
    private static final FormulaConstraints CONSTRAINTS = new FormulaConstraints("CHNOPSClBr");
    private static final double MZ = 1012.3456;
    private static final double TOLERANCE = 0.005;

    @Test
    void returnsTheSameFormulasAsWithoutCheck() throws InterruptedException {
        MassToFormulaDecomposer decomposer = new MassToFormulaDecomposer(CONSTRAINTS.getChemicalAlphabet());
        List<MolecularFormula> expected = decomposer.decomposeToFormulas(MZ, PROTONATION, TOLERANCE, CONSTRAINTS);
        AtomicInteger checks = new AtomicInteger();
        List<MolecularFormula> actual = decomposer.decomposeToFormulas(MZ, PROTONATION, TOLERANCE, CONSTRAINTS, checks::incrementAndGet);
        assertTrue(expected.size() > 10_000, "the mass needs many decompositions, has " + expected.size());
        assertEquals(expected, actual);
        assertTrue(checks.get() > 1, "the check must run repeatedly, ran " + checks.get() + " times");
    }

    @Test
    void stopsWhenTheCheckThrows() {
        MassToFormulaDecomposer decomposer = new MassToFormulaDecomposer(CONSTRAINTS.getChemicalAlphabet());
        AtomicInteger checks = new AtomicInteger();
        assertThrows(InterruptedException.class, () -> decomposer.decomposeToFormulas(MZ, PROTONATION, TOLERANCE, CONSTRAINTS, () -> {
            if (checks.incrementAndGet() == 2) throw new InterruptedException();
        }));
        assertEquals(2, checks.get());
    }
}
