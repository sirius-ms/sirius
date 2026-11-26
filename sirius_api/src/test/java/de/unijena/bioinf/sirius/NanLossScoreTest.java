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

import de.unijena.bioinf.ChemistryBase.algorithm.Called;
import de.unijena.bioinf.ChemistryBase.algorithm.ParameterHelper;
import de.unijena.bioinf.ChemistryBase.data.DataDocument;
import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.ft.AbstractFragmentationGraph;
import de.unijena.bioinf.ChemistryBase.ms.ft.Loss;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.FasterTreeComputationInstance;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.FragmentationPatternAnalysis;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.scoring.LossScorer;
import de.unijena.bioinf.babelms.ms.JenaMsParser;
import de.unijena.bioinf.jjobs.JobManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URL;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A loss weight of NaN stops the tree computation of the compound, since no meaningful weight can replace it. The
 * error has to name the scorer that produced the NaN, otherwise a report like GitHub #327 cannot be traced to a scorer
 * without the reporter's data.
 */
class NanLossScoreTest {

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
    void nanLossWeightNamesTheScorerThatProducedIt() throws Exception {
        Sirius sirius = new Sirius("qtof");
        FragmentationPatternAnalysis analysis = sirius.getMs2Analyzer();
        analysis.getLossScorers().add(new NanLossScorer());

        ProcessedInput input = new Ms2Preprocessor().preprocess(bicuculline());
        sirius.getMs1Analyzer().computeAndScoreIsotopePattern(input);
        FasterTreeComputationInstance instance = new FasterTreeComputationInstance(analysis, input);
        jobManager.submitJob(instance);

        Exception failure = assertThrows(Exception.class, instance::awaitResult);
        String messages = messagesOf(failure);
        assertTrue(messages.contains("was scored NaN"), messages);
        assertTrue(messages.contains("NaNTestScorer = NaN"), messages);
    }

    private static String messagesOf(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) messages.append(t.getMessage()).append('\n');
        return messages.toString();
    }

    private Ms2Experiment bicuculline() throws Exception {
        URL resource = getClass().getResource("/Bicuculline.ms");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.openStream()))) {
            return new JenaMsParser().parse(reader, resource.toURI());
        }
    }

    /** A broken loss scorer, as the one behind GitHub #327. */
    @Called("NaNTestScorer")
    private static class NanLossScorer implements LossScorer<Object> {
        @Override
        public Object prepare(ProcessedInput input, AbstractFragmentationGraph graph) {
            return null;
        }

        @Override
        public double score(Loss loss, ProcessedInput input, Object precomputed) {
            return Double.NaN;
        }

        @Override
        public <G, D, L> void importParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {
        }

        @Override
        public <G, D, L> void exportParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {
        }
    }
}
