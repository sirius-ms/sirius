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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

import static de.unijena.bioinf.ms.frontend.logging.LogFileDefaults.FILE_HANDLER_PATTERN;
import static org.junit.jupiter.api.Assertions.*;

class LogFileDefaultsTest {

    @Test
    void setsLogFileIntoWorkspaceWhenNotConfigured(@TempDir Path workspace) {
        Properties logProps = new Properties();
        LogFileDefaults.setDefaultLogFile(logProps, workspace);
        assertEquals(workspace.toAbsolutePath().resolve("sirius.log").toString(), logProps.getProperty(FILE_HANDLER_PATTERN));
    }

    @Test
    void keepsLogFileConfiguredByUser(@TempDir Path workspace) {
        Properties logProps = new Properties();
        logProps.setProperty(FILE_HANDLER_PATTERN, "%t/my-sirius%g.log");
        LogFileDefaults.setDefaultLogFile(logProps, workspace);
        assertEquals("%t/my-sirius%g.log", logProps.getProperty(FILE_HANDLER_PATTERN));
    }

    @Test
    void fileHandlerWritesIntoWorkspaceEvenIfItsPathContainsPercent(@TempDir Path tmp) throws Exception {
        // '%' starts a placeholder in FileHandler patterns, so a literal one must be escaped
        Path workspace = Files.createDirectory(tmp.resolve("ws-100%h"));
        Properties logProps = new Properties();
        LogFileDefaults.setDefaultLogFile(logProps, workspace);

        FileHandler handler = new FileHandler(logProps.getProperty(FILE_HANDLER_PATTERN));
        try {
            handler.setFormatter(new SimpleFormatter());
            handler.publish(new LogRecord(Level.WARNING, "probe log line"));
        } finally {
            handler.close();
        }

        Path logFile = workspace.resolve("sirius.log");
        assertTrue(Files.isRegularFile(logFile), "log file not written into the workspace");
        assertTrue(Files.readString(logFile).contains("probe log line"));
    }
}
