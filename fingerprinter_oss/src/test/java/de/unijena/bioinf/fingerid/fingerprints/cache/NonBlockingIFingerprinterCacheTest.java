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
import de.unijena.bioinf.fingerid.fingerprints.FixedFingerprinter;
import org.junit.jupiter.api.Test;

import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class NonBlockingIFingerprinterCacheTest {
    private static final CdkFingerprintVersion CDK = CdkFingerprintVersion.getDefault();

    @Test
    void fullFingerprintsEqualThoseOfFreshFingerprinters() {
        final FixedFingerprinter fresh = new FixedFingerprinter(CDK, IFingerprinterCache.NOOP_CACHE);
        final FixedFingerprinter cached = new FixedFingerprinter(CDK, new NonBlockingIFingerprinterCache(2));
        for (int round = 0; round < 2; round++) // the second round reuses shared and pooled instances
            for (String smiles : FingerprinterCacheTests.SMILES)
                assertArrayEquals(
                        fresh.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles)).toIndizesArray(),
                        cached.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles)).toIndizesArray(),
                        smiles);
    }

    @Test
    void smartsFingerprintersAreSharedOthersArePooled() throws Exception {
        FingerprinterCacheTests.assertSmartsSharedPubchemPooled(new NonBlockingIFingerprinterCache(2));
    }

    @Test
    void sharedFingerprintersGiveSequentialResultsUnderConcurrency() throws Exception {
        FingerprinterCacheTests.assertConcurrentEqualsSequential(new FixedFingerprinter(CDK, new NonBlockingIFingerprinterCache(8)), UnaryOperator.identity());
    }
}
