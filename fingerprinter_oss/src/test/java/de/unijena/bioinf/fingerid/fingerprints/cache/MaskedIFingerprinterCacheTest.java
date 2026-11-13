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

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class MaskedIFingerprinterCacheTest {
    private static final CdkFingerprintVersion CDK = CdkFingerprintVersion.getDefault();

    private static final String[] SMILES = {
            "CN1C=NC2=C1C(=O)N(C(=O)N2C)C",                                   // caffeine
            "CC12CCC3C(C1CCC2O)CCC4=CC(=O)CCC34C",                            // testosterone
            "OCC1OC(Oc2cc(O)c3c(c2)oc(-c2ccc(O)c(O)c2)cc3=O)C(O)C(O)C1O",      // flavone glycoside
            "CC(C)CC(NC(=O)C(Cc1ccccc1)NC(=O)CN)C(=O)O",                       // tripeptide
            "OC(=O)C(F)(F)C(F)(F)C(F)(F)C(F)(F)C(F)(F)C(F)(F)C(F)(F)F",        // PFOA
            "CSCCC(N)C(=O)O",                                                  // methionine
            "NC1=NC=NC2=C1N=CN2C1OC(COP(=O)(O)O)C(O)C1O",                      // AMP
            "C[N+](C)(C)CC([O-])=O",                                           // betaine, zwitterion
            "Clc1ccc(cc1)C(c1ccc(Cl)cc1)C(Cl)(Cl)Cl",                          // DDT
            "CCCCCCCCCCCCCCCC(=O)OCC(COP(=O)([O-])OCC[N+](C)(C)C)OC(=O)CCCCCCCC=CCCCCCCCC", // phosphatidylcholine
            "c1ccc2c(c1)[nH]c1ccccc12",                                        // carbazole
            "CC(=O)C(=NN)NN=C1C2CCC1C1(F)C2CCC2=CC(=O)C=CC21C",                // MsNovelist-style de novo candidate
    };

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
        for (String smiles : SMILES) {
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
        for (String smiles : SMILES) {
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
        final MaskedIFingerprinterCache cache = new MaskedIFingerprinterCache(randomMask(3, 0.3), 2);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final IFingerprinterCache.Function<org.openscience.cdk.fingerprint.IFingerprinter, Object> identity = f -> f;
            final Object krHere = cache.applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS.KLEKOTA_ROTH, identity);
            final Object krThere = executor.submit(() -> cache.applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS.KLEKOTA_ROTH, identity)).get();
            assertSame(krHere, krThere);
            // a nested call holds the first PubChem instance while asking for another, so it must get its own
            final Object[] pubchem = new Object[2];
            cache.applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS.PUBCHEM, outer -> {
                pubchem[0] = outer;
                pubchem[1] = cache.applyFingerprinter(CdkFingerprintVersion.USED_FINGERPRINTS.PUBCHEM, identity);
                return null;
            });
            assertNotSame(pubchem[0], pubchem[1]);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Sharing one SMARTS fingerprinter between threads relies on CDK internals (per-match search state), not on a
     * documented guarantee. This test catches a CDK update that breaks it.
     */
    @Test
    void sharedFingerprintersGiveSequentialResultsUnderConcurrency() throws Exception {
        final MaskedFingerprintVersion mask = randomMask(11, 0.3);
        final MaskedIFingerprinterCache cache = new MaskedIFingerprinterCache(mask, 8);
        final FixedFingerprinter fingerprinter = new FixedFingerprinter(CDK, cache);
        final Map<String, short[]> expected = new HashMap<>();
        for (String smiles : SMILES)
            expected.put(smiles, mask.mask(fingerprinter.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles))).toIndizesArray());

        final int threads = 8, rounds = 10;
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        final CountDownLatch start = new CountDownLatch(1);
        try {
            final List<Future<List<String>>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final long seed = t;
                futures.add(executor.submit(() -> {
                    final List<String> order = new ArrayList<>(Arrays.asList(SMILES));
                    final List<String> mismatches = new ArrayList<>();
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        Collections.shuffle(order, new Random(seed * 100 + r));
                        for (String smiles : order) {
                            final short[] actual = mask.mask(fingerprinter.computeFingerprint(FixedFingerprinter.parseStructureFromStandardizedSMILES(smiles))).toIndizesArray();
                            if (!Arrays.equals(expected.get(smiles), actual))
                                mismatches.add(smiles);
                        }
                    }
                    return mismatches;
                }));
            }
            start.countDown();
            final List<String> mismatches = new ArrayList<>();
            for (Future<List<String>> future : futures)
                mismatches.addAll(future.get(5, TimeUnit.MINUTES));
            assertEquals(List.of(), mismatches, "fingerprints computed concurrently differ from sequential ones");
        } finally {
            executor.shutdownNow();
        }
    }
}
