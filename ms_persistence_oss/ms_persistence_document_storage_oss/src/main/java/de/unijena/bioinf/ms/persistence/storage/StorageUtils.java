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

import de.unijena.bioinf.ChemistryBase.chem.InChI;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.chem.RetentionTime;
import de.unijena.bioinf.ChemistryBase.chem.Smiles;
import de.unijena.bioinf.ChemistryBase.ms.*;
import de.unijena.bioinf.ChemistryBase.ms.ft.Ms1IsotopePattern;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import de.unijena.bioinf.babelms.cef.P;
import de.unijena.bioinf.ms.annotations.Ms2ExperimentAnnotation;
import de.unijena.bioinf.ms.persistence.model.core.DataSource;
import de.unijena.bioinf.ms.persistence.model.core.feature.*;
import de.unijena.bioinf.ms.persistence.model.core.feature.DetectedAdducts;
import de.unijena.bioinf.ms.persistence.model.core.feature.DetectedElements;
import de.unijena.bioinf.ms.persistence.model.core.spectrum.IsotopePattern;
import de.unijena.bioinf.ms.persistence.model.core.spectrum.MSData;
import de.unijena.bioinf.ms.persistence.model.core.spectrum.MergedMSnSpectrum;
import de.unijena.bioinf.ms.properties.ParameterConfig;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.Sirius;
import de.unijena.bioinf.sirius.SiriusCachedFactory;
import de.unijena.bioinf.sirius.merging.HighIntensityMsMsMerger;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.InvalidPathException;
import java.util.regex.Pattern;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
public class StorageUtils {
    private static SiriusCachedFactory SIRIUS_PROVIDER;

    public synchronized static SiriusCachedFactory siriusProvider() {
        if (SIRIUS_PROVIDER == null)
            SIRIUS_PROVIDER = new SiriusCachedFactory();
        return SIRIUS_PROVIDER;
    }

    public static Ms2Experiment toMs2Experiment(@NotNull AlignedFeatures feature, @NotNull ParameterConfig config) {
        MSData spectra = feature.getMSData().orElseThrow();

        //should we copy or not?
        MutableMs2Experiment exp = new MutableMs2Experiment();
        exp.addAnnotationsFrom(config, Ms2ExperimentAnnotation.class);
        exp.setMs2Spectra(spectra.getMsnSpectra() != null ? Collections.unmodifiableList(spectra.getMsnSpectra()).stream().map(MergedMSnSpectrum::toMs2Spectrum).toList() : List.of());
        exp.setMergedMs2Spectrum(spectra.getMergedMSnSpectrum() != null ? spectra.getMergedMSnSpectrum() : null);
        exp.setMs1Spectra(Stream.of(spectra.getIsotopePattern(), spectra.getMergedMs1Spectrum())
                .filter(Objects::nonNull).collect(Collectors.toList()));
        exp.setMergedMs1Spectrum(spectra.getMergedMs1Spectrum());
        exp.setName(feature.getName());
        exp.setFeatureId(feature.getExternalFeatureId());
        exp.setIonMass(feature.getAverageMass());
        exp.setMolecularFormula(feature.getMolecularFormula());

        exp.setPrecursorIonType(PrecursorIonType.unknown(feature.getCharge()));

        feature.getDataSource().ifPresent(s -> {
            URI sourceUri = sourceUri(s.getSource(), FileSystems.getDefault());
            if (sourceUri == null)
                return;
            if (s.getFormat() == DataSource.Format.JENA_MS)
                exp.setSource(new MsFileSource(sourceUri));
            else
                exp.setSource(new SpectrumFileSource(sourceUri));
        });
        exp.setAnnotation(RetentionTime.class, feature.getRetentionTime());
        de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts adduct = toMs2ExpAnnotation(feature.getDetectedAdducts());
        if (adduct!=null) exp.setAnnotation(de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.class, adduct);
        de.unijena.bioinf.ChemistryBase.ms.DetectedElements elems = toMs2ExpAnnotation(feature.getDetectedElements());
        if (elems!=null) exp.setAnnotation(de.unijena.bioinf.ChemistryBase.ms.DetectedElements.class, elems);
        return exp;
    }

    /** A Windows path written as the path of a URI: {@code /C:/...}. */
    private static final Pattern WINDOWS_PATH_WITH_LEADING_SLASH = Pattern.compile("^/[A-Za-z]:[/\\\\].*");

