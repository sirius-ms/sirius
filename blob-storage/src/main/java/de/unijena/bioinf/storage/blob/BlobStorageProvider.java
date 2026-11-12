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

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/**
 * Storage behind locations of one URL scheme, such as {@code s3://}. Implementations live in their own modules and
 * register themselves for {@link java.util.ServiceLoader} under
 * {@code META-INF/services/de.unijena.bioinf.storage.blob.BlobStorageProvider}, so an application ships a storage
 * backend only by depending on its module. {@link BlobStorages} hands every location starting with
 * {@link #locationPrefix()} to the provider.
 */
public interface BlobStorageProvider {

    /**
     * @return the start of the locations this provider handles, including the scheme separator, e.g. {@code s3://}
     */
    @NotNull String locationPrefix();

    /**
     * @param propertyPrefix prefix of the properties that configure access to the storage, e.g. credentials
     * @param location       full location, starting with {@link #locationPrefix()}
     */
    boolean exists(@Nullable String propertyPrefix, @NotNull String location) throws IOException;

    /**
     * @param propertyPrefix prefix of the properties that configure access to the storage, e.g. credentials
     * @param location       full location, starting with {@link #locationPrefix()}
     */
    @NotNull BlobStorage open(@Nullable String propertyPrefix, @NotNull String location) throws IOException;
}
