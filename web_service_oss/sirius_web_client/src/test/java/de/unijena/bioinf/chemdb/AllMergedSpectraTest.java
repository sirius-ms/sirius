package de.unijena.bioinf.chemdb;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.chemdb.custom.CustomDataSources;
import de.unijena.bioinf.chemdb.custom.CustomDatabase;
import de.unijena.bioinf.spectraldb.SpectralLibrary;
import de.unijena.bioinf.spectraldb.entities.MergedReferenceSpectrum;
import de.unijena.bioinf.webapi.WebAPI;
import it.unimi.dsi.fastutil.Pair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * The merged reference spectra of the libraries, by ion mode: both (the analogue search before it was split by
 * polarity), or one of them in one pass.
 */
class AllMergedSpectraTest {
    private CustomDataSources.Source library;
    private MergedReferenceSpectrum protonated, deprotonated;
    private WebWithCustomDatabase chemDB;

    private static MergedReferenceSpectrum spectrum(String ionType) {
        MergedReferenceSpectrum spectrum = mock(MergedReferenceSpectrum.class);
        when(spectrum.getPrecursorIonType()).thenReturn(PrecursorIonType.fromString(ionType));
        return spectrum;
    }

    @BeforeEach
    void setUp() throws Exception {
        library = mock(CustomDataSources.CustomSource.class);
        when(library.isCustomSource()).thenReturn(true);
        when(library.noCustomSource()).thenReturn(false);
        when(library.name()).thenReturn("library");
        protonated = spectrum("[M+H]+");
        deprotonated = spectrum("[M-H]-");

        SpectralLibrary spectralLibrary = mock(SpectralLibrary.class);
        doAnswer(invocation -> {
            Consumer<MergedReferenceSpectrum> consumer = invocation.getArgument(0);
            consumer.accept(protonated);
            consumer.accept(deprotonated);
            return null;
        }).when(spectralLibrary).forEachMergedSpectrum(any());
        CustomDatabase database = mock(CustomDatabase.class);
        when(database.toSpectralLibrary()).thenReturn(Optional.of(spectralLibrary));

        // the custom databases are resolved statically; the library is stubbed on the instance instead
        chemDB = spy(new WebWithCustomDatabase(mock(WebAPI.class), null, null, null));
        doReturn(database).when(chemDB).asCustomDB(library);
    }

    @Test
    void bothIonModesAsBefore() {
        Pair<Map<CustomDataSources.Source, List<MergedReferenceSpectrum>>, Map<CustomDataSources.Source, List<MergedReferenceSpectrum>>> spectra =
                chemDB.getAllMergedSpectra(List.of(library));
        assertEquals(List.of(protonated), spectra.left().get(library));
        assertEquals(List.of(deprotonated), spectra.right().get(library));
    }

    @Test
    void oneIonModeOnly() {
        assertEquals(List.of(protonated), chemDB.getAllMergedSpectraByPolarity(List.of(library), true).get(library));
        assertEquals(List.of(deprotonated), chemDB.getAllMergedSpectraByPolarity(List.of(library), false).get(library));

        Pair<Map<CustomDataSources.Source, List<MergedReferenceSpectrum>>, Map<CustomDataSources.Source, List<MergedReferenceSpectrum>>> positiveOnly =
                chemDB.getAllMergedSpectra(List.of(library), true);
        assertTrue(positiveOnly.right().isEmpty(), "the ion mode not asked for is not collected");
    }
}
