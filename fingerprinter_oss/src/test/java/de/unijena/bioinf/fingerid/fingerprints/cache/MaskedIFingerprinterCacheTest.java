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

import de.unijena.bioinf.ChemistryBase.fp.ArrayFingerprint;
import de.unijena.bioinf.ChemistryBase.fp.CdkFingerprintVersion;
import de.unijena.bioinf.ChemistryBase.fp.MaskedFingerprintVersion;
import de.unijena.bioinf.fingerid.fingerprints.FixedFingerprinter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class MaskedIFingerprinterCacheTest {
    private static final CdkFingerprintVersion CDK = CdkFingerprintVersion.getDefault();

    private static MaskedFingerprintVersion randomMask(long seed, double fraction) {
        final MaskedFingerprintVersion.Builder b = MaskedFingerprintVersion.buildMaskFor(CDK);
        b.disableAll();
        final Random r = new Random(seed);
        for (int i = 0; i < CDK.size(); i++)
            if (r.nextDouble() < fraction) b.enable(i);
        return b.toMask();
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.05, 0.3, 1.0})
    void maskedFingerprintsEqualFullFingerprintsAfterMasking(double fraction) {
        final MaskedFingerprintVersion mask = randomMask(42, fraction);
        final FixedFingerprinter full = new FixedFingerprinter(CDK, IFingerprinterCache.NOOP_CACHE);
        final FixedFingerprinter reduced = new FixedFingerprinter(CDK, new MaskedIFingerprinterCache(mask, 2));

        int setBits = 0;
        for (String smiles : FingerprinterCacheTests.SMILES) {
            final ArrayFingerprint expected = mask.mask(full.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles)));
            final ArrayFingerprint actual = mask.mask(reduced.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles)));
            assertArrayEquals(expected.toIndizesArray(), actual.toIndizesArray(), smiles);
            setBits += expected.cardinality();
        }
        assertTrue(setBits > 0, "test molecules set no masked bit, comparison would be vacuous");
    }

    @Test
    void typeWithoutMaskedBitsSetsNoBits() {
        final int offset = CDK.getOffsetFor(CdkFingerprintVersion.USED_FINGERPRINTS.KLEKOTA_ROTH);
        final int length = CdkFingerprintVersion.USED_FINGERPRINTS.KLEKOTA_ROTH.length;
        final MaskedFingerprintVersion.Builder b = MaskedFingerprintVersion.buildMaskFor(CDK);
        b.enableAll();
        for (int i = offset; i < offset + length; i++) b.disable(i);
        final MaskedFingerprintVersion mask = b.toMask();

        final FixedFingerprinter full = new FixedFingerprinter(CDK, IFingerprinterCache.NOOP_CACHE);
        final FixedFingerprinter reduced = new FixedFingerprinter(CDK, new MaskedIFingerprinterCache(mask, 1));
        for (String smiles : FingerprinterCacheTests.SMILES) {
            final ArrayFingerprint fp = reduced.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles));
            for (int index : fp.toIndizesArray())
                assertFalse(index >= offset && index < offset + length, "unmasked Klekota-Roth bit " + index + " set for " + smiles);
            assertArrayEquals(mask.mask(full.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles))).toIndizesArray(),
                    mask.mask(fp).toIndizesArray(), smiles);
        }
    }

    @Test
    void coversOnlySubsetsOfItsMask() {
        final MaskedFingerprintVersion mask = randomMask(7, 0.3);
        final MaskedIFingerprinterCache cache = new MaskedIFingerprinterCache(mask, 1);
        assertTrue(cache.covers(mask));

        final MaskedFingerprintVersion.Builder subset = MaskedFingerprintVersion.buildMaskFor(CDK);
        subset.disableAll();
        final int[] allowed = mask.allowedIndizes();
        for (int i = 0; i < allowed.length; i += 2) subset.enable(allowed[i]);
        assertTrue(cache.covers(subset.toMask()));

        assertFalse(cache.covers(randomMask(8, 0.3)));
    }

    @Test
    void smartsFingerprintersAreSharedOthersArePooled() throws Exception {
        FingerprinterCacheTests.assertSmartsSharedPubchemPooled(new MaskedIFingerprinterCache(randomMask(3, 0.3), 2));
    }

    @Test
    void sharedFingerprintersGiveSequentialResultsUnderConcurrency() throws Exception {
        final MaskedFingerprintVersion mask = randomMask(11, 0.3);
        FingerprinterCacheTests.assertConcurrentEqualsSequential(new FixedFingerprinter(CDK, new MaskedIFingerprinterCache(mask, 8)), mask::mask);
    }
}