    /**
     * The URI of a feature's stored source file, or {@code null} if the source is no path on the given file system.
     * Files uploaded over the API are kept in an in-memory file system, and on Windows their source was stored as
     * {@code /C:/...}, which is no Windows path (GitHub #287). The source is informative only, so a feature whose
     * source cannot be read is computed without one.
     */
    static @Nullable URI sourceUri(@Nullable String source, FileSystem fileSystem) {
        if (source == null)
            return null;
        try {
            return fileSystem.getPath(source).toUri();
        } catch (InvalidPathException e) {
            if (WINDOWS_PATH_WITH_LEADING_SLASH.matcher(source).matches()) {
                try {
                    return fileSystem.getPath(source.substring(1)).toUri();
                } catch (InvalidPathException ignored) {
                    // fall through to the warning below
                }
            }
            log.warn("Source '{}' of a feature is no valid path. Continuing without it: {}", source, e.getMessage());
            return null;
        }
    }

    public static AlignedFeatures fromMs2Experiment(Ms2Experiment exp) {
        Sirius sirius = siriusProvider().sirius(exp.getAnnotation(MsInstrumentation.class)
                .orElse(MsInstrumentation.Unknown)
                .getRecommendedProfile());

        boolean hasMs2 = !(exp.getMs2Spectra() == null || exp.getMs2Spectra().isEmpty());
        boolean hasMS1 = !(exp.getMs1Spectra().isEmpty() && exp.getMergedMs1Spectrum()==null);

        // build MsData
        MSData.MSDataBuilder builder = MSData.builder();

        Double precursorIntensity = null;
        //processed MS1 information
        if (hasMS1) {
            ProcessedInput pinput;
            try {
                pinput = sirius.preprocessForMs1Analysis(exp);
            } catch (Exception e) {
                // When we get data from third party tools, it sometimes happens that adduct/mass/formula are
                // contradictory, usually due to a false formula annotation. Instead of throwing the data away, we try
                // to import it without formula and unknown adduct.
                log.warn("Error preprocessing feature at rt={}, mz={}, name={}. Retry without formula and with unknown adduct. Cause: {}",
                        exp.getAnnotation(RetentionTime.class).map(Objects::toString).orElse("N/A"), Math.round(exp.getIonMass()), exp.getName(), e.getMessage());
                ((MutableMs2Experiment) exp).setPrecursorIonType(PrecursorIonType.unknown(exp.getPrecursorIonType().getCharge()));
                ((MutableMs2Experiment) exp).setMolecularFormula(null);
                exp.removeAnnotation(InChI.class);
                exp.removeAnnotation(Smiles.class);
                pinput = sirius.preprocessForMs1Analysis(exp);
            }

            Optional<SimpleSpectrum> mergedMs1 = pinput.getAnnotation(MergedMs1Spectrum.class)
                    .filter(MergedMs1Spectrum::notEmpty).map(mergedAno -> mergedAno.mergedSpectrum);
            mergedMs1.ifPresent(spectrum -> builder.mergedMs1Spectrum(cleanMergedMs1DataForImport(spectrum)));
            // there is no LC-MS trace to take an apex from, so the precursor peak in the MS1 is the feature's MS1 intensity
            precursorIntensity = mergedMs1.map(spectrum -> precursorIntensityOf(spectrum, exp.getIonMass(),
                    exp.getAnnotationOrDefault(MS1MassDeviation.class).allowedMassDeviation)).orElse(null);
            pinput.getAnnotation(Ms1IsotopePattern.class).filter(Ms1IsotopePattern::notEmpty)
                    .ifPresent(isotopeAno -> builder.isotopePattern(new IsotopePattern(isotopeAno.getSpectrum(), IsotopePattern.Type.AVERAGE)));
        }

        if (hasMs2){
            List<MutableMs2Spectrum> cleanedMs2 = exp.getMs2Spectra().stream().map(StorageUtils::cleanMsnDataForImport).toList();
            final SimpleSpectrum mergedMsn =
                    Spectrums.getNormalizedSpectrum(
                            cleanMergedMsnDataForImport(
                                    HighIntensityMsMsMerger.mergePeaks(cleanedMs2, exp.getIonMass(), new Deviation(10), false, true)
                            ), Normalization.Sum);
            builder.mergedMSnSpectrum(mergedMsn);
            //we use the "unprocessed" spectra here to store the real intensities without normalization
            builder.msnSpectra(cleanedMs2.stream().map(StorageUtils::msnSpectrumFrom).toList());
        }
        MSData msData = builder.build();

        int charge = exp.getPrecursorIonType().getCharge();
        if (msData.getMsnSpectra() != null) {
            for (MergedMSnSpectrum spec : msData.getMsnSpectra()) {
                spec.setCharge(charge);
            }
        }

        //handle detected adducts that have been detected during the preprocessing step above.
        de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts det = exp
                .getAnnotation(de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.class)
                .orElse(new de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts());
        de.unijena.bioinf.ChemistryBase.ms.DetectedElements el = exp
                .getAnnotation(de.unijena.bioinf.ChemistryBase.ms.DetectedElements.class)
                .orElse(null);

        PossibleAdducts ionTypeAdducts = new PossibleAdducts(exp.getPrecursorIonType());
        if (!exp.getPrecursorIonType().isIonizationUnknown()) {
            PossibleAdducts inputFileAdducts = det.get(de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.Source.INPUT_FILE);
            det.put(de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.Source.INPUT_FILE,
                    inputFileAdducts == null ? ionTypeAdducts : PossibleAdducts.union(inputFileAdducts, ionTypeAdducts));
        } else if (!det.hasAdducts()){
            det.put(de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.Source.INPUT_FILE, ionTypeAdducts);
        }

        // build feature
        Feature feature = Feature.builder()
                .retentionTime(exp.getAnnotation(RetentionTime.class).orElse(null))
                .averageMass(exp.getMs2Spectra().stream().mapToDouble(Ms2Spectrum::getPrecursorMz).average().orElse(exp.getIonMass()))
                .apexIntensity(precursorIntensity)
                .charge((byte) charge)
                .build();

        AlignedFeatures alignedFeature = AlignedFeatures.singleton(feature, msData);
        alignedFeature.setDataSource(DataSource.fromPath(exp.getSourceString()));
        alignedFeature.setName(exp.getName());
        alignedFeature.setExternalFeatureId(exp.getFeatureId());
        alignedFeature.setMolecularFormula(exp.getMolecularFormula());
        alignedFeature.setDetectedAdducts(StorageUtils.fromMs2ExpAnnotation(det));
        if (el!=null) alignedFeature.setDetectedElements(StorageUtils.fromMs2ExpAnnotation(el));
        alignedFeature.setHasMs1(msData.getMergedMs1Spectrum() != null);
        alignedFeature.setHasMsMs((msData.getMsnSpectra() != null && !msData.getMsnSpectra().isEmpty()) || (msData.getMergedMSnSpectrum() != null));

        return alignedFeature;
    }

