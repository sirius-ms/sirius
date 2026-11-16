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

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The hash code is part of hash-based collections that may be persisted or compared across versions,
 * so its value must stay {@code Objects.hash(ionization, inSourceFragmentation, adduct, special, multimere)}.
 */
public class PrecursorIonTypeHashCodeTest {

    @Test
    public void hashCodeKeepsItsValue() throws Exception {
        List<PrecursorIonType> types = new ArrayList<>(PeriodicTable.getInstance().getAdductsAndUnKnowns());
        for (String name : new String[]{"[M+H]+", "[M-H]-", "[2M+Na]+", "[3M+K]+", "[M-H2O+H]+", "[M+H3N+H]+",
                "[M+Cl]-", "[M+CH2O2-H]-", "[M]+", "[M]-", "[M+?]+", "[M+?]-", "[2M-H2O+NH4]+"})
            types.add(PrecursorIonType.fromString(name));
        types.add(PrecursorIonType.unknown(1));
        types.add(PrecursorIonType.unknown(-1));
        assertTrue(types.size() > 20);
        for (PrecursorIonType type : types)
            assertEquals(type.toString(), legacyHash(type), type.hashCode());
    }

    private static int legacyHash(PrecursorIonType type) throws Exception {
        return Objects.hash(field(type, "ionization"), field(type, "inSourceFragmentation"), field(type, "adduct"),
                field(type, "special"), field(type, "multimere"));
    }

    private static Object field(PrecursorIonType type, String name) throws Exception {
        Field field = PrecursorIonType.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(type);
    }
}
