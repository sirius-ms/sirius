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

package de.unijena.bioinf.ms.persistence.storage;

import de.unijena.bioinf.ChemistryBase.utils.FileUtils;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import de.unijena.bioinf.ms.persistence.model.core.feature.Feature;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectMaximumIntensities;
import de.unijena.bioinf.ms.persistence.storage.nitrite.NitriteSirirusProject;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The storage layer keeps the project's maximum intensities current for every feature it writes, so the
 * reference of a relative intensity never depends on who wrote the data. Values are raw instrument counts in
 * the range LC-MS data reaches: apex intensities around 10^5..10^7, areas one to two orders above.
 */
public class ProjectMaximumIntensitiesTest {

    private static final long RUN_A = 1, RUN_B = 2;

    private Path location;
    private NitriteSirirusProject ps;

    @BeforeEach
    public void openProject() throws IOException {
        location = FileUtils.createTmpProjectSpaceLocation(SiriusProjectDocumentDatabase.SIRIUS_PROJECT_SUFFIX);
        ps = new NitriteSirirusProject(location);
    }

    @AfterEach
    public void closeProject() throws IOException {
        ps.close();
        Files.deleteIfExists(location);
    }

    private static Feature runFeature(@Nullable Long runId, @Nullable Double apex, double auc) {
        return Feature.builder().runId(runId).apexIntensity(apex).areaUnderCurve(auc).averageMass(301.141).build();
    }

    private void importFeature(Feature feature) throws IOException {
        ps.importAlignedFeatures(List.of(AlignedFeatures.singleton(feature)));
    }

    private ProjectMaximumIntensities stored() {
        return ps.findProjectMaximumIntensities().orElseThrow(() -> new AssertionError("no maxima stored"));
    }