    private static MergedMSnSpectrum msnSpectrumFrom(Ms2Spectrum<Peak> ms2Spectrum) {
        final MergedMSnSpectrum msn = new MergedMSnSpectrum();
        if (ms2Spectrum.getIonization() != null) msn.setCharge(ms2Spectrum.getIonization().getCharge());
        msn.setPeaks(new SimpleSpectrum(ms2Spectrum));
        msn.setMsLevel(ms2Spectrum.getMsLevel());
        msn.setMergedCollisionEnergy(ms2Spectrum.getCollisionEnergy());
        msn.setMergedPrecursorMz(ms2Spectrum.getPrecursorMz());
        return msn;
    }

    public static DetectedAdducts fromMs2ExpAnnotation(@Nullable de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts adducts) {
        if (adducts == null)
            return null;

        //add empty
        List<DetectedAdduct> featureAdducts = new ArrayList<>();
        for (Map.Entry<de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.Source, PossibleAdducts> adductsEntry : adducts.entrySet()) {
            if (adductsEntry.getValue() == null || adductsEntry.getValue().isEmpty()){
                featureAdducts.add(DetectedAdduct.empty(adductsEntry.getKey()));
            }else {
                adductsEntry.getValue().forEach(precursorIonType ->
                        featureAdducts.add(DetectedAdduct.builder().adduct(precursorIonType).source(adductsEntry.getKey()).build()));
            }
        }
        DetectedAdducts featureDetectedAdducts = new DetectedAdducts();
        featureDetectedAdducts.addAll(featureAdducts);
        return featureDetectedAdducts;
    }
    public static DetectedElements fromMs2ExpAnnotation(@Nullable de.unijena.bioinf.ChemistryBase.ms.DetectedElements elements) {
        if (elements == null)
            return null;

        DetectedElements el = new DetectedElements();
        el.addDetectedElements(elements);
        return el;
    }

