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

package de.unijena.bioinf.ms.persistence.storage;

import de.unijena.bioinf.ChemistryBase.chem.FeatureGroup;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.fp.FingerprintData;
import de.unijena.bioinf.ChemistryBase.fp.StandardFingerprintData;
import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.babelms.ms.InputFileConfig;
import de.unijena.bioinf.chemdb.FingerprintCandidate;
import de.unijena.bioinf.chemdb.nitrite.serializers.NitriteCompoundSerializers;
import de.unijena.bioinf.ms.persistence.model.core.Compound;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectDetectedAdducts;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectMaximumIntensities;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectSourceFormats;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectType;
import de.unijena.bioinf.ms.persistence.model.sirius.*;
import de.unijena.bioinf.ms.persistence.model.sirius.serializers.CanopusPredictionDeserializer;
import de.unijena.bioinf.ms.persistence.model.sirius.serializers.CsiPredictionDeserializer;
import de.unijena.bioinf.ms.properties.ConfigType;
import de.unijena.bioinf.ms.properties.ParameterConfig;
import de.unijena.bioinf.ms.properties.PropertyManager;
import de.unijena.bioinf.ms.rest.model.fingerid.FingerIdData;
import de.unijena.bioinf.storage.db.nosql.Database;
import de.unijena.bioinf.storage.db.nosql.Filter;
import de.unijena.bioinf.storage.db.nosql.Index;
import de.unijena.bioinf.storage.db.nosql.Metadata;
import io.hypersistence.tsid.TSID;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.*;
import java.util.stream.Stream;

public interface SiriusProjectDocumentDatabase<Storage extends Database<?>> extends StatsAndTaggingSupport<Storage>, NetworkingProjectDocumentDatabase<Storage>, MsProjectDocumentDatabase<Storage> {
    String SIRIUS_PROJECT_SUFFIX = ".sirius";
    String FP_DATA_COLLECTION = "FP_DATA";
    String PROJECT_PROPERTIES_COLLECTION = "PROJECT_PROPERTIES";

    static Metadata buildMetadata() {
        return buildMetadata(Metadata.build());
    }

    static Metadata buildMetadata(@NotNull Metadata sourceMetadata) {
        sourceMetadata
                .addCollection(FP_DATA_COLLECTION, Index.unique("type", "charge"))
                .addCollection(PROJECT_PROPERTIES_COLLECTION, Index.unique("key"))

                .addRepository(Parameters.class, Index.unique("alignedFeatureId", "type"))

                .addRepository(ComputedSubtools.class, "alignedFeatureId")

                .addRepository(FormulaCandidate.class, Index.nonUnique("alignedFeatureId", "formulaRank")) //for fast sorted pages

                .addRepository(FTreeResult.class, "formulaId", Index.nonUnique("alignedFeatureId"))

                .addRepository(CsiPrediction.class, "formulaId", Index.nonUnique("alignedFeatureId"))
                .addDeserializer(CsiPrediction.class,
                        new CsiPredictionDeserializer())

                .addRepository(CanopusPrediction.class, "formulaId", Index.nonUnique("alignedFeatureId"))
                .addDeserializer(CanopusPrediction.class,
                        new CanopusPredictionDeserializer())

                .addRepository(CsiStructureSearchResult.class, "alignedFeatureId")

                .addRepository(CsiStructureMatch.class,
                        Index.unique("alignedFeatureId", "formulaId", "candidateInChiKey"),
                        Index.nonUnique("alignedFeatureId", "structureRank")) //for fast sorted pages

                .addRepository(DenovoStructureMatch.class,
                        Index.unique("alignedFeatureId", "formulaId", "candidateInChiKey"),
                        Index.nonUnique("alignedFeatureId", "structureRank")) //for fast sorted pages

                .addRepository(SpectraMatch.class,
                        Index.nonUnique("alignedFeatureId", "searchResult.candidateInChiKey", "searchResult.rank"),
                        Index.nonUnique("alignedFeatureId", "searchResult.rank"))

                .addRepository(FingerprintCandidate.class) //pk inchiKey
                .setOptionalFields(FingerprintCandidate.class, "fingerprint")
                .addSerialization(FingerprintCandidate.class,
                        new NitriteCompoundSerializers.FingerprintCandidateSerializer(),
                        new NitriteCompoundSerializers.FingerprintCandidateDeserializer(null)) //will be added later because it has to be read from project
        ;

        return sourceMetadata;
    }

