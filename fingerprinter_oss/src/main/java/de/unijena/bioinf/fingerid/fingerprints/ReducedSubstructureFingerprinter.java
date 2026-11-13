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

package de.unijena.bioinf.fingerid.fingerprints;

import org.jetbrains.annotations.NotNull;
import org.openscience.cdk.exception.CDKException;
import org.openscience.cdk.fingerprint.*;
import org.openscience.cdk.interfaces.IAtomContainer;

import java.util.BitSet;
import java.util.Map;

/**
 * A SMARTS fingerprinter that matches only a subset of the patterns of a full {@link SubstructureFingerprinter}.
 * <p>
 * Each bit of a substructure fingerprint is one independent SMARTS match, so leaving out patterns does not change the
 * remaining bits. The fingerprint keeps the length and bit positions of the full fingerprinter; bits outside the subset
 * are never set. Use it only where those bits are masked away afterwards.
 * <p>
 * Every compiled SMARTS pattern costs heap (about 8 KB on average for Klekota-Roth and the in-silico patterns).
 * Compiling only the patterns that survive the CSI:FingerID mask makes an instance about three times smaller and the
 * computation about three times faster. Like the wrapped {@link SubstructureFingerprinter}, an instance holds no
 * per-molecule state and can be shared between threads (see {@link de.unijena.bioinf.fingerid.fingerprints.cache.MaskedIFingerprinterCache}).
 */
public class ReducedSubstructureFingerprinter extends AbstractFingerprinter implements IFingerprinter {
    /** null if no pattern is selected; CDK refuses a SubstructureFingerprinter without patterns */
    private final SubstructureFingerprinter reduced;
    /** position of each pattern of {@link #reduced} in the full fingerprinter */
    private final int[] fullIndices;
    private final int fullSize;

    /**
     * @param smartsOfFull SMARTS of all patterns of the full fingerprinter, in bit order
     * @param fullIndices  sorted bit positions (relative to the full fingerprinter) to compute
     */
    public ReducedSubstructureFingerprinter(@NotNull String[] smartsOfFull, int @NotNull [] fullIndices) {
        this.fullIndices = fullIndices.clone();
        this.fullSize = smartsOfFull.length;
        final String[] subset = new String[fullIndices.length];
        for (int i = 0; i < fullIndices.length; i++)
            subset[i] = smartsOfFull[fullIndices[i]];
        this.reduced = subset.length == 0 ? null : new SubstructureFingerprinter(subset);
    }

    @Override
    public IBitFingerprint getBitFingerprint(IAtomContainer molecule) throws CDKException {
        final BitSet full = new BitSet(fullSize);
        if (reduced == null)
            return new BitSetFingerprint(full);
        final BitSet matches = reduced.getBitFingerprint(molecule).asBitSet();
        for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1))
            full.set(fullIndices[i]);
        return new BitSetFingerprint(full);
    }

    @Override
    public ICountFingerprint getCountFingerprint(IAtomContainer molecule) {
        throw new UnsupportedOperationException("Count fingerprints are not supported by the reduced fingerprinter.");
    }

    @Override
    public Map<String, Integer> getRawFingerprint(IAtomContainer molecule) {
        throw new UnsupportedOperationException("Raw fingerprints are not supported by the reduced fingerprinter.");
    }

    @Override
    public int getSize() {
        return fullSize;
    }
}
