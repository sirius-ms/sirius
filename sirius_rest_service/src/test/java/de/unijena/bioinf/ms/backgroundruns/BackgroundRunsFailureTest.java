/*
 *  This file is part of the SIRIUS Software for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Bright Giant GmbH
 *
 *  This program is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Affero General Public License
 *  as published by the Free Software Foundation; either
 *  version 3 of the License, or (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Affero General Public License for more details.
 *
 *  You should have received a copy of the GNU Affero General Public License along with SIRIUS.  If not, see <https://www.gnu.org/licenses/agpl-3.0.txt>
 */

package de.unijena.bioinf.ms.backgroundruns;

import de.unijena.bioinf.ChemistryBase.utils.FileUtils;
import de.unijena.bioinf.jjobs.JJob;
import de.unijena.bioinf.ms.frontend.core.ApplicationCore;
import de.unijena.bioinf.ms.frontend.workflow.SimpleInstanceBuffer;
import de.unijena.bioinf.ms.middleware.service.projects.NoSQLProjectImpl;
import de.unijena.bioinf.ms.middleware.service.search.SearchService;
import de.unijena.bioinf.ms.middleware.service.search.dynamic.PerPojoSearchContext;
import de.unijena.bioinf.ms.middleware.service.search.dynamic.SearchServiceImpl;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import de.unijena.bioinf.ms.persistence.storage.SiriusProjectDocumentDatabase;
import de.unijena.bioinf.ms.persistence.storage.nitrite.NitriteSirirusProject;
import de.unijena.bioinf.projectspace.NoSQLProjectSpaceManager;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A background run whose tool chain fails must end as FAILED and carry the cause, so that API clients can tell it
 * from a successful one (#1130). It must still release the features it locked.
 */
public class BackgroundRunsFailureTest {

    @AutoClose
    private NitriteSirirusProject ps;
    private NoSQLProjectImpl project;

    @BeforeAll
    public static void initApplication() {
        // parsing a command needs the application's properties, which only load if nothing read properties before
        ApplicationCore.VERSION();
    }

    @BeforeEach
    public void createTestProjectWithFeaturesWithoutFormulaResults() throws IOException {
        Path location = FileUtils.createTmpProjectSpaceLocation(SiriusProjectDocumentDatabase.SIRIUS_PROJECT_SUFFIX);
        ps = new NitriteSirirusProject(location);
        SearchService searchService = new SearchServiceImpl(p -> new PerPojoSearchContext(null, Map.of()));
        project = new NoSQLProjectImpl("test", new NoSQLProjectSpaceManager(ps), searchService, (a, b) -> false);
        ps.getStorage().insertAll(List.of(
                AlignedFeatures.builder().charge((byte) 1).name("af1").build(),
                AlignedFeatures.builder().charge((byte) 1).name("af2").build()));
    }

    @Test
    public void failingToolChainEndsTheRunAsFailedWithItsCause() throws Exception {
        BackgroundRuns backgroundRuns = new BackgroundRuns(project, new SimpleInstanceBuffer.Factory());
        // ZODIAC is a DataSetJob; without formula results it has no valid input and throws
        BackgroundRuns.BackgroundRunJob run = backgroundRuns.runCommand(List.of("zodiac"), project.getProjectSpaceManager(), null);
        try {
            run.awaitResult();
        } catch (ExecutionException expected) {
            // asserted on the state below
        }

        assertEquals(JJob.JobState.FAILED, run.getState(), "state of a run whose tool chain failed");
        assertNotNull(run.getException(), "a failed run must carry its cause");
        assertTrue(run.getException().getMessage().contains("No Input found"), run.getException().getMessage());

        assertEquals(2, run.getAffectedFeatureIds().size());
        run.getAffectedFeatureIds().forEach(id ->
                assertFalse(backgroundRuns.isInstanceComputing(id), "feature " + id + " is still locked after the failed run"));
    }
}