    void insertFingerprintData(StandardFingerprintData<?> fpData, int charge);

    void insertFingerprintData(FingerIdData fpData, int charge);

    <T extends FingerprintData<?>> Optional<T> findFingerprintData(Class<T> dataClazz, int charge);

    <T> Optional<T> findJsonProjectProperty(@NotNull String key, Class<T> valueType);

    <T> Optional<T> findProjectProperty(@NotNull String key, Class<T> valueType);

    default Optional<Set<String>> findProjectPropertyAsStringSet(String key) {
        return findProjectProperty(key, Object.class).map(it -> (Set<String>) it);
    }

    default Optional<List<String>> findProjectPropertyAsStringList(String key) {
        return findProjectProperty(key, Object.class).map(it -> (List<String>) it);
    }

    default Optional<String> findProjectPropertyAsString(String key) {
        return findProjectProperty(key, String.class);
    }

    default Optional<Double> findProjectPropertyAsDouble(@NotNull String key) {
        return findProjectProperty(key, Double.class);
    }

    default Optional<Integer> findProjectPropertyAsInt(@NotNull String key) {
        return findProjectProperty(key, Integer.class);
    }

    default Optional<Boolean> findProjectPropertyAsBoolean(@NotNull String key) {
        return findProjectProperty(key, Boolean.class);
    }

    default <T extends Enum<T>> Optional<T> findProjectPropertyAsEnum(@NotNull String key, Class<T> dataClazz) {
        return findProjectProperty(key, dataClazz);
    }

    default Optional<ProjectType> findProjectType() {
        return findProjectProperty("projectType", ProjectType.class);
    }

    default Optional<ProjectType> upsertProjectType(@NotNull ProjectType projectType) {
        return upsertProjectProperty("projectType", projectType);
    }

    default Optional<ProjectSourceFormats> findProjectSourceFormats() {
        return findJsonProjectProperty("projectSourceFormats", ProjectSourceFormats.class);
    }

    default Optional<ProjectSourceFormats> upsertProjectSourceFormats(@NotNull ProjectSourceFormats projectSourceFormats) {
        return upsertJsonProjectProperty("projectSourceFormats", projectSourceFormats);
    }

    /** Project property holding the {@link ProjectMaximumIntensities}; absent until they have been derived. */
    String PROJECT_MAXIMUM_INTENSITIES_KEY = "projectMaximumIntensities";

    /**
     * The maxima as stored, without deriving them: empty for a project whose maxima have not been derived yet.
     * Use {@link #getMaximumIntensities()} to read them as the project holds them.
     */
    default Optional<ProjectMaximumIntensities> findProjectMaximumIntensities() {
        return findJsonProjectProperty(PROJECT_MAXIMUM_INTENSITIES_KEY, ProjectMaximumIntensities.class);
    }

    default Optional<ProjectMaximumIntensities> upsertProjectMaximumIntensities(@NotNull ProjectMaximumIntensities maxima) {
        return upsertJsonProjectProperty(PROJECT_MAXIMUM_INTENSITIES_KEY, maxima);
    }

    /**
     * The project's maximum intensities, derived from every feature and stored the first time they are asked
     * for in a project that has none yet - a read of the whole {@code Feature} collection, once per project.
     * From then on every feature written is folded in as it is written.
     * <p>
     * The value returned is shared: read it, never fold into it - {@link ProjectMaximumIntensities#copy()} for that.
     */
    @NotNull ProjectMaximumIntensities getMaximumIntensities();

