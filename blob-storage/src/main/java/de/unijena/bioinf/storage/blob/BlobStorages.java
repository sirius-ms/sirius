/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman, Fleming Kretschmer and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schilller University.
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

package de.unijena.bioinf.storage.blob;

import de.unijena.bioinf.storage.blob.file.FileBlobStorage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.regex.Pattern;

/**
 * Opens storages by location: a location with a URL scheme ({@code s3://...}) goes to the {@link BlobStorageProvider}
 * registered for it, anything else is a directory.
 */
public class BlobStorages {
    private static final Pattern URL_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*://");

    private static final List<BlobStorageProvider> PROVIDERS = ServiceLoader
            .load(BlobStorageProvider.class, BlobStorageProvider.class.getClassLoader())
            .stream().map(ServiceLoader.Provider::get).toList();

    /**
     * @return the provider for a location with a URL scheme, or empty for a plain path
     * @throws IOException if the location has a URL scheme that no provider on the classpath handles
     */
    private static Optional<BlobStorageProvider> providerFor(@NotNull String location) throws IOException {
        if (!URL_SCHEME.matcher(location).find())
            return Optional.empty();
        for (BlobStorageProvider provider : PROVIDERS)
            if (location.startsWith(provider.locationPrefix()))
                return Optional.of(provider);
        throw new IOException("No storage support for location `" + location + "` is installed.");
    }

    public static boolean exists(@Nullable String propertyPrefix, @NotNull String bucketPath) throws IOException {
        if (!bucketPath.isBlank()) {
            Optional<BlobStorageProvider> provider = providerFor(bucketPath);
            if (provider.isPresent())
                return provider.get().exists(propertyPrefix, bucketPath);
            return FileBlobStorage.exists(Path.of(bucketPath));
        }
        throw new IOException("Unsupported Blob storage location `" + bucketPath + "`.");
    }


    public static BlobStorage openDefault(@Nullable String propertyPrefix, @NotNull String bucketPath) throws IOException  {
        if (!bucketPath.isBlank()) {
            Optional<BlobStorageProvider> provider = providerFor(bucketPath);
            if (provider.isPresent())
                return provider.get().open(propertyPrefix, bucketPath);
            if (Files.isDirectory(Path.of(bucketPath)))
                return new FileBlobStorage(Path.of(bucketPath));
        }
        throw new IOException("Unsupported Blob storage location or location does not exist: '" + bucketPath + "'.");
    }


    public static BlobStorage createDefault(@Nullable String propertyPrefix, @NotNull String bucketPath) throws IOException {
        if (!bucketPath.isBlank()) {
            if (providerFor(bucketPath).isPresent())
                throw new UnsupportedOperationException("Creating storage location `" + bucketPath + "` is not supported.");
            return createDefaultFileStore(bucketPath);
        }
        throw new IOException("Unsupported Blob storage location `" + bucketPath + "`.");
    }


    public static FileBlobStorage createDefaultFileStore(@NotNull String path) throws IOException {
        return createDefaultFileStore(Path.of(path));
    }

    public static FileBlobStorage createDefaultFileStore(@NotNull Path p) throws IOException {
        if (Files.notExists(p))
            Files.createDirectories(p);
        if (!FileBlobStorage.exists(p)) {
            return new FileBlobStorage(p);
        }
        throw new IOException("Illegal Storage location `" + p + "`! Must either not exist or be an empty directory");
    }
}
