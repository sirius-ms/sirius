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

package de.unijena.bioinf.ms.persistence.storage.nitrite;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.unijena.bioinf.ChemistryBase.fp.FingerprintData;
import de.unijena.bioinf.ChemistryBase.fp.StandardFingerprintData;
import de.unijena.bioinf.chemdb.FingerprintCandidate;
import de.unijena.bioinf.chemdb.nitrite.serializers.NitriteCompoundSerializers;
import de.unijena.bioinf.ms.persistence.model.sirius.CanopusPrediction;
import de.unijena.bioinf.ms.persistence.model.sirius.CsiPrediction;
import de.unijena.bioinf.ms.persistence.model.sirius.serializers.CanopusPredictionDeserializer;
import de.unijena.bioinf.ms.persistence.model.sirius.serializers.CsiPredictionDeserializer;
import de.unijena.bioinf.ms.persistence.storage.SiriusProjectDatabaseImpl;
import de.unijena.bioinf.ms.rest.model.canopus.CanopusCfData;
import de.unijena.bioinf.ms.rest.model.canopus.CanopusNpcData;
import de.unijena.bioinf.ms.rest.model.fingerid.FingerIdData;
import de.unijena.bioinf.storage.db.nosql.Filter;
import de.unijena.bioinf.storage.db.nosql.Metadata;
import de.unijena.bioinf.storage.db.nosql.nitrite.NitriteDatabase;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.dizitart.no2.collection.Document;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;


@Slf4j
public class NitriteSirirusProject extends SiriusProjectDatabaseImpl<NitriteDatabase> {
    // Unknown fields are ignored, as with every other deserializer in the storage layer (Nitrite's own
    // JacksonMapper does the same for typed repositories) - a project property is exactly the kind of
    // persisted data a schema change or an older/newer SIRIUS release can shape differently.
    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    //this is just needed to update json serializers with fingerprint data if it arrives
    private final Metadata metadata;

    public NitriteSirirusProject(@NotNull Path location) throws IOException {
        // own metadata per project: updateSerializers() writes this project's fingerprint versions into the
        // deserializers it holds, which must not leak into other open projects
        this(location, buildMetadata(), NitriteDatabase.MVStoreCompression.LZF);
    }

    private NitriteSirirusProject(@NotNull Path location, @NotNull final Metadata metadata, NitriteDatabase.MVStoreCompression compression) throws IOException {
        this(location, metadata, compression, 256, 65536); //64MiB of unsaved pages before MVStore writes a chunk
    }

    private NitriteSirirusProject(@NotNull Path location, @NotNull final Metadata metadata, NitriteDatabase.MVStoreCompression compression, int cacheSizeMiB, int commitBufferKiB) throws IOException {
        super(new NitriteDatabase(location, metadata, compression, cacheSizeMiB, commitBufferKiB, false));
        this.metadata = metadata;
        updateSerializers();
        // Said here rather than in the storage, because a project is what has a compaction to offer -
        // a custom database opened through the same storage does not (#990).
        if (getStorage().isCompactionRecommended())
            log.warn("Project '{}' is stored in a layout that holds fewer records per page than it could, which "
                            + "can make the file several times larger than needed. Compact it once to rewrite the "
                            + "layout and reclaim that space - in the GUI's project settings, with "
                            + "'sirius project --compact' on the command line, or over the API.",
                    location);
    }

    private void updateSerializers() {
        synchronized (metadata) {
            Optional<FingerIdData> csiPos = findFingerprintData(FingerIdData.class, 1);
            Optional<FingerIdData> csiNeg = findFingerprintData(FingerIdData.class, -1);

            Optional<CanopusCfData> cfPos = findFingerprintData(CanopusCfData.class, 1);
            Optional<CanopusCfData> cfNeg = findFingerprintData(CanopusCfData.class, -1);

            Optional<CanopusNpcData> npcPos = findFingerprintData(CanopusNpcData.class, 1);
            Optional<CanopusNpcData> npcNeg = findFingerprintData(CanopusNpcData.class, -1);

            if (csiPos.isPresent() && csiNeg.isPresent() && !haveIdenticalMasks(csiPos.get(), csiNeg.get()))
                log.error("Project '{}': {} Structure candidates of negative ion mode are read with the wrong mask.",
                        getStorage().location(), DIFFERENT_CSI_MASKS);

            csiPos.ifPresent(data ->
                    ((NitriteCompoundSerializers.FingerprintCandidateDeserializer) metadata.deserializers.get(FingerprintCandidate.class))
                            .setVersion(data.getFingerprintVersion()));

            ((CsiPredictionDeserializer) metadata.deserializers.get(CsiPrediction.class)).setVersions(
                    csiPos.map(FingerprintData::getFingerprintVersion).orElse(null),
                    csiNeg.map(FingerprintData::getFingerprintVersion).orElse(null));


            ((CanopusPredictionDeserializer) metadata.deserializers.get(CanopusPrediction.class)).setVersions(
                    cfPos.map(FingerprintData::getFingerprintVersion).orElse(null),
                    cfNeg.map(FingerprintData::getFingerprintVersion).orElse(null),
                    npcPos.map(FingerprintData::getFingerprintVersion).orElse(null),
                    npcNeg.map(FingerprintData::getFingerprintVersion).orElse(null));
        }
    }