    /**
     * Derives and stores the maxima as {@link #getMaximumIntensities()} would - if the project has none yet -
     * and hands back what it read for them that the intensities of the aligned features are computed from, so
     * that whoever is about to compute all of those - the search index build - does not read every run feature
     * a second time. About 24 bytes per run feature, for as long as the caller holds on to it.
     *
     * @return empty if the maxima were derived already, and nothing was read
     */
    Optional<RunFeatureValues> deriveMaximumIntensitiesKeepingRunFeatures();

    /**
     * Folds maxima gathered from features that were written past {@link #featuresWritten} - as a schema
     * conversion writes them - into the stored ones. A project that stores none yet is left so: its maxima are
     * derived from every feature when first asked for, the written ones among them.
     */
    void foldIntoMaximumIntensities(@NotNull ProjectMaximumIntensities written) throws IOException;

    /**
     * Project property tracking the SIRIUS project-data schema version this project's data conforms to, as one
     * integer - see {@link ProjectSchemaVersion#encoded()}. Says nothing about how the storage underneath lays
     * that data out - see {@code NitriteDatabase#isCompactionRecommended()} for that; it gates the one-time data
     * conversion of older projects (see {@code ProjectSchemaMigrator}). Absent means "pre-versioning".
     * <p>
     * Every released SIRIUS reads this key as an integer and compares it with its own, so it stays one: a
     * project of a newer version still opens there, with a warning.
     */
    String PROJECT_SCHEMA_VERSION_KEY = "projectSchemaVersion";

    /**
     * The project-data schema version a project written by this build conforms to.
     * <p>
     * Raise it when a field is added that older projects cannot derive on the fly, and teach
     * {@code ProjectSchemaMigrator} to produce it in the same change - the two are asserted to agree, because a
     * conversion left behind would quietly hand back projects a version older than newly created ones. Raise the
     * minor version when versions of the same major version can still read what the conversion produces, and
     * the major version when they cannot: they refuse a project of a newer major version.
     */
    ProjectSchemaVersion CURRENT_PROJECT_SCHEMA_VERSION = new ProjectSchemaVersion(0, 4);

    default Optional<ProjectSchemaVersion> findProjectSchemaVersion() {
        return findProjectPropertyAsInt(PROJECT_SCHEMA_VERSION_KEY).map(ProjectSchemaVersion::decode);
    }

    default void upsertProjectSchemaVersion(@NotNull ProjectSchemaVersion version) {
        upsertProjectProperty(PROJECT_SCHEMA_VERSION_KEY, version.encoded());
    }

    /**
     * Refuses a project this version cannot read - one of a newer major project-data schema - before anything is
     * written to it.
     *
     * @throws IncompatibleProjectSchemaException if the project records a major version newer than this build's
     */
    default void requireReadableSchema() throws IOException {
        Optional<ProjectSchemaVersion> recorded = findProjectSchemaVersion();
        if (recorded.isPresent() && !CURRENT_PROJECT_SCHEMA_VERSION.canRead(recorded.get()))
            throw new IncompatibleProjectSchemaException(getStorage().location().toString(), recorded.get(),
                    CURRENT_PROJECT_SCHEMA_VERSION);
    }

    default Optional<ProjectDetectedAdducts> findDetectedAdducts() {
        return findProjectPropertyAsStringSet("detectedAdducts")
                .map(it -> ProjectDetectedAdducts.builder().detectedAdducts(it).build());
    }

    default Optional<ProjectDetectedAdducts> addToDetectedAdducts(@NotNull Collection<PrecursorIonType> detectedAdducts) {
        Set<String> adducts = findProjectPropertyAsStringSet("detectedAdducts").orElse(new HashSet<>());
        detectedAdducts.stream().map(PrecursorIonType::toString).forEach(adducts::add);
        return upsertProjectProperty("detectedAdducts", adducts)
                .map(it -> ProjectDetectedAdducts.builder().detectedAdducts(it).build());
    }

    @SneakyThrows
    default boolean removeProjectProperty(@NotNull String key) {
        return getStorage().removeAll(PROJECT_PROPERTIES_COLLECTION, Filter.where("key").eq(key)) > 0;
    }


