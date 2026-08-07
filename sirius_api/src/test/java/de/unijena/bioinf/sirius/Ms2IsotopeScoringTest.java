package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.Fragment;
import de.unijena.bioinf.ChemistryBase.ms.ft.FragmentAnnotation;
import de.unijena.bioinf.ChemistryBase.ms.ft.Ms2IsotopePattern;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.IsotopeMs2Settings;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * MS/MS isotope scoring on a measurement that can actually support it.
 *
 * <p>{@code SiriusTest.testIsotopesInMs2} cannot: its precursor carries no isotope pattern, so the fold has
 * nothing to constrain it and falls back to the fragment's own theoretical pattern - a branch whose predictions
 * run about 9% high, measured. Nothing there scores positive, and correctly so. It is a good NEGATIVE fixture and
 * a bad positive one.
 *
 * <p>This one is the opposite: a real measurement whose precursor sits at the base peak with its +1 peak at 25.9%
 * of it, so the isolation window plainly transmitted isotopes and the fold is constrained by what it actually
 * delivered. Several fragments then carry patterns, all scoring positive.
 */
public class Ms2IsotopeScoringTest {

    private final Sirius sirius = new Sirius();

    /** enveda_164446_06, C20H31N3O2 [M+H]+, the 20 eV and 40 eV scans. */
    private static MutableMs2Experiment measurement() {
        final MutableMs2Spectrum scan1 = new MutableMs2Spectrum(new SimpleSpectrum(
                new double[]{65.0411,67.0508,67.0542,68.0573,69.0697,70.0722,77.0388,79.0540,79.0576,80.0566,81.0673,81.0702,82.0718,91.0540,91.0577,93.0699,94.0705,94.0743,107.0852,107.0889,108.0841,108.0871,108.0892,114.0549,114.0671,115.0571,127.0440,127.0962,134.1025,134.9541,135.0022,135.0102,135.0171,135.0217,135.0274,135.0400,135.0744,135.0790,135.1017,135.1042,135.1172,135.1309,135.4594,136.0088,136.0155,136.0318,136.0421,136.0663,136.0686,136.0847,136.0996,136.1139,136.1208,136.1273,137.0803,137.1022,137.1231,138.1271,143.0853,150.1274,156.0945,166.1593,171.1201,171.1278,181.0977,181.1148,182.0978,182.1028,186.0753,194.1294,210.1283,211.1573,212.0164,212.0207,212.1255,212.1398,212.1564,212.1614,213.0484,213.1060,213.1146,213.1290,213.1426,213.1577,213.1665,214.1263,214.1335,214.1449,214.1595,215.1476,215.1592,218.1518,248.1658,249.1631,249.1694,279.1147,279.1193,325.2242,345.1714,346.1264,346.1374,346.1962,346.2035,346.2288,346.2328,346.2495,346.2709,346.2750,346.7944,347.0957,347.1434,347.1526,347.1820,347.2322,347.2408,347.2531,347.2684,347.2736,348.1399,348.1472,348.1546,348.1987,348.2411,348.2552,348.2723},
                new double[]{158.00,91.00,4860.00,60.00,159.00,54.00,653.00,3432.00,100.00,69.00,41.00,836.00,52.00,795.00,179.00,8045.00,67.00,264.00,6571.00,201.00,200.00,331.00,63.00,13893.00,73.00,484.00,27.00,52.00,76.00,131.00,74.00,238.00,119.00,108.00,89.00,142.00,140.00,87.00,178.00,33.00,573426.00,5024.00,369.00,126.00,421.00,99.00,161.00,124.00,25.00,29.00,35.00,544.00,72324.00,130.00,100.00,90.00,4086.00,67.00,44.00,341.00,160.00,7577.00,63.00,74.00,8193.00,192.00,233.00,661.00,21.00,440.00,85.00,110.00,118.00,70.00,27.00,482716.00,2000.00,429.00,34.00,279.00,30.00,218.00,63652.00,1038.00,100.00,28.00,396.00,8073.00,27.00,156.00,58.00,47.00,3593.00,108.00,57.00,290.00,97.00,95.00,49.00,37.00,99.00,23.00,88.00,1840.00,107.00,733883.00,908.00,262.00,1654.00,99.00,569.00,32.00,70.00,3932.00,983.00,189929.00,82.00,399.00,59.00,32.00,51.00,29.00,492.00,26008.00,412.00}
        ), 346.2489, new CollisionEnergy(20, 20), 2);

        final MutableMs2Spectrum scan2 = new MutableMs2Spectrum(new SimpleSpectrum(
                new double[]{65.0356,65.0385,66.0399,66.0427,67.0508,67.0540,67.0572,67.0621,68.0484,68.0580,69.0696,70.0735,77.0381,77.0419,77.0479,78.0379,78.0422,79.0322,79.0427,79.0538,79.0611,79.0646,80.0568,80.0609,80.9990,81.0696,81.0806,82.0725,86.0596,87.0601,87.0628,87.0657,91.0540,91.0605,91.0633,92.0575,93.0700,93.0804,93.0823,94.0370,94.0732,94.0781,95.0590,95.0610,95.0725,95.0783,99.0905,99.0924,105.0640,105.0695,106.0720,107.0318,107.0858,108.0338,108.0882,108.0943,109.0920,111.0565,112.0406,114.0554,114.0655,115.0587,115.0634,115.0940,116.0576,116.0608,116.0629,119.0837,119.0875,119.0896,125.0338,131.0877,133.1013,134.1009,134.1066,134.9965,135.0114,135.0583,135.0675,135.0723,135.0824,135.0927,135.1019,135.1173,135.1311,135.4587,135.9605,136.0180,136.0249,136.0283,136.0387,136.0467,136.0525,136.0617,136.0801,136.0835,136.1008,136.1112,136.1135,136.1205,136.1284,136.1342,136.4219,136.9510,137.0330,137.0930,137.1069,137.1236,137.1323,138.0671,143.1196,150.1274,153.0934,153.1031,154.0868,154.1044,156.0772,156.0809,159.1160,162.0397,164.0155,164.0200,166.1547,166.1590,166.1649,173.1057,181.0967,181.1045,181.1161,182.0901,182.0954,182.0994,182.1034,194.1231,194.1295,194.1352,195.1421,195.1477,212.1255,212.1401,212.1585,213.1319,213.1427,213.1521,213.1550,213.1586,214.0830,214.1465,214.1552,223.0842,245.0959,248.1618,248.1670,249.1631,279.0946,327.1724,330.3385,346.2310,346.2439,346.2475,346.2569,347.2482,347.2684},
                new double[]{69.00,4052.00,325.00,223.00,56.00,50457.00,825.00,421.00,146.00,3278.00,7037.00,550.00,21531.00,81.00,129.00,498.00,2194.00,39.00,337.00,65265.00,112.00,166.00,4416.00,267.00,33.00,23913.00,46.00,373.00,6901.00,214.00,776.00,58.00,16600.00,117.00,54.00,892.00,130168.00,118.00,132.00,34.00,9990.00,133.00,48.00,54.00,255.00,440.00,47.00,57.00,469.00,1671.00,579.00,109.00,103553.00,126.00,8475.00,214.00,250.00,73.00,215.00,81709.00,338.00,5653.00,344.00,166.00,491.00,179.00,80.00,550.00,275.00,56.00,71.00,23.00,4960.00,51.00,120.00,25.00,53.00,76.00,76.00,310.00,314.00,94.00,345.00,825284.00,16382.00,2252.00,117.00,64.00,147.00,66.00,69.00,39.00,118.00,34.00,69.00,25.00,60.00,95.00,112.00,94886.00,39.00,116.00,29.00,68.00,69.00,127.00,29.00,6471.00,199.00,412.00,54.00,65.00,99.00,446.00,275.00,101.00,128.00,262.00,95.00,71.00,409.00,86.00,403.00,3537.00,58.00,42.00,5564.00,496.00,157.00,232.00,81.00,267.00,869.00,400.00,2170.00,349.00,103.00,143.00,395.00,48650.00,83.00,127.00,6504.00,255.00,146.00,196.00,35.00,225.00,122.00,127.00,121.00,175.00,173.00,58.00,27.00,60.00,23.00,41.00,187.00,42.00,436.00,123.00,107.00}
        ), 346.2489, new CollisionEnergy(40, 40), 2);

        final MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.getPrecursorIonType("[M+H]+"));
        experiment.setIonMass(346.2489);
        experiment.setMs2Spectra(new ArrayList<>(Arrays.asList(scan1, scan2)));
        return experiment;
    }

    private static int fragmentsCarryingAPattern(IdentificationResult result) {
        FragmentAnnotation<Ms2IsotopePattern> iso =
                result.getTree().getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        assertNotNull("the tree must carry the isotope annotation at all", iso);
        int carrying = 0;
        for (Fragment f : result.getTree()) {
            Ms2IsotopePattern pattern = iso.get(f);
            if (pattern != null && pattern.getPeaks().length > 1) {
                assertTrue("an annotated pattern must have earned a positive score, " + f.getFormula()
                        + " scored " + pattern.getScore(), pattern.getScore() > 0);
                ++carrying;
            }
        }
        return carrying;
    }

    @Test
    public void fragmentsGetIsotopePatternsWhenTheWindowTransmittedThem() {
        MutableMs2Experiment experiment = measurement();
        experiment.setAnnotation(IsotopeMs2Settings.class,
                new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.SCORE));
        IdentificationResult result =
                sirius.compute(experiment, MolecularFormula.parseOrThrow("C20H31N3O2"));
        assertTrue("several fragments should carry a multi-peak isotope pattern",
                fragmentsCarryingAPattern(result) > 1);
    }

    @Test
    public void ignoreAnnotatesNothing() {
        MutableMs2Experiment experiment = measurement();
        experiment.setAnnotation(IsotopeMs2Settings.class,
                new IsotopeMs2Settings(IsotopeMs2Settings.Strategy.IGNORE));
        IdentificationResult result =
                sirius.compute(experiment, MolecularFormula.parseOrThrow("C20H31N3O2"));
        FragmentAnnotation<Ms2IsotopePattern> iso =
                result.getTree().getFragmentAnnotationOrNull(Ms2IsotopePattern.class);
        int carrying = 0;
        if (iso != null)
            for (Fragment f : result.getTree())
                if (iso.get(f) != null && iso.get(f).getPeaks().length > 1) ++carrying;
        assertEquals("IGNORE must not annotate anything", 0, carrying);
    }
}
