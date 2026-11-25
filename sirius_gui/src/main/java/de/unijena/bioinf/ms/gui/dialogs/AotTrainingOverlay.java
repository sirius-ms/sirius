/*
 *  This file is part of the SIRIUS Software for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman, Fleming Kretschmer, Marvin Meusel and Sebastian Böcker,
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

package de.unijena.bioinf.ms.gui.dialogs;

import de.unijena.bioinf.ms.frontend.splash.Splash;
import de.unijena.bioinf.ms.gui.utils.GuiUtils;

import javax.swing.*;
import java.awt.event.KeyAdapter;
import java.awt.event.MouseAdapter;

/**
 * The notice of the AOT training run of the Windows installer ({@code aot-train}, a one-time step after the
 * installation, about two minutes). The run renders the real GUI so that the Project Leyden AOT cache covers the
 * actual startup path; the user must not mistake it for SIRIUS starting, nor interact with it. This:
 * <ol>
 *   <li>shows the splash, always on top, from the start of the run ({@link #showNotice()}); the text in its footer
 *       states that this is a one-time installation step that closes by itself, and</li>
 *   <li>blocks every GUI window the run opens ({@link #cover(JFrame)}): a transparent, event-swallowing glass pane
 *       keeps the window visible but not interactive, and the notice stays in front of it.</li>
 * </ol>
 * Everything goes away when the training run exits, so no explicit teardown is required. Call on the EDT.
 */
public final class AotTrainingOverlay {

    /** Set by the launcher (SiriusMiddlewareApplication) for an {@code aot-train} run. */
    public static final String TRAINING_PROPERTY = "de.unijena.bioinf.sirius.aot.training";

    private static JWindow notice;

    /**
     * Whether this is the installer's AOT training run: nothing in it may ask the user for anything.
     */
    public static boolean isTrainingRun() {
        return Boolean.getBoolean(TRAINING_PROPERTY);
    }

    private AotTrainingOverlay() {
    }

    /**
     * The notice window plus the blocking of the given window: for a GUI window the training run opens.
     */
    public static void show(JFrame frame) {
        showNotice();
        cover(frame);
    }

    /**
     * Shows the notice window, once: from the start of the training run, before any GUI window exists.
     */
    public static synchronized void showNotice() {
        if (notice != null) {
            notice.toFront();
            return;
        }
        // our look and feel, in case nothing set it up before (the launcher does)
        GuiUtils.initUI();
        // the normal splash (frameless, animated logo), with the notice in a large footer below it
        Splash splash = new Splash(true, false);
        splash.showNotice("Finalizing SIRIUS installation",
                "Optimizing startup for your system. This one-time step takes about two minutes and closes by itself.");
        splash.setAlwaysOnTop(true);
        splash.toFront();
        notice = splash;
    }

    /**
     * Blocks interaction with a GUI window of the training run and keeps the notice in front of it.
     */
    public static void cover(JFrame frame) {
        blockInteraction(frame);
        if (notice != null)
            notice.toFront();
    }

    private static void blockInteraction(JFrame frame) {
        // A visible glass pane with empty listeners swallows mouse and keyboard events targeted at
        // the window beneath it, so the rendered UI remains visible but non-interactive.
        JComponent blocker = new JPanel();
        blocker.setOpaque(false);
        MouseAdapter swallow = new MouseAdapter() {
        };
        blocker.addMouseListener(swallow);
        blocker.addMouseMotionListener(swallow);
        blocker.addMouseWheelListener(e -> {
        });
        blocker.addKeyListener(new KeyAdapter() {
        });
        blocker.setFocusable(true);
        frame.setGlassPane(blocker);
        blocker.setVisible(true);

        // Keep keyboard focus away from the training window (it belongs to the notice, if anywhere).
        frame.setFocusableWindowState(false);
    }
}
