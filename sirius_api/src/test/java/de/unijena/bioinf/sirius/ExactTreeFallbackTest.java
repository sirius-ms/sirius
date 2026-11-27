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

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.ft.FGraph;
import de.unijena.bioinf.ChemistryBase.ms.ft.FTree;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.ForbidRecalibration;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.FasterTreeComputationInstance;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.FragmentationPatternAnalysis;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.tree.TreeBuilder;
import de.unijena.bioinf.babelms.ms.JenaMsParser;
import de.unijena.bioinf.jjobs.JobManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URL;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The exact tree builder (an ILP solver) can end without a tree, for example when it runs out of time. The trees that
 * are recomputed exactly after the heuristic - for a larger tree size, or without recalibration - then fell into a
 * {@link NullPointerException} that failed the whole compound (GitHub #322). They have to fall back to the heuristic
 * tree, as the recalibrated trees already do.
 * <p>
 * Bicuculline ([M+H]+ at m/z 368.11) lies between the mass above which SIRIUS starts with the heuristic and the mass
 * above which it uses the heuristic only, so its trees are recomputed with the exact builder. Without recalibration
 * that happens in the same job that recomputes trees for a larger tree size, the path of the reported failure.
 */
class ExactTreeFallbackTest {

    private JobManager jobManager;

    @BeforeEach
    void startJobManager() {
        jobManager = new JobManager(2);
    }

    @AfterEach
    void stopJobManager() throws InterruptedException {
        jobManager.shutdownNow();
    }

    @Test
    void exactBuilderWithoutTreeFallsBackToTheHeuristic() throws Exception {
        assertEveryCandidateHasATree(computeWithExactBuilderThatFindsNoTree(false));
    }

    @Test
    void exactBuilderWithoutTreeFallsBackToTheHeuristicWithoutRecalibration() throws Exception {
        assertEveryCandidateHasATree(computeWithExactBuilderThatFindsNoTree(true));
    }

    private static void assertEveryCandidateHasATree(List<FTree> trees) {
        assertFalse(trees.isEmpty());
        for (FTree tree : trees) {
            assertNotNull(tree);
            assertTrue(Double.isFinite(tree.getTreeWeight()));
        }
    }

    private List<FTree> computeWithExactBuilderThatFindsNoTree(boolean forbidRecalibration) throws Exception {
        Sirius sirius = new Sirius("qtof");
        FragmentationPatternAnalysis analysis = sirius.getMs2Analyzer();
        analysis.setTreeBuilder(new NoTreeBuilder());

        ProcessedInput input = new Ms2Preprocessor().preprocess(bicuculline());
        sirius.getMs1Analyzer().computeAndScoreIsotopePattern(input);
        if (forbidRecalibration)
            input.setAnnotation(ForbidRecalibration.class, ForbidRecalibration.FORBIDDEN);

        FasterTreeComputationInstance instance = new FasterTreeComputationInstance(analysis, input);
        jobManager.submitJob(instance);
        return instance.awaitResult().getResults();
    }

    private Ms2Experiment bicuculline() throws Exception {
        URL resource = getClass().getResource("/Bicuculline.ms");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.openStream()))) {
            return new JenaMsParser().parse(reader, resource.toURI());
        }
    }

    /** An exact tree builder that ends without a tree, as an ILP solver does when it times out. */
    private static class NoTreeBuilder implements TreeBuilder {
        @Override
        public FluentInterface computeTree() {
            return new FluentInterface(this);
        }

        @Override
        public Result computeTree(ProcessedInput input, FGraph graph, FluentInterface options) {
            return new Result(null, false, AbortReason.TIMEOUT, null);
        }

        @Override
        public boolean isThreadSafe() {
            return true;
        }
    }
}
