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

import de.unijena.bioinf.ChemistryBase.chem.Ionization;
import de.unijena.bioinf.ChemistryBase.chem.PeriodicTable;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class PossibleAdductsTest {

    @Test
    public void adductsOfAnIonizationAreTheMatchingSubset() {
        PossibleAdducts adducts = new PossibleAdducts(PeriodicTable.getInstance().getAdductsAndUnKnowns());
        Set<Ionization> ionizations = adducts.getAdducts().stream().map(PrecursorIonType::getIonization).collect(Collectors.toSet());
        assertTrue(ionizations.size() > 3);
        for (Ionization ionization : ionizations) {
            Set<PrecursorIonType> expected = adducts.getAdducts().stream()
                    .filter(a -> a.getIonization().equals(ionization)).collect(Collectors.toSet());
            assertFalse(expected.isEmpty());
            assertEquals(expected, adducts.getAdducts(ionization));
        }
        assertTrue(adducts.getAdducts(PrecursorIonType.fromString("[M+Cs]+").getIonization()).isEmpty());
    }

    @Test
    public void resultIsAnIndependentMutableSet() {
        PossibleAdducts adducts = new PossibleAdducts(PrecursorIonType.fromString("[M+H]+"), PrecursorIonType.fromString("[M-H2O+H]+"),
                PrecursorIonType.fromString("[M+Na]+"));
        Ionization protonation = PrecursorIonType.fromString("[M+H]+").getIonization();
        Set<PrecursorIonType> result = adducts.getAdducts(protonation);
        assertEquals(2, result.size());
        assertTrue(result instanceof HashSet);
        result.clear();
        assertEquals(2, adducts.getAdducts(protonation).size());
        assertEquals(3, adducts.size());
    }
}
