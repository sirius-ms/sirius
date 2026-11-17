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
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Lookups in the table selection cache run concurrently from many threads while the cache occasionally grows.
 * Every lookup must return a selection that contains all requested elements, and a lookup for elements that a
 * cached selection already covers must return the first such selection in cache order.
 */
public class TableSelectionCacheConcurrencyTest {

    @Test
    public void concurrentLookupsContainTheRequestedElements() throws Exception {
        final PeriodicTable table = new PeriodicTable(PeriodicTable.getInstance());
        final int nElements = Math.min(table.numberOfElements(), 60);
        final int threads = 8, lookupsPerThread = 20000;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicInteger checked = new AtomicInteger();
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; ++t) {
                final long seed = t;
                futures.add(pool.submit(() -> {
                    final Random random = new Random(seed);
                    start.await();
                    for (int i = 0; i < lookupsPerThread; ++i) {
                        final BitSet query = new BitSet();
                        // mostly common elements, now and then a rare one that makes the cache grow
                        final int n = 1 + random.nextInt(5);
                        for (int k = 0; k < n; ++k)
                            query.set(random.nextInt(i % 50 == 0 ? nElements : 8));
                        final TableSelection selection = table.getSelectionFor(query);
                        final BitSet mask = selection.getBitMask();
                        for (int e = query.nextSetBit(0); e >= 0; e = query.nextSetBit(e + 1))
                            assertTrue("selection " + selection + " lacks element " + table.get(e), mask.get(e));
                        checked.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) f.get(2, TimeUnit.MINUTES);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(threads * lookupsPerThread, checked.get());
        assertTrue("the cache must have grown during the run", cachedSelections(table.cache).size() > 2);
    }

    @Test
    public void coveredLookupsReturnTheFirstMatchingCachedSelection() throws Exception {
        final PeriodicTable table = new PeriodicTable(PeriodicTable.getInstance());
        for (String alphabet : new String[]{"CHNOPSCl", "CHNOFBrI", "CHNOPSClBrIFNaK", "CHNOFeCuZnMnCoNiMg", "CHOSiBSeAsLiCaAl"})
            table.getSelectionFor(TableSelection.fromString(table, alphabet).getBitMask());
        final List<TableSelection> rows = cachedSelections(table.cache);
        assertTrue(rows.size() >= 3);
        final Random random = new Random(7);
        int covered = 0;
        for (int round = 0; round < 3000; ++round) {
            final TableSelection source = rows.get(random.nextInt(rows.size()));
            final BitSet query = new BitSet();
            final BitSet sourceMask = source.getBitMask();
            for (int e = sourceMask.nextSetBit(0); e >= 0; e = sourceMask.nextSetBit(e + 1))
                if (random.nextInt(3) == 0) query.set(e);
            TableSelection expected = null;
            for (TableSelection row : rows) {
                if (containsAll(row.getBitMask(), query)) {
                    expected = row;
                    break;
                }
            }
            assertNotNull(expected);
            assertSame(expected, table.getSelectionFor(query));
            ++covered;
        }
        assertEquals(3000, covered);
        assertEquals("covered lookups must not change the cache", rows.size(), cachedSelections(table.cache).size());
    }

    @Test
    public void selectionExtendedOutsideTheCacheIsFound() throws Exception {
        final PeriodicTable table = new PeriodicTable(PeriodicTable.getInstance());
        final TableSelection chnops = table.getSelectionFor(TableSelection.fromString(table, "CHNOPS").getBitMask());
        final Element selenium = table.getByName("Se");
        assertFalse(chnops.getBitMask().get(selenium.getId()));
        // a selection grows in place, e.g. when a formula with a new element is built from it
        chnops.extendElements(selenium);
        final int sizeBefore = cachedSelections(table.cache).size();
        final BitSet query = TableSelection.fromString(table, "CHSe").getBitMask();
        assertSame(chnops, table.getSelectionFor(query));
        assertEquals(sizeBefore, cachedSelections(table.cache).size());
    }

    private static boolean containsAll(BitSet mask, BitSet query) {
        final BitSet missing = (BitSet) query.clone();
        missing.andNot(mask);
        return missing.isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static List<TableSelection> cachedSelections(TableSelectionCache cache) throws Exception {
        final Field field = TableSelectionCache.class.getDeclaredField("cache");
        field.setAccessible(true);
        return (List<TableSelection>) field.get(cache);
    }
}
