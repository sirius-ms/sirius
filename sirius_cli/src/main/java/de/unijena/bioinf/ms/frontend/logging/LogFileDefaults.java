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

package de.unijena.bioinf.ms.frontend.logging;

import java.nio.file.Path;
import java.util.Properties;

/**
 * Defaults SIRIUS adds to the java.util.logging configuration read from the workspace.
 */
public final class LogFileDefaults {
    public static final String FILE_HANDLER_PATTERN = "java.util.logging.FileHandler.pattern";
    public static final String LOG_FILE_NAME = "sirius.log";

    private LogFileDefaults() {
    }

    /**
     * Points the {@link java.util.logging.FileHandler} at {@code sirius.log} in the given workspace, unless the
     * configuration names a log file itself. A workspace path is only known at runtime, so the shipped
     * logging.properties leaves the pattern out.
     */
    public static void setDefaultLogFile(Properties logProps, Path workspace) {
        if (logProps.getProperty(FILE_HANDLER_PATTERN) != null)
            return;
        // '%' starts a placeholder in FileHandler patterns (%h, %t, %g, %u), so a literal one must be doubled
        String logFile = workspace.toAbsolutePath().resolve(LOG_FILE_NAME).toString().replace("%", "%%");
        logProps.setProperty(FILE_HANDLER_PATTERN, logFile);
    }
}
