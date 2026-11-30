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

package de.unijena.bioinf.chemdb.custom;

import de.unijena.bioinf.ChemistryBase.fp.CdkFingerprintVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A custom database has to be found whatever spelling its location was registered with. Open databases are cached
 * under the location as it was passed in, while their source holds the location the storage reports, which
 * {@link Path} rewrites (forward slashes on Windows, doubled separators everywhere), so a lookup by location misses
 * it (#1128).
 */
class CustomDatabasesLocationTest {

    private static final CdkFingerprintVersion VERSION = CdkFingerprintVersion.getDefault();

    @TempDir
    Path dir;

    private final List<CustomDatabase> openDatabases = new ArrayList<>();

    @AfterEach
    void removeOpenDatabases() {
        openDatabases.forEach(db -> CustomDatabases.remove(db, false));
    }

    private CustomDatabase create(String location, String name) throws Exception {
        CustomDatabaseSettings settings = CustomDatabaseSettings.builder()
                .usedFingerprints(List.of(VERSION.getUsedFingerprints()))
                .schemaVersion(CustomDatabase.CUSTOM_DATABASE_SCHEMA)
                .name(name)
                .matchRtOfReferenceSpectra(false)
                .statistics(new CustomDatabaseSettings.Statistics())
                .build();
        CustomDatabase db = CustomDatabases.create(location, settings, VERSION, true);
        openDatabases.add(db);
        return db;
    }

    private CustomDatabase open(String location) throws Exception {
        CustomDatabase db = CustomDatabases.open(location, VERSION, true);
        if (!openDatabases.contains(db))
            openDatabases.add(db);
        return db;
    }

    private void remove(CustomDatabase db) {
        CustomDatabases.remove(db, false);
        openDatabases.remove(db);
    }

    private static CustomDataSources.CustomSource source(String name) {
        return (CustomDataSources.CustomSource) CustomDataSources.getSourceFromName(name);
    }

    /**
     * the location with a doubled separator in front of the file name, which {@link Path} rewrites on every OS
     */
    private String withDoubledSeparator(String fileName) {
        String separator = dir.getFileSystem().getSeparator();
        return dir + separator + separator + fileName;
    }

    @Test
    void createdUnderAnUnnormalizedLocation_isFoundBySource() throws Exception {
        CustomDatabase db = create(withDoubledSeparator("created.siriusdb"), "created");

        assertSame(db, CustomDatabases.getCustomDatabaseBySource(source("created")));
    }

    @Test
    void addedUnderAnUnnormalizedLocation_isFoundBySource() throws Exception {
        remove(create(dir.resolve("added.siriusdb").toString(), "added"));

        CustomDatabase db = open(withDoubledSeparator("added.siriusdb"));

        assertSame(db, CustomDatabases.getCustomDatabaseBySource(source("added")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void addedWithForwardSlashesOnWindows_isFoundBySource() throws Exception {
        remove(create(dir.resolve("slashes.siriusdb").toString(), "slashes"));

        CustomDatabase db = open(dir.resolve("slashes.siriusdb").toString().replace('\\', '/'));

        assertSame(db, CustomDatabases.getCustomDatabaseBySource(source("slashes")));
    }

    @Test
    void removedDatabase_isForgottenWhateverSpellingItWasCreatedWith() throws Exception {
        remove(create(withDoubledSeparator("removed.siriusdb"), "removed"));

        assertTrue(CustomDatabases.getCustomDatabaseByName("removed").isEmpty());
        assertTrue(CustomDatabases.getCustomDatabaseByPath(withDoubledSeparator("removed.siriusdb")).isEmpty());
    }
}
