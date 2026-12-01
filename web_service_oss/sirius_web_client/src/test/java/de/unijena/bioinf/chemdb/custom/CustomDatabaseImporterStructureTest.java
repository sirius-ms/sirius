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

package de.unijena.bioinf.chemdb.custom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openscience.cdk.silent.SilentChemObjectBuilder;
import org.openscience.cdk.smiles.SmilesGenerator;
import org.openscience.cdk.smiles.SmilesParser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Structures of the custom database import: an InChI row yields the same InChI and InChIKey as the
 * SMILES row of the same compound, both computed from the parsed structure.
 */
public class CustomDatabaseImporterStructureTest {

    private static SmilesParser smilesParser() {
        SmilesParser parser = new SmilesParser(SilentChemObjectBuilder.getInstance());
        parser.kekulise(true);
        return parser;
    }

    // E double bond, defined stereocenters and a heteroaromatic ring system
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CN1C=NC2=C1C(=O)N(C(=O)N2C)C | InChI=1S/C8H10N4O2/c1-10-4-9-6-5(10)7(13)12(3)8(14)11(6)2/h4H,1-3H3 | RYYVLZVUVIJVGH",
            "COC1=C(C=CC(=C1)/C=C/C(=O)O)O | InChI=1S/C10H10O4/c1-14-9-6-7(2-4-8(9)11)3-5-10(12)13/h2-6,11H,1H3,(H,12,13)/b5-3+ | KSEBMYQBYZTDHS",
            "C1=CC=C2C(=C1)C(=CN2)C[C@@H](C(=O)O)N | InChI=1S/C11H12N2O2/c12-9(11(14)15)5-7-6-13-10-4-2-1-3-8(7)10/h1-4,6,9,13H,5,12H2,(H,14,15)/t9-/m0/s1 | QIVBCDIJIAJPQS",
            "C1[C@H](OC2=CC(=CC(=C2C1=O)O)O)C3=CC=C(C=C3)O | InChI=1S/C15H12O5/c16-9-3-1-8(2-4-9)13-7-12(19)15-11(18)5-10(17)6-14(15)20-13/h1-6,13,16-18H,7H2/t13-/m0/s1 | FTVWIRXFELQLPI"
    })
    public void inChIRowGetsTheKeyOfTheSmilesRow(String smiles, String inChI, String publishedKey2D) throws Exception {
        CustomDatabaseImporter.Molecule fromSmiles = CustomDatabaseImporter.moleculeFromSmiles(smiles, smilesParser());
        CustomDatabaseImporter.Molecule fromInChI = CustomDatabaseImporter.moleculeFromInChI(inChI, SmilesGenerator.generic().aromatic());

        assertNotNull(fromInChI.getInchi().key);
        assertEquals(publishedKey2D, fromInChI.getInchi().key2D());
        assertEquals(fromSmiles.getInchi().key, fromInChI.getInchi().key);
        assertEquals(fromSmiles.getInchi().in3D, fromInChI.getInchi().in3D);
    }

    @Test
    public void mainLayerEndsBeforeChargeProtonationStereoAndIsotopeLayers() {
        String main = "C11H12N2O2/c12-9(11(14)15)5-7-6-13-10-4-2-1-3-8(7)10/h1-4,6,9,13H,5,12H2,(H,14,15)";
        assertEquals(main, CustomDatabaseImporter.mainLayer("InChI=1S/" + main));
        assertEquals(main, CustomDatabaseImporter.mainLayer("InChI=1S/" + main + "/t9-/m0/s1"));
        assertEquals(main, CustomDatabaseImporter.mainLayer("InChI=1S/" + main + "/p+1/t9-/m0/s1"));
        assertEquals("C2H6O/c1-2-3/h3H,2H2,1H3", CustomDatabaseImporter.mainLayer("InChI=1S/C2H6O/c1-2-3/h3H,2H2,1H3/i1D"));
        assertEquals("C4H12N/c1-5(2,3)4/h1-4H3", CustomDatabaseImporter.mainLayer("InChI=1S/C4H12N/c1-5(2,3)4/h1-4H3/q+1"));
    }

    @Test
    public void mainLayerOfNonStandardInChIEqualsTheStandardOne() {
        assertEquals(CustomDatabaseImporter.mainLayer("InChI=1S/CH5N/c1-2/h2H2,1H3"),
                CustomDatabaseImporter.mainLayer("InChI=1/CH5N/c1-2/h2H2,1H3/fCH5N/h2H2"));
    }
}
