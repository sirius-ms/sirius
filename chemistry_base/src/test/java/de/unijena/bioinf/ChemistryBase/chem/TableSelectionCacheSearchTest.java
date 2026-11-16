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
import java.lang.reflect.Method;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

/**
 * The selection search must pick the same cached selection as the original search, which cloned the query
 * for every cached selection, and must leave the query and the cached masks untouched.
 */
public class TableSelectionCacheSearchTest {

    @Test
    public void searchMatchesLegacySearch() throws Exception {
        PeriodicTable table = new PeriodicTable(PeriodicTable.getInstance());
        TableSelectionCache cache = table.cache;
        for (String alphabet : new String[]{"CHNOPSCl", "CHNOFBrI", "CHNOPSClBrIFNaKSi", "CHNOFeCuZnMnCoNiMg", "CHOSiBSeAsLiCaAl"})
            table.getSelectionFor(TableSelection.fromString(table, alphabet).getBitMask());

        List<TableSelection> rows = cachedSelections(cache);
        assertTrue(rows.size() >= 3);
        Method search = TableSelectionCache.class.getDeclaredMethod("searchForSelection", BitSet.class);
        search.setAccessible(true);

        Random random = new Random(42);
        int optimal = 0, extensible = 0;
        for (int round = 0; round < 2000; ++round) {
            BitSet query = new BitSet();
            int n = random.nextInt(8);
            for (int i = 0; i < n; ++i) query.set(random.nextInt(round % 2 == 0 ? 20 : 90));
            BitSet queryBefore = (BitSet) query.clone();
            BitSet[] masksBefore = rows.stream().map(r -> (BitSet) r.getBitMask().clone()).toArray(BitSet[]::new);

            Object result = search.invoke(cache, query);
            Object[] expected = legacySearch(rows, query, TableSelectionCache.DEFAULT_MAX_COMPOMERE_SIZE);

            assertSame(expected[0], read(result, "selection"));
            assertEquals(expected[1], read(result, "optimal"));
            assertEquals(queryBefore, query);
            for (int i = 0; i < rows.size(); ++i) assertEquals(masksBefore[i], rows.get(i).getBitMask());
            if ((Boolean) expected[1]) ++optimal;
            else if (expected[0] != null) ++extensible;
        }
        // all three outcomes (contained, extensible, no candidate) must actually have been exercised
        assertTrue(optimal > 0);
        assertTrue(extensible > 0);
        assertTrue(optimal + extensible < 2000);
    }

    /** The original searchForSelection. */
    private static Object[] legacySearch(List<TableSelection> rows, BitSet bitset, int defaultCompomereSize) {
        int min2add = Integer.MAX_VALUE;
        TableSelection best = null;
        for (TableSelection selection : rows) {
            final BitSet mask = selection.bitmask;
            final BitSet diff = (BitSet) bitset.clone();
            diff.andNot(mask);
            final int toAdd = diff.cardinality();
            if (toAdd == 0) return new Object[]{selection, true};
            if (toAdd + mask.cardinality() <= defaultCompomereSize && toAdd < min2add) {
                min2add = toAdd;
                best = selection;
            }
        }
        return new Object[]{best, false};
    }

    @SuppressWarnings("unchecked")
    private static List<TableSelection> cachedSelections(TableSelectionCache cache) throws Exception {
        Field field = TableSelectionCache.class.getDeclaredField("cache");
        field.setAccessible(true);
        return (List<TableSelection>) field.get(cache);
    }

    private static Object read(Object searchResult, String name) throws Exception {
        Field field = searchResult.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(searchResult);
    }
}
