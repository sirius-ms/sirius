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

import de.unijena.bioinf.storage.blob.BlobStorage;
import de.unijena.bioinf.storage.blob.BlobStorageProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/**
 * Opens {@code s3://<bucket>} locations through MinIO. Host and credentials come from the properties
 * {@code <propertyPrefix>.s3.host}, {@code .s3.accessKey} and {@code .s3.secretKey}.
 */
public class MinIoBlobStorageProvider implements BlobStorageProvider {

    @Override
    public @NotNull String locationPrefix() {
        return MinIoUtils.URL_PREFIX;
    }

    @Override
    public boolean exists(@Nullable String propertyPrefix, @NotNull String location) {
        return MinIoUtils.existsS3Bucket(propertyPrefix, bucketName(location));
    }

    @Override
    public @NotNull BlobStorage open(@Nullable String propertyPrefix, @NotNull String location) throws IOException {
        if (propertyPrefix == null || propertyPrefix.isBlank())
            throw new IOException("Property prefix need to be given for generic S3 storages!");
        return MinIoUtils.openDefaultS3Storage(propertyPrefix, bucketName(location));
    }

    private static String bucketName(@NotNull String location) {
        return location.substring(MinIoUtils.URL_PREFIX.length()).split("/")[0];
    }
}
