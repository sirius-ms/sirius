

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

package de.unijena.bioinf.IsotopePatternAnalysis.scoring;

import de.unijena.bioinf.ChemistryBase.algorithm.ParameterHelper;
import de.unijena.bioinf.ChemistryBase.data.DataDocument;
import de.unijena.bioinf.ChemistryBase.ms.*;
import de.unijena.bioinf.ChemistryBase.ms.utils.Spectrums;
import de.unijena.bioinf.IsotopePatternAnalysis.IsotopicIntensitySettings;

/**
 * Models isotope intensity deviations as normal distributions of absolute and relative errors
 * Takes two parameters: sigmaA for absolute deviations and sigmaR for relative deviations
 *
 * <h3>What the two sigmas actually control</h3>
 * With {@link #LOGODDS} on, the density prefactor {@code 1/(2*pi*m*sigmaR*sigmaA)} is identical in the term and in
 * its reference, so the whole per-peak score collapses to
 * <pre>  score = (sigmaRef^2 - delta^2) / (2 * (sigmaA^2 + m^2 * sigmaR^2)),  sigmaRef = 2*m*sigmaR + 2*sigmaA</pre>
 * Writing {@code a = sigmaA} and {@code b = m*sigmaR}, a PERFECT match scores {@code 2*(a+b)^2/(a^2+b^2)}, which
 * lies in [2, 4] for every possible pair of sigmas. So the sigmas cannot make the bonus for a well-matched peak
 * smaller - they only set the ACCEPTANCE WINDOW, since the score turns negative exactly when
 * {@code |delta| > sigmaRef}. ENLARGING sigmaA therefore admits MORE badly-matched peaks, not fewer.
 */
public class NormalDistributedIntensityScorer implements IsotopePatternScorer{

    public boolean LOGODDS = true;
   private static final double SQRT2PI = Math.sqrt(2 * Math.PI);

    /**
     * When NaN as per default, uses the settings from the Ms2Experiment. Otherwise, use these sigmas. This is necessary
     * as we need different parameters for isotopes in MS/MS than for isotopes in MS1, but only the latter can be
     * set in Ms2Experiment.
     */
    private final double sigmaAOverride, sigmaROverride;

    /**
     * When set, the score is the bare quadratic {@code -delta^2/(2*sigma^2)}: zero for a perfect match and negative
     * for a deviation, with no bonus of any kind. Off by default, so MS1 is untouched.
     *
     * <p>This exists because raising the sigmas cannot make the ordinary form harmless. The log-odds tends to
     * {@code k^2/2} with {@code k = sigma_ref/sigma} in [2, 2*sqrt2] as sigma grows, so a wide sigma stops the term
     * DISCRIMINATING but never stops it REWARDING - it degenerates into a flat +2..+4 per matched peak, which
     * favours whichever candidate formula folds the most peaks. Measured on 3,989 compounds: top-1 formula accuracy
     * lost 6.4 points at sigma (0.003, 0.35), 5.8 at (0.02, 0.08) and 3.1 at (0.05, 0.20), then stopped improving
     * (3.3 at (0.10, 0.45)) - the plateau IS that constant.
     *
     * <p>Subtracting it leaves the plain log-likelihood of the assumed intensity distribution, shifted so that its
     * maximum is zero: an intensity nothing like the predicted one is scored down, and one that merely agrees
     * contributes nothing. Nothing needs to supply a positive counterpart here, because the mass term already
     * does.
     */
    private boolean penaltyOnly = false;

    public NormalDistributedIntensityScorer() {
        this(Double.NaN, Double.NaN);
    }

    public boolean isPenaltyOnly() {
        return penaltyOnly;
    }

    /** @see #penaltyOnly */
    public NormalDistributedIntensityScorer setPenaltyOnly(boolean penaltyOnly) {
        this.penaltyOnly = penaltyOnly;
        return this;
    }

    /**
     * A scorer with its own intensity sigmas, overriding {@link IsotopicIntensitySettings}.
     *
     * @param sigmaAOverride absolute error on an isotope peak's intensity relative to the monoisotopic one
     * @param sigmaROverride error proportional to that ratio
     */
    public NormalDistributedIntensityScorer(double sigmaAOverride, double sigmaROverride) {
        this.sigmaAOverride = sigmaAOverride;
        this.sigmaROverride = sigmaROverride;
    }

    @Override
    public void score(double[] scores, Spectrum<Peak> measuredSpectrum, Spectrum<Peak> theoreticalSpectrum, Normalization usedNormalization, Ms2Experiment experiment) {
        final IsotopicIntensitySettings settings = experiment.getAnnotationOrDefault(IsotopicIntensitySettings.class);
        final double sigmaA = Double.isFinite(sigmaAOverride) ? sigmaAOverride : settings.absoluteIntensityError;
        final double sigmaR = Double.isFinite(sigmaROverride) ? sigmaROverride : settings.relativeIntensityError;

        if (usedNormalization.getBase() != 1 || usedNormalization.getMode() != NormalizationMode.MAX) {
            measuredSpectrum = Spectrums.getNormalizedSpectrum(measuredSpectrum, Normalization.Max(1));
            theoreticalSpectrum = Spectrums.getNormalizedSpectrum(theoreticalSpectrum, Normalization.Max(1));
        }

        double score = 0d;
        for (int i = 1; i < Math.min(measuredSpectrum.size(), theoreticalSpectrum.size()); ++i) {
            final double measuredIntensity = measuredSpectrum.getIntensityAt(i);
            final double theoreticalIntensity = theoreticalSpectrum.getIntensityAt(i);
            final double delta = measuredIntensity-theoreticalIntensity;

            if (penaltyOnly) {
                score -= (delta*delta)/(2*(sigmaA*sigmaA + measuredIntensity*measuredIntensity*sigmaR*sigmaR));
                scores[i] += score;
                continue;
            }

            final double peakPropbability = Math.exp(-(delta*delta)/(2*(sigmaA*sigmaA + measuredIntensity*measuredIntensity*sigmaR*sigmaR)))/(2*Math.PI*measuredIntensity*sigmaR*sigmaA);

            score += Math.log(peakPropbability);

            if (LOGODDS) {
                final double sigma = measuredIntensity*2*sigmaR + 2*sigmaA;
                score -= Math.log(Math.exp(-(sigma*sigma)/(2*(sigmaA*sigmaA + measuredIntensity*measuredIntensity*sigmaR*sigmaR)))/(2*Math.PI*measuredIntensity*sigmaR*sigmaA));
            }

            scores[i] += score;
        }
    }

    @Override
    public <G, D, L> void importParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {
    }

    @Override
    public <G, D, L> void exportParameters(ParameterHelper helper, DataDocument<G, D, L> document, D dictionary) {
    }
}