    <T> Optional<T> upsertProjectProperty(String key, T value);

    <T> Optional<T> upsertJsonProjectProperty(String key, T value);

    @SneakyThrows
    default Optional<CsiStructureSearchResult> findCsiStructureSearchResult(long alignedFeatureId, boolean includeStructureMatches) {
        Optional<CsiStructureSearchResult> result = getStorage().getByPrimaryKey(alignedFeatureId, CsiStructureSearchResult.class);
        if (includeStructureMatches && result.isPresent())
            getStorage().fetchAllChildren(result.get(), "alignedFeatureId", "matches", CsiStructureMatch.class);
        return result;
    }

    @SneakyThrows
    default Stream<DenovoStructureMatch> findDeNovoStructureSearchResult(long alignedFeatureId) {
        return findByFeatureIdStr(alignedFeatureId, DenovoStructureMatch.class);
    }

    @SneakyThrows
    default Stream<CanopusPrediction> findCanopusResult(long alignedFeatureId, long formulaId) {
        return findByFeatureIdAndFormulaIdStr(alignedFeatureId, formulaId, CanopusPrediction.class);
    }

    @SneakyThrows
    default Optional<Ms2Experiment> fetchMsDataAndConfigsAsMsExperiment(@Nullable final AlignedFeatures feature) {
        if (feature == null)
            return Optional.empty();

        if (feature.getMSData().isEmpty())
            fetchMsData(feature);

        if (feature.getMSData().isEmpty())
            return Optional.empty();

        ParameterConfig config = getConfig(feature.getAlignedFeatureId(), ConfigType.PROJECT)
                .map(Parameters::newParameterConfig)
                .orElse(PropertyManager.DEFAULTS);

        return Optional.of(StorageUtils.toMs2Experiment(feature, config));
    }

    @SneakyThrows
    default Optional<Ms2Experiment> findAlignedFeatureAsMsExperiment(long alignedFeatureId) {
        return getStorage().getByPrimaryKey(alignedFeatureId, AlignedFeatures.class)
                .flatMap(this::fetchMsDataAndConfigsAsMsExperiment);
    }

    default <A extends StructureMatch> A fetchFingerprintCandidate(@NotNull final A structureMatch) {
        return fetchFingerprintCandidate(structureMatch, true);
    }

    @SneakyThrows
    default <A extends StructureMatch> A fetchFingerprintCandidate(@NotNull final A structureMatch, boolean includeFingerprint) {
        String[] opts = includeFingerprint ? new String[]{"fingerprint"} : new String[0];
        getStorage().fetchChild(structureMatch, "candidateInChiKey", "inchikey", "candidate", FingerprintCandidate.class, opts);
        return structureMatch;
    }

    @SneakyThrows
    default int upsertConfig(long alignedFeatureId, @NotNull ConfigType type, ParameterConfig config) {
        return upsertConfig(alignedFeatureId, type, config, true);
    }

    @SneakyThrows
    default int upsertConfig(long alignedFeatureId, @NotNull ConfigType type, ParameterConfig config, boolean modificationOnly) {
        getStorage().removeAll(Filter.and(
                Filter.where("alignedFeatureId").eq(alignedFeatureId),
                Filter.where("type").eq(type.name())), Parameters.class);
        return getStorage().insert(Parameters.of(config, type, alignedFeatureId, modificationOnly));
    }

    @SneakyThrows
    default Optional<Parameters> getConfig(long alignedFeatureId, @NotNull ConfigType type) {
        return getStorage().findStr(
                Filter.and(
                        Filter.where("alignedFeatureId").eq(alignedFeatureId),
                        Filter.where("type").eq(type.name())),
                Parameters.class
        ).findFirst();
    }

