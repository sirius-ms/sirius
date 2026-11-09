/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman and Sebastian Böcker,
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
 *  You should have received a copy of the GNU General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.ft.Ms1IsotopePattern;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import de.unijena.bioinf.sirius.merging.HighIntensityMsMsMerger;
import de.unijena.bioinf.sirius.merging.Ms2Merger;
import de.unijena.bioinf.sirius.peakprocessor.MergedSpectrumProcessor;
import de.unijena.bioinf.sirius.peakprocessor.NoiseIntensityThresholdFilter;
import de.unijena.bioinf.sirius.peakprocessor.NormalizeToSumPreprocessor;
import de.unijena.bioinf.sirius.isotopes.IsotopePatternInRawMs2Detector;
import de.unijena.bioinf.sirius.isotopes.Ms2IsotopePeakResolver;
import de.unijena.bioinf.sirius.peakprocessor.UnmergedSpectrumProcessor;
import de.unijena.bioinf.sirius.validation.Ms2Validator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class Ms2Preprocessor extends Ms1Preprocessor {

    protected Ms2Merger ms2Merger = new HighIntensityMsMsMerger();
    protected List<MergedSpectrumProcessor> postProcessors;
    protected List<UnmergedSpectrumProcessor> preprocessors;

    public Ms2Preprocessor() {
        super();
        this.validator = new Ms2Validator();
        this.preprocessors = new ArrayList<>(Arrays.asList(
                new NormalizeToSumPreprocessor(),
                // Judges isotope peaks while the per-scan masses are still intact. It has to run before merging,
                // because merging averages peaks within its window and a 13C peak lies only 4.5 mDa below a
                // fragment carrying one more hydrogen - once averaged, neither mass survives. Does nothing under
                // IsotopeMs2Settings.IGNORE; the shipped default is FILTER, so it runs on every MS/MS computation.
                new IsotopePatternInRawMs2Detector()
        ));
        this.postProcessors = new ArrayList<>(Arrays.asList(
           new NoiseIntensityThresholdFilter()
        ));
    }

    @Override
    public ProcessedInput preprocess(Ms2Experiment experiment) {
        final ProcessedInput processedInput = super.preprocess(experiment);
        preProcessMsMs(processedInput);
        mergePeaks(processedInput);
        // must sit between merging and renormalisation: it needs the merged peaks, and it deletes some of them,
        // which changes both the base peak and the peak indices that renormalisation assigns
        final Ms2IsotopePeakResolver isotopes = new Ms2IsotopePeakResolver();
        isotopes.resolve(processedInput);
        renormalizeSpectrum(processedInput);
        postProcessMsMs(processedInput);
        replacePrecursorPeakByIsotopePeak(processedInput);
        // last: the annotations refer to peaks by index, so no step may remove or re-index peaks after this
        isotopes.annotate(processedInput);
        return processedInput;
    }


    private void replacePrecursorPeakByIsotopePeak(ProcessedInput input) {
        Ms1IsotopePattern annotation = input.getAnnotation(Ms1IsotopePattern.class, Ms1IsotopePattern::none);
        if (!annotation.isEmpty()) {

            int i = Spectrums.mostIntensivePeakWithin(annotation.getSpectrum(), input.getParentPeak().getMass(), new Deviation(20, 0.1));
            if (i>=0) {
                input.getParentPeak().setMass(annotation.getSpectrum().getMzAt(i));
            }
        }
    }

    private void renormalizeSpectrum(ProcessedInput processedInput) {
        List<ProcessedPeak> mergedPeaks = processedInput.getMergedPeaks();
        double maxIntensity = 0d;
        for (ProcessedPeak peak : mergedPeaks) {
            maxIntensity = Math.max(peak.getRelativeIntensity(), maxIntensity);
        }

        if (maxIntensity <=0) return; //the spectrum is likely artificial with just the precursor peak from MS1-only data.
        for (int k = 0; k < mergedPeaks.size(); ++k) {
            final ProcessedPeak peak = mergedPeaks.get(k);
            peak.setRelativeIntensity(peak.getRelativeIntensity()/maxIntensity);
            peak.setIndex(k);
        }

    }

    private void preProcessMsMs(ProcessedInput processedInput) {
        for (UnmergedSpectrumProcessor p : preprocessors) {
            p.process(processedInput, processedInput.getExperimentInformation());
        }
    }

    private void postProcessMsMs(ProcessedInput processedInput) {
        for (MergedSpectrumProcessor p : postProcessors) {
            p.process(processedInput);
        }
    }

    protected void mergePeaks(ProcessedInput processedInput) {
        ms2Merger.merge(processedInput);
    }

}
