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

package de.unijena.bioinf.ms.frontend.workflow;

import de.unijena.bioinf.ms.frontend.subtools.PreprocessingJob;
import de.unijena.bioinf.ms.properties.PropertyManager;
import de.unijena.bioinf.projectspace.Instance;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A failing tool chain must reach the caller of {@link ToolChainWorkflow#run()}, so that a background run can end as
 * failed (#1130); a canceled one must not, since its caller already knows it canceled it.
 */
public class ToolChainWorkflowTest {

    @Test
    public void failureOfTheToolChainIsThrownToTheCaller() {
        ToolChainWorkflow workflow = workflowWithPreprocessing(new PreprocessingJob<>() {
            @Override
            protected Iterable<Instance> compute() {
                throw new IllegalArgumentException("number of iterations steps not set.");
            }
        });

        RuntimeException thrown = assertThrows(RuntimeException.class, workflow::run);
        assertTrue(causeChainMentions(thrown, "number of iterations steps not set."),
                "the cause must reach the caller, but got: " + thrown);
    }

    @Test
    public void canceledToolChainReturnsNormally() {
        ToolChainWorkflow workflow = workflowWithPreprocessing(new PreprocessingJob<>() {
            @Override
            protected Iterable<Instance> compute() {
                return List.of();
            }
        });
        workflow.cancel();

        assertDoesNotThrow(workflow::run);
    }

    private static ToolChainWorkflow workflowWithPreprocessing(PreprocessingJob<?> preprocessingJob) {
        return new ToolChainWorkflow(preprocessingJob, null, PropertyManager.DEFAULTS, List.of(), List.of(),
                new SimpleInstanceBuffer.Factory());
    }

    private static boolean causeChainMentions(Throwable t, String message) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause())
            if (c.getMessage() != null && c.getMessage().contains(message))
                return true;
        return false;
    }
}