    @SneakyThrows
    default AlignedFeatures importMs2ExperimentAsAlignedFeature(Ms2Experiment exp) {
        AlignedFeatures alignedFeature = StorageUtils.fromMs2Experiment(exp);

        final FeatureGroup fg = exp.getAnnotationOrNull(FeatureGroup.class);
        final long cuud;
        if (fg == null || fg.getGroupId() < 0)
            cuud = TSID.fast().toLong();
        else
            cuud = fg.getGroupId();

        if (!getStorage().containsPrimaryKey(cuud, Compound.class)) {
            //create new compound since compound does yet not exist.
            Compound.CompoundBuilder builder = Compound.builder()
                    .adductFeatures(List.of(alignedFeature))
                    .compoundId(cuud);
            // singleton feature
            if (fg == null)
                builder.name(alignedFeature.getName()).rt(alignedFeature.getRetentionTime());
            else
                builder.name(fg.getGroupName()).rt(fg.getGroupRt());

            importCompounds(List.of(builder.build()));
        } else {
            importAlignedFeatures(List.of(alignedFeature), cuud);
        }
        //add configs that might have been read from input file to project space
        Parameters config = exp.getAnnotation(InputFileConfig.class).map(InputFileConfig::config)
                .map(c -> Parameters.of(c, ConfigType.INPUT_FILE, true)).orElse(null);
        if (config != null) {
            config.setAlignedFeatureId(alignedFeature.getAlignedFeatureId());
            getStorage().insert(config);
        }
        return alignedFeature;
    }

    default List<AlignedFeatures> importMs2ExperimentsAsAlignedFeatures(List<Ms2Experiment> ms2Experiments) throws IOException {
        List<AlignedFeatures> alignedFeatures = ms2Experiments.stream().map(StorageUtils::fromMs2Experiment).toList();
        List<Compound> compounds = alignedFeatures.stream().map(
                alignedFeature -> Compound.builder()
                        .name(alignedFeature.getName())
                        .rt(alignedFeature.getRetentionTime())
                        .adductFeatures(List.of(alignedFeature))
                        .build()
        ).toList();
        importCompounds(compounds);
        return alignedFeatures;
    }


    @SneakyThrows
    default <T extends StructureMatch> Optional<T> findTopStructureMatchByFeatureId(long alignedFeatureId, Class<T> clzz) {
        return getStorage().findStr(
                Filter.and(
                        Filter.where("alignedFeatureId").eq(alignedFeatureId),
                        Filter.where("structureRank").eq(1)
                ), clzz).findFirst();
    }

    @SneakyThrows
    default Optional<FormulaCandidate> findTopFormulaCandidateByFeatureId(long alignedFeatureId) {
        return getStorage().findStr(
                        Filter.and(
                                Filter.where("alignedFeatureId").eq(alignedFeatureId),
                                Filter.where("formulaRank").eq(1)
                        ), de.unijena.bioinf.ms.persistence.model.sirius.FormulaCandidate.class)
                .findFirst();
    }

