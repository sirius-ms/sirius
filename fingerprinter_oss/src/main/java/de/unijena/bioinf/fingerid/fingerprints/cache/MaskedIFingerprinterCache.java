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

package de.unijena.bioinf.fingerid.fingerprints.cache;

import de.unijena.bioinf.ChemistryBase.fp.CdkFingerprintVersion;
import de.unijena.bioinf.ChemistryBase.fp.MaskedFingerprintVersion;
import de.unijena.bioinf.fingerid.Fingerprinter;
import de.unijena.bioinf.fingerid.fingerprints.ReducedSubstructureFingerprinter;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.openscience.cdk.exception.CDKException;
import org.openscience.cdk.fingerprint.IFingerprinter;
import org.openscience.cdk.fingerprint.SubstructureFingerprinter;

import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.stream.IntStream;

/**
 * Fingerprinters that compute only the bits of a fingerprint mask, shared between threads where that is safe.
 * <p>
 * SMARTS-based fingerprinters ({@link SubstructureFingerprinter} and its subclasses) are replaced by one
 * {@link ReducedSubstructureFingerprinter} per type, holding only the patterns of masked bits, and that one instance
 * serves all threads at once. Fingerprints computed through this cache are correct only after masking with
 * {@link #getMask()} (or a mask it {@link #covers(MaskedFingerprintVersion) covers}).
 * <p>
 * Sharing is safe because a SMARTS fingerprinter holds nothing but compiled patterns that never change after
 * construction: CDK's {@code DfPattern} copies its search state ({@code DfState}) on every match, the preparation
 * ({@code SmartsPattern.prepare}) writes only to the target molecule, which belongs to the calling thread, and the
 * one lazily set field ({@code Expr.ptrn} of a recursive SMARTS) is a benign race on an object with final fields. CDK
 * does not document this as a guarantee; {@code MaskedIFingerprinterCacheTest} checks it under concurrency.
 * <p>
 * All other types keep one instance per concurrent caller, pooled like {@link NonBlockingIFingerprinterCache}: a
 * caller never waits, and up to {@code cacheSize} instances per type are kept for reuse. CDK documents
 * {@code PubchemFingerprinter} as not thread-safe, and the ECFP fingerprinter keeps per-molecule state in its
 * {@code CircularFingerprinter}. These types are small (below 0.5 MB per instance).
 */
public class MaskedIFingerprinterCache implements IFingerprinterCache {
    @Getter
    private final MaskedFingerprintVersion mask;
    /** one instance per SMARTS type, used by all threads at once */
    private final Map<CdkFingerprintVersion.USED_FINGERPRINTS, IFingerprinter> shared;
    /** per-caller instances of all other types */
    private final Map<CdkFingerprintVersion.USED_FINGERPRINTS, Queue<IFingerprinter>> pools;

    public MaskedIFingerprinterCache(@NotNull MaskedFingerprintVersion mask, int cacheSize) {
        if (!(mask.getMaskedFingerprintVersion() instanceof CdkFingerprintVersion cdkVersion))
            throw new IllegalArgumentException("Mask must be defined on a CdkFingerprintVersion but was: " + mask.getMaskedFingerprintVersion());
        this.mask = mask;

        final EnumMap<CdkFingerprintVersion.USED_FINGERPRINTS, IFingerprinter> shared = new EnumMap<>(CdkFingerprintVersion.USED_FINGERPRINTS.class);
        final EnumMap<CdkFingerprintVersion.USED_FINGERPRINTS, Queue<IFingerprinter>> pools = new EnumMap<>(CdkFingerprintVersion.USED_FINGERPRINTS.class);
        for (CdkFingerprintVersion.USED_FINGERPRINTS type : CdkFingerprintVersion.USED_FINGERPRINTS.values()) {
            if (cdkVersion.isFingerprintTypeInUse(type) && Fingerprinter.getFingerprinter(type) instanceof SubstructureFingerprinter full) {
                final String[] smarts = new String[full.getSize()];
                for (int i = 0; i < smarts.length; i++)
                    smarts[i] = full.getSubstructure(i);
                final int offset = cdkVersion.getOffsetFor(type);
                final int[] maskedBits = IntStream.range(0, smarts.length).filter(i -> mask.hasProperty(offset + i)).toArray();
                shared.put(type, new ReducedSubstructureFingerprinter(smarts, maskedBits));
            } else {
                pools.put(type, new ArrayBlockingQueue<>(Math.max(1, cacheSize)));
            }
        }
        this.shared = Collections.unmodifiableMap(shared);
        this.pools = Collections.unmodifiableMap(pools);
    }

    /**
     * @return true if every bit of {@code other} is computed by the fingerprinters of this cache
     */
    public boolean covers(@NotNull MaskedFingerprintVersion other) {
        if (!mask.getMaskedFingerprintVersion().compatible(other.getMaskedFingerprintVersion()))
            return false;
        for (int absoluteIndex : other.allowedIndizes())
            if (!mask.hasProperty(absoluteIndex))
                return false;
        return true;
    }

    @Override
    public <R> R applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS type, Function<IFingerprinter, R> function) throws CDKException {
        final IFingerprinter sharedFingerprinter = shared.get(type);
        if (sharedFingerprinter != null)
            return function.apply(sharedFingerprinter);

        final Queue<IFingerprinter> pool = pools.get(type);
        IFingerprinter fingerprinter = pool.poll();
        if (fingerprinter == null)
            fingerprinter = Fingerprinter.getFingerprinter(type);
        try {
            return function.apply(fingerprinter);
        } finally {
            pool.offer(fingerprinter);
        }
    }
}
