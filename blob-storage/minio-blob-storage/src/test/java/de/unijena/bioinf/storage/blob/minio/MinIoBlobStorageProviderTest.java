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

package de.unijena.bioinf.storage.blob.minio;

import de.unijena.bioinf.storage.blob.BlobStorageProvider;
import de.unijena.bioinf.storage.blob.BlobStorages;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;

class MinIoBlobStorageProviderTest {

    @Test
    void registersAsProviderForS3() {
        assertTrue(ServiceLoader.load(BlobStorageProvider.class).stream()
                .anyMatch(p -> p.type() == MinIoBlobStorageProvider.class));
        assertEquals("s3://", new MinIoBlobStorageProvider().locationPrefix());
    }

    @Test
    void s3LocationReachesMinIo() {
        // fails inside the provider, before any connection: generic S3 storages need a property prefix
        IOException e = assertThrows(IOException.class, () -> BlobStorages.openDefault(null, "s3://bucket"));
        assertTrue(e.getMessage().contains("Property prefix"), e.getMessage());
    }
}