    default <T> Stream<T> findByFeatureIdStr(long alignedFeatureId, Class<T> clzz, String... optFields) {
        return stream(findByFeatureId(alignedFeatureId, clzz, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureId(long alignedFeatureId, Class<T> clzz, String... optFields) {
        return getStorage().find(Filter.where("alignedFeatureId").eq(alignedFeatureId), clzz, optFields);
    }

    default <T> Stream<T> findByFeatureIdStr(long alignedFeatureId, Class<T> clzz, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return stream(findByFeatureId(alignedFeatureId, clzz, sortField, sortOrder, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureId(long alignedFeatureId, Class<T> clzz, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return getStorage().find(Filter.where("alignedFeatureId").eq(alignedFeatureId), clzz, sortField, sortOrder, optFields);
    }

    default <T> Stream<T> findByFeatureIdStr(long alignedFeatureId, Class<T> clzz, long offset, int pageSize, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return stream(findByFeatureId(alignedFeatureId, clzz, offset, pageSize, sortField, sortOrder, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureId(long alignedFeatureId, Class<T> clzz, long offset, int pageSize, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return getStorage().find(Filter.where("alignedFeatureId").eq(alignedFeatureId), clzz, offset, pageSize, sortField, sortOrder, optFields);
    }

    default <T> Stream<T> findByFormulaIdStr(long formulaId, Class<T> clzz) {
        return stream(findByFormulaId(formulaId, clzz));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFormulaId(long formulaId, Class<T> clzz) {
        return getStorage().find(Filter.where("formulaId").eq(formulaId), clzz);
    }

    default <T> Stream<T> findByInChIStr(@NotNull String candidateInChiKey, Class<T> clzz, String... optFields) {
        return stream(findByInChI(candidateInChiKey, clzz, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByInChI(@NotNull String candidateInChiKey, Class<T> clzz, String... optFields) {
        return getStorage().find(Filter.where("candidateInChiKey").eq(candidateInChiKey), clzz, optFields);
    }

    default <T> Stream<T> findByFeatureIdAndFormulaIdStr(long alignedFeatureId, long formulaId, Class<T> clzz, long offset, int pageSize, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return stream(findByFeatureIdAndFormulaId(alignedFeatureId, formulaId, clzz, offset, pageSize, sortField, sortOrder, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureIdAndFormulaId(long alignedFeatureId, long formulaId, Class<T> clzz, long offset, int pageSize, String sortField, Database.SortOrder sortOrder, String... optFields) {
        return getStorage().find(Filter.and(
                Filter.where("alignedFeatureId").eq(alignedFeatureId),
                Filter.where("formulaId").eq(formulaId)), clzz, offset, pageSize, sortField, sortOrder, optFields);
    }

    default <T> Stream<T> findByFeatureIdAndFormulaIdStr(long alignedFeatureId, long formulaId, Class<T> clzz, String... optFields) {
        return stream(findByFeatureIdAndFormulaId(alignedFeatureId, formulaId, clzz, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureIdAndFormulaId(long alignedFeatureId, long formulaId, Class<T> clzz, String... optFields) {
        return getStorage().find(Filter.and(
                Filter.where("alignedFeatureId").eq(alignedFeatureId),
                Filter.where("formulaId").eq(formulaId)), clzz, optFields);
    }

    default <T> Stream<T> findByFeatureIdAndFormulaIdAndInChIStr(long alignedFeatureId, long formulaId, @Nullable String candidateInChiKey, Class<T> clzz, String... optFields) {
        return stream(findByFeatureIdAndFormulaIdAndInChI(alignedFeatureId, formulaId, candidateInChiKey, clzz, optFields));
    }

    @SneakyThrows
    default <T> Iterable<T> findByFeatureIdAndFormulaIdAndInChI(long alignedFeatureId, long formulaId, @Nullable String candidateInChiKey, Class<T> clzz, String... optFields) {
        if (candidateInChiKey == null)
            return findByFeatureIdAndFormulaId(alignedFeatureId, formulaId, clzz);
        return getStorage().find(Filter.and(
                Filter.where("alignedFeatureId").eq(alignedFeatureId),
                Filter.where("formulaId").eq(formulaId),
                Filter.where("candidateInChiKey").eq(candidateInChiKey)), clzz, optFields);
    }

    @SneakyThrows
    default <T> long countByFeatureId(long alignedFeatureId, Class<T> clzz) {
        return getStorage().count(Filter.where("alignedFeatureId").eq(alignedFeatureId), clzz);
    }

    @SneakyThrows
    default <T> long countByFormulaId(long formulaId, Class<T> clzz) {
        return getStorage().count(Filter.where("formulaId").eq(formulaId), clzz);
    }

    @SneakyThrows
    default <T> long deleteAllByFeatureId(long alignedFeatureId, Class<T> clzz) {
        return this.getStorage().removeAll(Filter.where("alignedFeatureId").eq(alignedFeatureId), clzz);
    }

    @SneakyThrows
    default <T> long deleteAllByFormulaId(long formulaId, Class<T> clzz) {
        return this.getStorage().removeAll(Filter.where("formulaId").eq(formulaId), clzz);
    }

    long cascadeDeleteCompound(long compoundId) throws IOException;

    long cascadeDeleteAlignedFeatures(long alignedFeatureId) throws IOException;

    long cascadeDeleteAlignedFeatures(List<Long> alignedFeatureIds) throws IOException;

}