    public static de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts toMs2ExpAnnotation(@Nullable DetectedAdducts adducts) {
        if (adducts == null)
            return null;
        de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts dA = new de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts();

        Map<de.unijena.bioinf.ChemistryBase.ms.DetectedAdducts.Source, List<PrecursorIonType>> adductsBySource =
                adducts.getDetectedAdductsStr().collect(Collectors.groupingBy(
                        DetectedAdduct::getSource, Collectors.mapping(DetectedAdduct::getAdduct, Collectors.toList())));

        adductsBySource.forEach((s, v) -> dA.put(s, new PossibleAdducts(v.stream().filter(Objects::nonNull).distinct().toArray(PrecursorIonType[]::new))));
        return dA;
    }
    public static de.unijena.bioinf.ChemistryBase.ms.DetectedElements toMs2ExpAnnotation(@Nullable DetectedElements elements) {
        if (elements == null)
            return null;
        final HashMap<de.unijena.bioinf.ChemistryBase.ms.DetectedElements.Source, PossibleElement[]> map = new HashMap<>();
        for (Map.Entry<de.unijena.bioinf.ChemistryBase.ms.DetectedElements.Source, DetectedElementalComposition> entry : elements.getDetectedElements().entrySet()) {
            DetectedElementalComposition e = entry.getValue();
            PossibleElement[] elems = new PossibleElement[e.getElements().length];
            Integer[] ups = e.getUpperbounds();
            for (int i=0; i < e.getElements().length; ++i) {
                elems[i] = new PossibleElement(e.getElements()[i], e.getLogits()[i], 0, ups==null || ups[i]==null ? -1 : ups[i]);
            }
            map.put(entry.getKey(), elems);
        }
        return new de.unijena.bioinf.ChemistryBase.ms.DetectedElements(map);
    }

    /**
     * The MS1 intensity of a feature that has no LC-MS trace to take an apex from: the intensity of the most
     * intense peak within {@code dev} of {@code ionMass} in the merged MS1 spectrum - the precursor peak.
     *
     * @return that intensity, or null when there is no spectrum, no peak within the window, or no positive intensity
     */
    public static @Nullable Double precursorIntensityOf(@Nullable SimpleSpectrum mergedMs1, double ionMass, @NotNull Deviation dev) {
        if (mergedMs1 == null || mergedMs1.isEmpty() || !(ionMass > 0))
            return null;
        int peak = Spectrums.mostIntensivePeakWithin(mergedMs1, ionMass, dev);
        if (peak < 0)
            return null;
        double intensity = mergedMs1.getIntensityAt(peak);
        return intensity > 0 ? intensity : null;
    }

    public static <P extends Peak, S extends Spectrum<P>> SimpleSpectrum cleanMergedMs1DataForImport(S mergedMs1Spectrum) {
        return cleanSpectrum(mergedMs1Spectrum);
    }

    public static <P extends Peak, S extends Spectrum<P>> SimpleSpectrum cleanMergedMsnDataForImport(S mergedMsnSpectrum) {
        return cleanSpectrum(mergedMsnSpectrum);
    }

    public static <P extends Peak, S extends Ms2Spectrum<P>> MutableMs2Spectrum cleanMsnDataForImport(S msnSpectrum) {
        SimpleSpectrum cleaned = cleanSpectrum(msnSpectrum);
        MutableMs2Spectrum cleanedMs2Spectrum = new MutableMs2Spectrum(cleaned);
        cleanedMs2Spectrum.setPrecursorMz(msnSpectrum.getPrecursorMz());
        cleanedMs2Spectrum.setIonization(msnSpectrum.getIonization());
        cleanedMs2Spectrum.setCollisionEnergy(msnSpectrum.getCollisionEnergy());
        cleanedMs2Spectrum.setMsLevel( msnSpectrum.getMsLevel());
        if (msnSpectrum instanceof MutableMs2Spectrum) cleanedMs2Spectrum.setScanNumber(((MutableMs2Spectrum)msnSpectrum).getScanNumber());
        cleanedMs2Spectrum.setTotalIonCount(msnSpectrum.getTotalIonCount()); //it is probably best to keep the original count.

        return cleanedMs2Spectrum;
    }

    /**
     * This can be used for MSn spectra that are not derived from Ms2Spectrum class
     * @param msnSpectrum
     * @return
     * @param <P>
     * @param <S>
     */
    public static <P extends Peak, S extends Spectrum<P>> SimpleSpectrum cleanMsnDataInLCMSProcessingForImport(S msnSpectrum) {
        return cleanSpectrum(msnSpectrum);
    }

    /**
     * ensure that we do not store arbitrary large spectra (number if peaks) in our database.
     * we perform this before msn spectra are merged to make the stored merged Msn spectrum consistent with the one in FT computation ({@link de.unijena.bioinf.sirius.Ms2Preprocessor})
     * @param mergedMs1Spectrum
     * @return
     */
    private static <P extends Peak, S extends Spectrum<P>> SimpleSpectrum cleanSpectrum(S mergedMs1Spectrum) {
        return Spectrums.extractMostIntensivePeaks(mergedMs1Spectrum, 100, 250);
    }

}