    @Test
    public void testANewProjectTracksItsMaximaFromTheFirstImport() throws IOException {
        assertTrue(ps.findProjectMaximumIntensities().isEmpty(), "nothing imported, nothing to track");

        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));

        assertEquals(1.2e6, stored().run(RUN_A).getApex());
        assertEquals(3.4e7, stored().run(RUN_A).getAuc());
        assertEquals(1.2e6, stored().getGlobal().getApex());
        assertFalse(stored().isFeaturesWithoutRun());
    }

    @Test
    public void testAStrongerFeatureRaisesItsRunAndTheGlobalMaximum() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        importFeature(runFeature(RUN_B, 8.0e5, 2.1e7));
        importFeature(runFeature(RUN_A, 4.5e6, 9.0e7));

        assertEquals(4.5e6, stored().run(RUN_A).getApex());
        assertEquals(9.0e7, stored().run(RUN_A).getAuc());
        assertEquals(8.0e5, stored().run(RUN_B).getApex(), "another run's maximum is its own");
        assertEquals(4.5e6, stored().getGlobal().getApex());
    }

    @Test
    public void testAWeakerFeatureChangesNothing() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        ProjectMaximumIntensities before = stored();

        importFeature(runFeature(RUN_A, 2.0e5, 5.0e6));

        assertEquals(before, stored());
    }

    @Test
    public void testAFeatureWithoutARunCountsTowardsTheGlobalMaximumOnly() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        // a peak-list feature: the precursor peak height, and no area, since there is no trace
        importFeature(runFeature(null, 2.5e6, 0));

        assertEquals(1.2e6, stored().run(RUN_A).getApex(), "it belongs to no run");
        assertEquals(2.5e6, stored().getGlobal().getApex());
        assertEquals(3.4e7, stored().getGlobal().getAuc(), "an area only comes from run features");
        assertTrue(stored().isFeaturesWithoutRun(), "the global maximum now has something to refer to");
    }

    @Test
    public void testFeaturesWithoutAnIntensityAreIgnored() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        importFeature(runFeature(RUN_A, null, 0));
        importFeature(runFeature(RUN_A, -5.0, -1.0)); // nonsense from a broken import must not lower anything

        assertEquals(1.2e6, stored().run(RUN_A).getApex());
        assertEquals(3.4e7, stored().run(RUN_A).getAuc());
    }

    @Test
    public void testDeletingTheStrongestFeatureLeavesTheMaximum() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        AlignedFeatures strongest = AlignedFeatures.singleton(runFeature(RUN_A, 4.5e6, 9.0e7));
        ps.importAlignedFeatures(List.of(strongest));

        ps.cascadeDeleteAlignedFeatures(strongest.getAlignedFeatureId());

        assertEquals(4.5e6, stored().run(RUN_A).getApex(), "a maximum only ever rises");
    }

    @Test
    public void testTheMaximaSurviveReopeningTheProject() throws IOException {
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        ProjectMaximumIntensities before = stored();
        ps.close();

        ps = new NitriteSirirusProject(location);

        assertEquals(before, stored());
        assertEquals(before, ps.getMaximumIntensities(), "read, not derived again");
    }

    @Test
    public void testAProjectWithoutTheMaximaDerivesThemOnceFromEveryFeature() throws IOException {
        // a project written before the maxima were stored: features, and no property
        importFeature(runFeature(RUN_A, 1.2e6, 3.4e7));
        ps.removeProjectProperty(SiriusProjectDocumentDatabase.PROJECT_MAXIMUM_INTENSITIES_KEY);
        ps.close();
        ps = new NitriteSirirusProject(location);

        // a write before anything asked for the maxima must not leave a partial value behind
        importFeature(runFeature(RUN_B, 8.0e5, 2.1e7));
        assertTrue(ps.findProjectMaximumIntensities().isEmpty(), "only the features written since would be in it");

        ProjectMaximumIntensities derived = ps.getMaximumIntensities();
        assertEquals(1.2e6, derived.run(RUN_A).getApex());
        assertEquals(8.0e5, derived.run(RUN_B).getApex());
        assertEquals(derived, stored(), "derived once, and kept");

        importFeature(runFeature(RUN_B, 9.9e5, 2.2e7));
        assertEquals(9.9e5, stored().run(RUN_B).getApex(), "and folded into from then on");
    }

    /** Enough features that the derivation is split across workers; what it finds must not depend on that. */
    @Test
    public void testDerivingTheMaximaOfManyFeaturesFindsWhatFoldingThemOneByOneDoes() throws IOException {
        java.util.Random random = new java.util.Random(42);
        ProjectMaximumIntensities expected = new ProjectMaximumIntensities();
        List<AlignedFeatures> batch = new java.util.ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            Long runId = switch (i % 4) {
                case 0 -> RUN_A;
                case 1 -> RUN_B;
                case 2 -> 3L;
                default -> null; // a peak-list feature
            };
            Double apex = i % 50 == 0 ? null : Math.exp(random.nextDouble(8, 16));
            Feature feature = runFeature(runId, apex, Math.exp(random.nextDouble(10, 18)));
            expected.fold(List.of(feature));
            AlignedFeatures aligned = AlignedFeatures.singleton(feature);
            if (i == 4001) {
                // an isotope peak that sets its run's maximum: its run feature is stored under the isotopic
                // alignment, not the aligned feature, and still counts like every other written feature
                Feature isotopePeak = runFeature(3L, 1.0e9, 1.0e10);
                expected.fold(List.of(isotopePeak));
                aligned.setIsotopicFeatures(List.of(de.unijena.bioinf.ms.persistence.model.core.feature.AlignedIsotopicFeatures
                        .builder().features(List.of(isotopePeak)).build()));
            }
            batch.add(aligned);
        }
        ps.importAlignedFeatures(batch);
        ps.removeProjectProperty(SiriusProjectDocumentDatabase.PROJECT_MAXIMUM_INTENSITIES_KEY);
        ps.close();
        ps = new NitriteSirirusProject(location);

        assertEquals(expected, ps.getMaximumIntensities());
        assertEquals(expected, stored(), "derived once, and kept");
    }

    /**
     * Deriving the maxima for the search index build keeps what the intensities of the aligned features are
     * computed from: their run features as stored - run, apex and area, a missing run or apex included - and
     * not those of an isotopic alignment, which reports no intensity of its own.
     */
    @Test
    public void testDerivingForTheIndexKeepsTheRunFeaturesOfTheAlignedFeatures() throws IOException {
        List<AlignedFeatures> batch = new java.util.ArrayList<>();
        for (int i = 0; i < 600; i++) {
            Feature inA = runFeature(RUN_A, i % 7 == 0 ? null : 1.0e5 + i, 2.0e6 + i);
            Feature inB = runFeature(RUN_B, 3.0e5 + i, 4.0e6 + i);
            AlignedFeatures aligned = AlignedFeatures.builder().charge((byte) 1).features(List.of(inA, inB)).build();
            if (i == 17)
                aligned.setIsotopicFeatures(List.of(de.unijena.bioinf.ms.persistence.model.core.feature.AlignedIsotopicFeatures
                        .builder().features(List.of(runFeature(RUN_A, 9.0e9, 9.0e9))).build()));
            batch.add(aligned);
        }
        batch.add(AlignedFeatures.singleton(runFeature(null, 5.0e4, 6.0e5))); // a peak-list feature
        ps.importAlignedFeatures(batch);
        ProjectMaximumIntensities expected = ps.getMaximumIntensities();
        ps.removeProjectProperty(SiriusProjectDocumentDatabase.PROJECT_MAXIMUM_INTENSITIES_KEY);
        ps.close();
        ps = new NitriteSirirusProject(location);

        RunFeatureValues kept = ps.deriveMaximumIntensitiesKeepingRunFeatures().orElseThrow();
        assertEquals(expected, ps.getMaximumIntensities(), "derived as getMaximumIntensities would");
        assertEquals(expected, stored(), "and kept");

        for (AlignedFeatures aligned : batch) {
            List<Feature> stored = ps.getStorage().findStr(de.unijena.bioinf.storage.db.nosql.Filter.where("alignedFeatureId")
                    .eq(aligned.getAlignedFeatureId()), Feature.class).toList();
            List<Feature> values = kept.runFeaturesOf(aligned.getAlignedFeatureId());
            assertEquals(stored.size(), values.size());
            for (Feature s : stored)
                assertTrue(values.stream().anyMatch(v -> java.util.Objects.equals(v.getRunId(), s.getRunId())
                                && java.util.Objects.equals(v.getApexIntensity(), s.getApexIntensity())
                                && v.getAreaUnderCurve() == s.getAreaUnderCurve()
                                && v.getAlignedFeatureId() == s.getAlignedFeatureId()),
                        "run feature " + s.getFeatureId() + " kept as stored");
        }
        long isotopic = batch.get(17).getIsotopicFeatures().orElseThrow().getFirst().getAlignedIsotopeFeatureId();
        assertTrue(kept.runFeaturesOf(isotopic).isEmpty(), "an isotopic alignment's run features are not kept");

        assertTrue(ps.deriveMaximumIntensitiesKeepingRunFeatures().isEmpty(), "derived once - nothing read again");
    }

    @Test
    public void testConcurrentImportsAllLandInTheMaxima() throws Exception {
        importFeature(runFeature(RUN_A, 1.0e5, 1.0e6));
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            List<Future<?>> done = new java.util.ArrayList<>();
            for (int i = 1; i <= writers; i++) {
                long runId = 100 + i;
                double apex = 1.0e6 * i;
                done.add(pool.submit(() -> {
                    importFeature(runFeature(runId, apex, apex * 20));
                    return null;
                }));
            }
            for (Future<?> f : done)
                f.get();
        } finally {
            pool.shutdown();
        }

        for (int i = 1; i <= writers; i++)
            assertEquals(1.0e6 * i, stored().run(100 + i).getApex(), "run " + (100 + i) + " lost its maximum");
        assertEquals(1.0e6 * writers, stored().getGlobal().getApex());
    }

    /** Maxima folded together hold the higher value of each - per run, globally, and the features-without-run flag. */
    @Test
    public void testFoldingMaximaIntoMaxima() {
        ProjectMaximumIntensities project = new ProjectMaximumIntensities();
        project.fold(List.of(runFeature(RUN_A, 1.2e6, 3.4e7), runFeature(RUN_B, 8.0e5, 2.1e7)));
        ProjectMaximumIntensities written = new ProjectMaximumIntensities();
        written.fold(List.of(runFeature(RUN_A, 2.0e5, 5.0e7), runFeature(null, 2.5e6, 0), runFeature(3L, 1.0e5, 1.0e6)));

        assertTrue(project.fold(written));
        assertEquals(1.2e6, project.run(RUN_A).getApex(), "the higher peak height of run A is the one it had");
        assertEquals(5.0e7, project.run(RUN_A).getAuc(), "the higher area came with the written features");
        assertEquals(8.0e5, project.run(RUN_B).getApex(), "a run the written features did not touch keeps its own");
        assertEquals(1.0e5, project.run(3L).getApex(), "a run only the written features knew joins");
        assertEquals(2.5e6, project.getGlobal().getApex());
        assertTrue(project.isFeaturesWithoutRun());

        assertFalse(project.fold(written), "folding the same again raises nothing");
    }
}
