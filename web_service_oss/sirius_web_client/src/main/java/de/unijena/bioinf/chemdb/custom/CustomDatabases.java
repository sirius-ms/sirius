/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman, Fleming Kretschmer and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schiller University.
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
 *  You should have received a copy of the GNU Lesser General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.chemdb.custom;

import de.unijena.bioinf.ChemistryBase.fp.CdkFingerprintVersion;
import de.unijena.bioinf.chemdb.AbstractChemicalDatabase;
import de.unijena.bioinf.chemdb.nitrite.ChemicalNitriteDatabase;
import de.unijena.bioinf.chemdb.nitrite.wrappers.FingerprintCandidateWrapper;
import de.unijena.bioinf.storage.blob.BlobStorage;
import de.unijena.bioinf.storage.blob.BlobStorages;
import de.unijena.bioinf.storage.blob.Compressible;
import de.unijena.bioinf.storage.blob.CompressibleBlobStorage;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static de.unijena.bioinf.storage.blob.Compressible.TAG_COMPRESSION;

@Slf4j
public class CustomDatabases {
    private CustomDatabases() {}

    public static final String PROPERTY_PREFIX = "de.unijena.bioinf.stores.custom";

    public static final String CUSTOM_DB_SUFFIX = ".siriusdb";

    public static String sanitizeDbName(String inputName) {
        return inputName.replaceAll("[^a-zA-Z0-9-_]", "_");
    }

    private static final Map<String, CustomDatabase> CUSTOM_DATABASES = new ConcurrentHashMap<>();
    private static final Map<String, Object> LOCATION_OPEN_MONITORS = new ConcurrentHashMap<>();

    @NotNull
    public static Optional<CustomDatabase> getCustomDatabaseByName(@NotNull String name) {
        try {
            return CUSTOM_DATABASES.values().stream()
                    .filter(db -> db.name().equalsIgnoreCase(name))
                    .findFirst();
        } catch (Exception e) {
            log.error("Error when loading custom database with name: {}", name, e);
        }
        return Optional.empty();
    }

    @NotNull
    public static Optional<CustomDatabase> getCustomDatabaseByPath(@NotNull String location) {
        return Optional.ofNullable(CUSTOM_DATABASES.get(location));
    }

    /**
     * Looks the database up by name, which is unique among the sources. Its location is no key: the database is
     * cached under the location as it was passed in, while the source holds the location its storage reports,
     * which {@link Path} may have rewritten (e.g. forward slashes on Windows).
     */
    public static CustomDatabase getCustomDatabaseBySource(@NotNull CustomDataSources.CustomSource db) {
        return getCustomDatabaseByName(db.name()).orElseThrow();
    }

    @NotNull
    public static CustomDatabase open(String location, boolean up2date, CdkFingerprintVersion version, boolean readOnly) throws IOException {
        final CustomDatabase db = open(location, version, readOnly);
        if (!up2date || !db.needsUpgrade())
            return db;
        throw new OutdatedDBExeption("DB '" + db.name() + "' is outdated (DB-Version: " + db.getDatabaseVersion() + " vs. ReqVersion: " + CustomDatabase.CUSTOM_DATABASE_SCHEMA + ") . PLease reimport the structures.");
    }

    public static CustomDatabase open(String location, CdkFingerprintVersion version, boolean readOnly) throws IOException {
        Object monitor = LOCATION_OPEN_MONITORS.computeIfAbsent(location, k -> new Object());
        synchronized (monitor) {

            CustomDatabase cached = CUSTOM_DATABASES.get(location);
            if (cached != null) {
                return cached;
            }

            if (!Files.exists(Path.of(location))) {
                throw new FileNotFoundException("Trying to open a custom DB at non-existing location " + location);
            }

            CustomDatabase db;
            if (location.endsWith(CUSTOM_DB_SUFFIX)) {
                ChemicalNitriteDatabase nitriteDb = new ChemicalNitriteDatabase(Path.of(location), version, readOnly);
                db = new NoSQLCustomDatabase<>(nitriteDb);
            } else {
                CompressibleBlobStorage<BlobStorage> blobDb = CompressibleBlobStorage.of(BlobStorages.openDefault(PROPERTY_PREFIX, location));
                db = new BlobCustomDatabase<>(blobDb, version);
            }

            try {
                db.getSettings();
            } catch (Exception e) {
                db.close();
                throw new RuntimeException(e);
            }

            String dbName = db.name();
            if (CustomDataSources.containsDB(dbName)) {
                db.close();
                throw new RuntimeException("Datasource with name " + dbName + " already exists.");
            }

            CustomDataSources.addCustomSourceIfAbsent(db);
            CUSTOM_DATABASES.put(location, db);

            return db;
        }
    }

    public static CustomDatabase create(
            String location, CustomDatabaseSettings config, CdkFingerprintVersion version, boolean readOnly
    ) throws IOException, UnsupportedDatabaseNameException, DatabaseNameAlreadyExistsException {
        //sanitize db name:
        if (!config.getName().equals(sanitizeDbName(config.getName())))
            throw new UnsupportedDatabaseNameException(config.getName(), sanitizeDbName(config.getName()));
        if (CustomDataSources.containsDB(config.getName())) {
            throw new DatabaseNameAlreadyExistsException(config.getName());
        }

        CustomDatabase db;
        if (location.endsWith(CUSTOM_DB_SUFFIX)) {
            Path dir = Path.of(location).getParent();
            if (Files.notExists(dir)) {
                Files.createDirectories(dir);
            }
            ChemicalNitriteDatabase storage = new ChemicalNitriteDatabase(Path.of(location), version, false);
            db = new NoSQLCustomDatabase<>(storage);
            db.writeSettings(config);
            storage.getStorage().flush();
        } else {
            BlobStorage bs = BlobStorages.createDefault(PROPERTY_PREFIX, location);
            bs.setTags(Map.of(TAG_COMPRESSION, Compressible.Compression.GZIP.name()));
            db = new BlobCustomDatabase<>(CompressibleBlobStorage.of(bs), version);
            db.writeSettings(config);
        }
        if (readOnly) {
            db.close();
            ChemicalNitriteDatabase storage = new ChemicalNitriteDatabase(Path.of(location), version, true);
            db = new NoSQLCustomDatabase<>(storage);
            db.getSettings();
        }
        CustomDataSources.addCustomSourceIfAbsent(db);
        CUSTOM_DATABASES.put(location, db);
        return db;
    }

    public static void remove(CustomDatabase db, boolean delete) {
        // by value: the database is cached under the location as it was passed in, not under its storageLocation()
        CUSTOM_DATABASES.values().remove(db);
        CustomDataSources.removeCustomSource(db.name());
        db.close();
        if (delete) {
            db.deleteDatabase();
        }
    }

    public static Stream<FingerprintCandidateWrapper> getContents(CustomDatabase db) throws IOException {
        return toNitriteDb(db).getAll();
    }

    public static Stream<FingerprintCandidateWrapper> getContentsPaged(CustomDatabase db, long offset, int size) throws IOException {
        return toNitriteDb(db).getAll(offset, size);
    }

    private static ChemicalNitriteDatabase toNitriteDb(CustomDatabase db) {
        AbstractChemicalDatabase chemDb = db.toChemDB().orElseThrow();
        if (chemDb instanceof ChemicalNitriteDatabase nitriteDb) {
            return nitriteDb;
        } else {
            throw new RuntimeException("Unsupported database type.");
        }
    }
}
