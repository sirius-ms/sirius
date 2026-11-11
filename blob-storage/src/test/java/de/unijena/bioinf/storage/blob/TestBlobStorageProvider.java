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

import de.unijena.bioinf.storage.blob.memory.InMemoryBlobStorage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Handles {@code test://<bucket>} locations with in-memory storages and records what it was asked for.
 */
public class TestBlobStorageProvider implements BlobStorageProvider {
    static String lastPropertyPrefix;
    static String lastLocation;

    @Override
    public @NotNull String locationPrefix() {
        return "test://";
    }

    @Override
    public boolean exists(@Nullable String propertyPrefix, @NotNull String location) {
        lastPropertyPrefix = propertyPrefix;
        lastLocation = location;
        return true;
    }

    @Override
    public @NotNull BlobStorage open(@Nullable String propertyPrefix, @NotNull String location) {
        lastPropertyPrefix = propertyPrefix;
        lastLocation = location;
        return new InMemoryBlobStorage(location.substring(locationPrefix().length()).split("/")[0]);
    }
}
