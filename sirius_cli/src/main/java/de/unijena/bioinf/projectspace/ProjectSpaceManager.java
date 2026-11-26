/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman, Fleming Kretschmer and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schiller University.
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

package de.unijena.bioinf.projectspace;

import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.ChemistryBase.utils.IterableWithSize;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectDetectedAdducts;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectType;
import de.unijena.bioinf.ms.rest.model.canopus.CanopusCfData;
import de.unijena.bioinf.ms.rest.model.canopus.CanopusNpcData;
import de.unijena.bioinf.ms.rest.model.fingerid.FingerIdData;
import de.unijena.bioinf.rest.NetUtils;
import de.unijena.bioinf.webapi.WebAPI;
import org.jetbrains.annotations.NotNull;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import static de.unijena.bioinf.ms.persistence.storage.SiriusProjectDocumentDatabase.SIRIUS_PROJECT_SUFFIX;

public interface ProjectSpaceManager extends IterableWithSize<Instance> {
    boolean isTempProject();
    void setTempProject(boolean tmpProject);

    Pattern PROJECT_FILENAME_VALIDATOR = Pattern.compile("[a-zA-Z0-9_-]+", Pattern.CASE_INSENSITIVE);

    /**
     * A project id that passes {@link #PROJECT_FILENAME_VALIDATOR}, for a project file of any name: the
     * {@code .sirius} suffix is dropped and every run of characters an id may not contain becomes one {@code _}.
     * The id only names the project while it is open, so the file itself keeps its name.
     */
    static String projectIdFromFileName(@NotNull String fileName) {
        String name = fileName.endsWith(SIRIUS_PROJECT_SUFFIX)
                ? fileName.substring(0, fileName.length() - SIRIUS_PROJECT_SUFFIX.length())
                : fileName;
        String id = name.replaceAll("[^a-zA-Z0-9_-]+", "_");
        return id.isEmpty() ? "project" : id;
    }

    @NotNull Instance importInstanceWithUniqueId(Ms2Experiment inputExperiment);

    @NotNull Optional<? extends Instance> findInstance(Object id);

    void writeFingerIdData(@NotNull FingerIdData pos, @NotNull FingerIdData neg);

    @NotNull Optional<FingerIdData> getFingerIdData(int charge);
    default boolean hasFingerIdData(int charge){
        return getFingerIdData(charge).isPresent();
    }

    void writeCanopusData(@NotNull CanopusCfData cfPos, @NotNull CanopusCfData cfNeg, @NotNull CanopusNpcData npcPos, @NotNull CanopusNpcData npcNeg);
    void deleteFingerprintData();

    @NotNull Optional<CanopusCfData> getCanopusCfData(int charge);
    default boolean hasCanopusCfData(int charge){
        return getCanopusCfData(charge).isPresent();
    }

    @NotNull Optional<CanopusNpcData> getCanopusNpcData(int charge);
    default boolean hasCanopusNpcData(int charge){
        return getCanopusNpcData(charge).isPresent();
    }

    int countAllFeatures();

    int countAllCompounds();

    long sizeInBytes();

    @NotNull default Optional<ProjectType> getType(){
        return Optional.empty();
    }

    @Override
    default int size() {
        return countAllFeatures();
    }

    default boolean isEmpty() {
        return size() == 0;
    }

    void close() throws IOException;

    /**
     * This checks whether the data files are compatible with them on the server. Since have had versions of the PS with
     * incomplete data files it also loads missing files from the server but only if the existing ones are compatible.
     * <p>
     * Results are cached!
     *
     * @param interrupted Tell the waiting job how it can check if it was interrupted
     * @return true if data files are  NOT incompatible with the Server version (compatible or not existent)
     * @throws TimeoutException     if server request times out
     * @throws InterruptedException if waiting for server request is interrupted
     */
    boolean checkAndFixDataFiles(NetUtils.InterruptionCheck interrupted) throws TimeoutException, InterruptedException;

    String getName();

    String getLocation();

    void flush() throws IOException;

    void compact();

    void writeFingerIdDataIfMissing(WebAPI<?> api) throws IOException;

    void writeCanopusDataIfMissing(WebAPI<?> api) throws IOException;

    boolean isCompatibleWithBackendData(@NotNull WebAPI<?> api) throws InterruptedException, TimeoutException;

    default Boolean isCompatibleWithBackendDataUnchecked(@NotNull WebAPI<?> api) {
        try {
            return isCompatibleWithBackendData(api);
        } catch (InterruptedException | TimeoutException e) {
            LoggerFactory.getLogger(InstanceImporter.class).warn("Could finish compatibility check due to an error! Could not check for outdated fingerprint data. Error: " + e.getMessage());
            return null;
        }
    }

    /**
     * @return Set of all detected adducts from all features in the project
     */
    @NotNull
    ProjectDetectedAdducts getDetectedAdducts();

}
