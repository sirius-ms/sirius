/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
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

package de.unijena.bioinf.projectspace;

import org.junit.jupiter.api.Test;

import static de.unijena.bioinf.projectspace.ProjectSpaceManager.PROJECT_FILENAME_VALIDATOR;
import static de.unijena.bioinf.projectspace.ProjectSpaceManager.projectIdFromFileName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectIdFromFileNameTest {

    @Test
    void aValidNameIsKeptWithoutTheSuffix() {
        assertEquals("blanktomato_converted_6_6", projectIdFromFileName("blanktomato_converted_6_6.sirius"));
        assertEquals("my-project", projectIdFromFileName("my-project"));
    }

    @Test
    void aSecondDotBecomesAnUnderscore() {
        assertEquals("blanktomato_converted_6_6_", projectIdFromFileName("blanktomato_converted_6_6..sirius"));
        assertEquals("data_v2", projectIdFromFileName("data.v2.sirius"));
    }

    @Test
    void aRunOfInvalidCharactersBecomesOneUnderscore() {
        // what file managers name a copy
        assertEquals("blanktomato_Copy_", projectIdFromFileName("blanktomato (Copy).sirius"));
        assertEquals("Probe_M_ller", projectIdFromFileName("Probe Müller.sirius"));
    }

    @Test
    void aNameWithNothingValidStillGivesAnId() {
        assertEquals("project", projectIdFromFileName(".sirius"));
        assertEquals("_", projectIdFromFileName("äöü.sirius"));
    }

    @Test
    void everyResultPassesTheServersCheck() {
        for (String name : new String[]{"a..sirius", " .sirius", "x.sirius.sirius", "~/weird name!.sirius", ".sirius"})
            assertTrue(PROJECT_FILENAME_VALIDATOR.matcher(projectIdFromFileName(name)).matches(), name);
    }
}
