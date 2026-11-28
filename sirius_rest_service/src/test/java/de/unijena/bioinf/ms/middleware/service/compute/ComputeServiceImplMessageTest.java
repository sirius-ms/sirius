/*
 *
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

package de.unijena.bioinf.ms.middleware.service.compute;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The error message of a failed job is shown in the GUI, so it must not start with the class name that a wrapper
 * created from just a cause puts in front of the cause's message.
 */
class ComputeServiceImplMessageTest {

    private static final String REASON = "No structure could be imported: 28 of 28 structures could not be read.";

    @Test
    void wrappersCreatedFromJustACauseAreSkipped() {
        Exception wrapped = new RuntimeException(new ExecutionException(new IllegalArgumentException(REASON)));
        assertEquals(REASON, ComputeServiceImpl.readableMessage(wrapped));
    }

    @Test
    void aWrapperWithAMessageOfItsOwnKeepsIt() {
        Exception wrapped = new RuntimeException("Import failed", new IllegalArgumentException(REASON));
        assertEquals("Import failed", ComputeServiceImpl.readableMessage(wrapped));
    }

    @Test
    void anExceptionWithoutCauseKeepsItsMessage() {
        assertEquals(REASON, ComputeServiceImpl.readableMessage(new IllegalStateException(REASON)));
    }
}
