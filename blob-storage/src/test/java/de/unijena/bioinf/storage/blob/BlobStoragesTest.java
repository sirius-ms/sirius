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

package de.unijena.bioinf.storage.blob;

import de.unijena.bioinf.storage.blob.file.FileBlobStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Storage locations with a URL scheme go to the {@link BlobStorageProvider} registered for it; {@link TestBlobStorageProvider}
 * is registered for {@code test://} in this module's test resources, while nothing handles {@code s3://} here.
 */
class BlobStoragesTest {

    @BeforeEach
    void resetTestProvider() {
        TestBlobStorageProvider.lastPropertyPrefix = null;
        TestBlobStorageProvider.lastLocation = null;
    }

    @Test
    void opensExistingDirectoryAsFileStorage(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("blob.txt"), "content");
        try (BlobStorage storage = BlobStorages.openDefault(null, dir.toString())) {
            assertInstanceOf(FileBlobStorage.class, storage);
        }
    }

    @Test
    void opensLocationWithSchemeThroughItsProvider() throws IOException {
        try (BlobStorage storage = BlobStorages.openDefault("some.prefix", "test://bucket/sub")) {
            assertEquals("bucket", storage.getName());
        }
        assertEquals("some.prefix", TestBlobStorageProvider.lastPropertyPrefix);
        assertEquals("test://bucket/sub", TestBlobStorageProvider.lastLocation);
    }

    @Test
    void checksExistenceThroughProvider() throws IOException {
        assertTrue(BlobStorages.exists("some.prefix", "test://bucket"));
        assertEquals("test://bucket", TestBlobStorageProvider.lastLocation);
    }

    @Test
    void refusesToCreateStorageAtLocationWithScheme() {
        assertThrows(UnsupportedOperationException.class, () -> BlobStorages.createDefault("some.prefix", "test://bucket"));
    }

    @Test
    void reportsMissingProviderInsteadOfTreatingLocationAsPath() {
        IOException open = assertThrows(IOException.class, () -> BlobStorages.openDefault("some.prefix", "s3://bucket"));
        assertTrue(open.getMessage().contains("s3://bucket"), open.getMessage());
        IOException exists = assertThrows(IOException.class, () -> BlobStorages.exists("some.prefix", "s3://bucket"));
        assertTrue(exists.getMessage().contains("s3://bucket"), exists.getMessage());
    }
}
