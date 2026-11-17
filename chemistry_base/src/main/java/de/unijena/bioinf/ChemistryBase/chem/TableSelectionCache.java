
/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schilller University.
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
 *  You should have received a copy of the GNU General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.ChemistryBase.chem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.locks.ReentrantLock;



class TableSelectionCache {
	
	final static int DEFAULT_MAX_COMPOMERE_SIZE = 12;
	final static String DEFAULT_ALPHABET = "CHNOPS";
	final static String START_SET = "HCNO";
    final static String[] START_SET_ARRAY = new String[]{"H", "C", "N", "O"};
	
	private final ArrayList<TableSelection> cache;
	private final int defaultCompomereSize;
	private final PeriodicTable table;
	/** guards every change of the cache and of its selections */
	private final ReentrantLock lock;
	/**
	 * The cached selections with a copy of their element masks, in cache order, for lookups without a lock.
	 * Replaced under the lock after every change. Selections only ever gain elements, so a copy taken earlier is a
	 * subset of the current mask: a selection found through it always contains the requested elements.
	 */
	private volatile Entry[] snapshot;
	
	
	TableSelectionCache(PeriodicTable table, int defaultCompomereSize) {
		this.cache = new ArrayList<TableSelection>();
		this.defaultCompomereSize = defaultCompomereSize;
		this.table = table;
		this.lock = new ReentrantLock();
		this.snapshot = new Entry[0];
	}

    void addDefaultAlphabet() {
		lock.lock();
		try {
			cache.add(TableSelection.fromString(table, DEFAULT_ALPHABET));
			refreshSnapshot();
		} finally {
			lock.unlock();
		}
    }
	
	void clearCache() {
		lock.lock();
		try {
			cache.clear();
			cache.add(TableSelection.fromString(table, DEFAULT_ALPHABET));
			refreshSnapshot();
		} finally {
			lock.unlock();
		}
	}
	
	TableSelection getSelectionFor(BitSet bitset) {
		// the cache rarely changes, so nearly every lookup is answered here, without taking a lock
		final long[] query = bitset.toLongArray();
		for (Entry entry : snapshot) {
			if (containsAll(entry.bitmask, query)) return entry.selection;
		}
		lock.lock();
		try {
			// also finds a selection that grew outside the cache since the last snapshot; extending it adds nothing
			final SearchResult result = searchForSelection(bitset);
			final TableSelection selection = result.selection == null ? addToCache(bitset) : extendCache(bitset, result.selection);
			refreshSnapshot();
			return selection;
		} finally {
			lock.unlock();
		}
	}

	private static boolean containsAll(long[] mask, long[] query) {
		for (int i = 0; i < query.length; ++i) {
			final long maskWord = i < mask.length ? mask[i] : 0L;
			if ((query[i] & ~maskWord) != 0) return false;
		}
		return true;
	}

	/** must be called with the lock held */
	private void refreshSnapshot() {
		final Entry[] entries = new Entry[cache.size()];
		for (int i = 0; i < entries.length; ++i) {
			final TableSelection selection = cache.get(i);
			entries[i] = new Entry(selection, selection.bitmask.toLongArray());
		}
		snapshot = entries;
	}

	/** a cached selection with a copy of its element mask as {@link BitSet#toLongArray()} words */
	private record Entry(TableSelection selection, long[] bitmask) {
	}
	
	private SearchResult searchForSelection(BitSet bitset) {
		int min2add = Integer.MAX_VALUE;
		TableSelection best = null;
		BitSet scratch = null;
		boolean reuseScratch = true;
		for (TableSelection selection : cache) {
			final BitSet mask = selection.bitmask;
			final BitSet diff;
			if (reuseScratch && scratch != null && mask != null && mask.getClass() == BitSet.class) {
				// the previous difference is a subset of the unchanged query, so or-ing restores the query
				scratch.or(bitset);
				diff = scratch;
			} else {
				diff = (BitSet)bitset.clone();
			}
			// BitSet subclasses could change the query in their callbacks; keep cloning for them
			if (bitset.getClass() != BitSet.class || mask == null || mask.getClass() != BitSet.class) {
				reuseScratch = false;
			} else if (reuseScratch) {
				scratch = diff;
			}
			diff.andNot(mask);
			final int toAdd = diff.cardinality();
			if (toAdd == 0) return new SearchResult(selection, true);
			if (toAdd + mask.cardinality() <= defaultCompomereSize && toAdd < min2add) {
				min2add = toAdd;
				best = selection;
			}
		}
		return new SearchResult(best, false);
	}
	
	private final static class SearchResult {
		private final TableSelection selection;
		private final boolean optimal;
		private SearchResult(TableSelection selection, boolean optimal) {
			this.selection = selection;
			this.optimal = optimal;
		}
	}

	TableSelection addToCache(TableSelection selection) {
		lock.lock();
		try {
			final SearchResult result = searchForSelection(selection.bitmask);
			final TableSelection cached;
			if (result.selection!=null && result.selection.isSubsetOf(selection)) {
				result.selection.replace(selection);
				cached = result.selection;
			} else {
				cache.add(selection);
				cached = selection;
			}
			refreshSnapshot();
			return cached;
		} finally {
			lock.unlock();
		}
	}
	
	private TableSelection addToCache(BitSet bitset) {
        final boolean commonPt = !(Arrays.asList(table.getAllByName(START_SET_ARRAY)).contains(null));
		final TableSelection newSelection = TableSelection.fromString(table, commonPt ? START_SET : "");
		extendCache(bitset, newSelection);
		cache.add(newSelection);
		return newSelection;
	}
	
	private TableSelection extendCache(BitSet bitset, TableSelection selection) {
		final BitSet toAdd = ((BitSet)bitset.clone());
		toAdd.andNot(selection.bitmask);
		final Element[] elements = new Element[toAdd.cardinality()];
		int k=0;
		for (int i = toAdd.nextSetBit(0); i >= 0; i = toAdd.nextSetBit(i+1)) {
		     elements[k++] = table.get(i);
		}
		selection.extendElements(elements);
		return selection;
	}
	
	
}
