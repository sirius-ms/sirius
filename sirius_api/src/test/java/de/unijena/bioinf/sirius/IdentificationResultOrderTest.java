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

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.ft.FTree;
import de.unijena.bioinf.sirius.scores.SiriusScore;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;

/**
 * Resolving the adducts of one tree gives several results with exactly the same score. Their order must not depend
 * on the order in which they were produced: higher score first, then the simpler ion type
 * ({@link PrecursorIonType#ionTypeComparator}), then the formula.
 */
public class IdentificationResultOrderTest {

    @Test
    public void tiesAreOrderedBySimplestIonTypeIndependentOfInputOrder() {
        List<String> expected = List.of(
                "C10H20O",  // higher score always first
                "C8H12",    // [M+H]+: plain protonation
                "C8H9",     // [M+NH3+H]+: ammonium adduct, preferred by the ion type order
                "C8H14O",   // [M-H2O+H]+: in-source loss only, smaller loss first
                "C8H16O2",  // [M-H4O2+H]+
                "C7H10",    // [M+CH2O2+H]+: other adduct
                "C4H6",     // [2M+H]+: multimer last
                "C9H16");   // lower score
        List<IdentificationResult> results = new ArrayList<>(List.of(
                result("C10H20O", "[M+H]+", 99.0),
                result("C8H12", "[M+H]+", 54.14),
                result("C8H9", "[M+NH3+H]+", 54.14),
                result("C8H14O", "[M-H2O+H]+", 54.14),
                result("C8H16O2", "[M-H4O2+H]+", 54.14),
                result("C7H10", "[M+CH2O2+H]+", 54.14),
                result("C4H6", "[2M+H]+", 54.14),
                result("C9H16", "[M+H]+", 1.0)));
        Random random = new Random(1);
        for (int i = 0; i < 50; ++i) {
            Collections.shuffle(results, random);
            List<IdentificationResult> sorted = new ArrayList<>(results);
            sorted.sort(IdentificationResult.RANKING);
            assertEquals(expected, sorted.stream().map(r -> r.getMolecularFormula().toString()).toList());
        }
    }

    @Test
    public void equalIonTypesAreOrderedByFormula() {
        List<IdentificationResult> results = new ArrayList<>(List.of(
                result("C6H12O6", "[M+Na]+", 10.0), result("C5H8N4O3", "[M+Na]+", 10.0), result("C7H16O5", "[M+Na]+", 10.0)));
        for (int i = 0; i < 6; ++i) {
            Collections.rotate(results, 1);
            List<IdentificationResult> sorted = new ArrayList<>(results);
            sorted.sort(IdentificationResult.RANKING);
            assertEquals(List.of("C5H8N4O3", "C6H12O6", "C7H16O5"),
                    sorted.stream().map(r -> r.getMolecularFormula().toString()).toList());
        }
    }

    private static IdentificationResult result(String formula, String ionType, double score) {
        PrecursorIonType ion = PrecursorIonType.fromString(ionType);
        FTree tree = new FTree(MolecularFormula.parseOrThrow(formula), ion.getIonization());
        tree.setAnnotation(PrecursorIonType.class, ion);
        return new IdentificationResult(tree, new SiriusScore(score));
    }
}
