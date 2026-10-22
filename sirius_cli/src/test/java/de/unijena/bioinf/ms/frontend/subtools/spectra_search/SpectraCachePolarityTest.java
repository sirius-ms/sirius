package de.unijena.bioinf.ms.frontend.subtools.spectra_search;

import de.unijena.bioinf.chemdb.WebWithCustomDatabase;
import de.unijena.bioinf.chemdb.custom.CustomDataSources;
import de.unijena.bioinf.spectraldb.entities.MergedReferenceSpectrum;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The analogue search compares every compound with all reference spectra of its polarity. A job is in practice of one
 * polarity, so only that half of the libraries is loaded, once per job.
 */
class SpectraCachePolarityTest {

    @Test
    void onlyTheRequestedPolarityIsLoadedAndOnlyOnce() {
        WebWithCustomDatabase chemDB = mock(WebWithCustomDatabase.class);
        List<CustomDataSources.Source> dbs = List.of(mock(CustomDataSources.Source.class));
        Map<CustomDataSources.Source, List<MergedReferenceSpectrum>> positive = Map.of(dbs.getFirst(), List.of(mock(MergedReferenceSpectrum.class)));
        when(chemDB.getAllMergedSpectraByPolarity(dbs, true)).thenReturn(positive);

        SpectraCache cache = new SpectraCache(chemDB, dbs);
        assertSame(positive.get(dbs.getFirst()), cache.getAllMergedSpectra(1).get(dbs.getFirst()));
        assertSame(positive.get(dbs.getFirst()), cache.getAllMergedSpectra(1).get(dbs.getFirst()));

        verify(chemDB, times(1)).getAllMergedSpectraByPolarity(dbs, true);
        verify(chemDB, never()).getAllMergedSpectraByPolarity(eq(dbs), eq(false));
    }

    @Test
    void aJobWithBothPolaritiesLoadsEachOnce() {
        WebWithCustomDatabase chemDB = mock(WebWithCustomDatabase.class);
        List<CustomDataSources.Source> dbs = List.of(mock(CustomDataSources.Source.class));
        when(chemDB.getAllMergedSpectraByPolarity(eq(dbs), anyBoolean())).thenReturn(Map.of());

        SpectraCache cache = new SpectraCache(chemDB, dbs);
        cache.getAllMergedSpectra(-1);
        cache.getAllMergedSpectra(1);
        cache.getAllMergedSpectra(-1);

        verify(chemDB, times(1)).getAllMergedSpectraByPolarity(dbs, false);
        verify(chemDB, times(1)).getAllMergedSpectraByPolarity(dbs, true);
    }
}
