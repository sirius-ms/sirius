package de.unijena.bioinf.ms.frontend.subtools.spectra_search;

import de.unijena.bioinf.chemdb.WebWithCustomDatabase;
import de.unijena.bioinf.chemdb.custom.CustomDataSources;
import de.unijena.bioinf.spectraldb.entities.MergedReferenceSpectrum;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public class SpectraCache {
    @Getter
    private final @NotNull WebWithCustomDatabase chemDB;
    @Getter
    private final @NotNull List<CustomDataSources.Source> selectedDbs;
    // per ion mode, loaded on first use: a job is in practice of one polarity, so the other half stays unloaded
    private volatile Map<CustomDataSources.Source, List<MergedReferenceSpectrum>> mergedSpectraPositive;
    private volatile Map<CustomDataSources.Source, List<MergedReferenceSpectrum>> mergedSpectraNegative;

    public SpectraCache(@NotNull WebWithCustomDatabase chemDB) {
        this(chemDB, CustomDataSources.getAllSelectableDbs());
    }

    public SpectraCache(@NotNull WebWithCustomDatabase chemDB, @NotNull List<CustomDataSources.Source> selectedDbs) {
        this.chemDB = chemDB;
        this.selectedDbs = selectedDbs;
    }

    Map<CustomDataSources.Source, List<MergedReferenceSpectrum>> getAllMergedSpectra(int ionmode) {
        boolean positive = ionmode > 0;
        Map<CustomDataSources.Source, List<MergedReferenceSpectrum>> spectra = positive ? mergedSpectraPositive : mergedSpectraNegative;
        if (spectra == null) {
            synchronized (this) {
                spectra = positive ? mergedSpectraPositive : mergedSpectraNegative;
                if (spectra == null) {
                    spectra = Collections.unmodifiableMap(chemDB.getAllMergedSpectraByPolarity(selectedDbs, positive));
                    if (positive)
                        mergedSpectraPositive = spectra;
                    else
                        mergedSpectraNegative = spectra;
                }
            }
        }
        return spectra;
    }
}