    @SneakyThrows
    @Override
    public <T> Optional<T> findProjectProperty(@NotNull String key, Class<T> valueType) {
        return getStorage().findStr(PROJECT_PROPERTIES_COLLECTION, Filter.where("key").eq(key))
                .findFirst().map(d -> d.get("value", valueType));
    }

    @SneakyThrows
    @Override
    public <T> Optional<T> findJsonProjectProperty(@NotNull String key, Class<T> valueType) {
        return getStorage().findStr(PROJECT_PROPERTIES_COLLECTION, Filter.where("key").eq(key))
                .findFirst().map(d -> d.get("value", String.class))
                .map(v -> {
                    try {
                        return mapper.readValue(v, valueType);
                    } catch (JsonProcessingException e) {
                        throw new RuntimeException(e);
                    }
                });
    }


    @Override
    public <T> Optional<T> upsertJsonProjectProperty(String key, T value) {
        try {
            return (Optional<T>) upsertProjectProperty(key, mapper.writeValueAsString(value)).map(v -> {
                try {
                    return mapper.readValue(v, value.getClass());
                } catch (JsonProcessingException e) {
                    throw new RuntimeException(e);
                }
            });
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    @SneakyThrows
    @Override
    public <T> Optional<T> upsertProjectProperty(@NotNull String key, T value) {
        return (Optional<T>) getStorage().write(() -> {
            Optional<Document> old = getStorage().findStr(PROJECT_PROPERTIES_COLLECTION, Filter.where("key").eq(key))
                    .findFirst();

            Document nu;
            if (old.isPresent()) {
                nu = old.get();
                nu.put("value", value);
            } else {
                nu = Document.createDocument(Map.of("key", key, "value", value));
            }

            getStorage().upsert(PROJECT_PROPERTIES_COLLECTION, nu);

            return old.map(d -> d.get("value", value.getClass()));
        });
    }

    private <T extends FingerprintData<?>> Optional<T> findFpData(@NotNull Class<T> clzz, int charge, @NotNull Function<Document, T> expander) throws IOException {
        return getStorage().findStr(FP_DATA_COLLECTION, Filter.and(
                        Filter.where("type").eq(clzz.getSimpleName()),
                        Filter.where("charge").eq(charge)))
                .findFirst().map(expander);
    }

    @SneakyThrows
    @Override
    public <T extends FingerprintData<?>> Optional<T> findFingerprintData(Class<T> dataClazz, int charge) {
        return findFpData(dataClazz, charge, FpDataDocs.toDataFunction(dataClazz));
    }

    @SneakyThrows
    @Override
    public void insertFingerprintData(StandardFingerprintData<?> fpData, int charge) {
        // this should not be easy to update sind changing this data can make parts of the project unreadable
        // wie should provide a project update method that takes care of deleting/updating the related data.
        getStorage().insert(FP_DATA_COLLECTION, FpDataDocs.toDoc(fpData, charge));
        updateSerializers();
    }

    /**
     * Structure candidates are stored once per InChIKey, shared by the features of both charges, and their
     * fingerprints are read with the mask of the positive model ({@link #updateSerializers()}). So the CSI:FingerID
     * data of both charges must use the same mask.
     */
    private static final String DIFFERENT_CSI_MASKS = "The CSI:FingerID models of positive and negative ion mode use "
            + "different fingerprint masks, but the project stores structure candidates once for both ion modes and "
            + "reads their fingerprints with a single mask.";

    private static boolean haveIdenticalMasks(FingerIdData a, FingerIdData b) {
        return a.getFingerprintVersion().identical(b.getFingerprintVersion());
    }

    @SneakyThrows
    @Override
    public void insertFingerprintData(FingerIdData fpData, int charge) {
        final Optional<FingerIdData> otherCharge = findFingerprintData(FingerIdData.class, charge > 0 ? -1 : 1);
        if (otherCharge.isPresent() && !haveIdenticalMasks(fpData, otherCharge.get()))
            throw new IllegalStateException(DIFFERENT_CSI_MASKS);
        getStorage().upsert(FP_DATA_COLLECTION, FpDataDocs.toDoc(fpData, charge));
        updateSerializers();
    }
}
