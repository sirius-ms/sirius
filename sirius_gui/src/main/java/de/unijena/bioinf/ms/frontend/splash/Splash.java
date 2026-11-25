package de.unijena.bioinf.ms.frontend.splash;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.ui.FlatProgressBarUI;
import com.formdev.flatlaf.util.UIScale;
import de.unijena.bioinf.jjobs.JobProgressEvent;
import de.unijena.bioinf.jjobs.JobProgressEventListener;
import de.unijena.bioinf.jjobs.ProgressJJob;
import de.unijena.bioinf.ms.gui.configs.Colors;
import de.unijena.bioinf.ms.gui.mainframe.MainFrame;

import javax.swing.*;
import java.awt.*;

/**
 * The splash screen at startup. In our look and feel (FlatLaf, set up by GuiUtils.initUI() before): it used to switch
 * the whole application to Nimbus when its class loaded, for the progress bar's painter, which cost a look and feel
 * setup of its own plus another one for FlatLaf afterwards.
 */
public class Splash extends JWindow implements JobProgressEventListener {

    private int min = 0, max = 1;
    private final JProgressBar progressBar;
    protected ProgressJJob<?> source;

    public Splash(boolean indeterminate, boolean fake) {
        progressBar = new JProgressBar(min, max);
        // a flat bar in the splash color on the splash's dark blue, white text (FlatLaf would draw a light track)
        progressBar.setForeground(Colors.SplashScreen.PROGRESS_BAR);
        progressBar.setBackground(Colors.SplashScreen.PROGRESS_TRACK);
        progressBar.putClientProperty(FlatClientProperties.STYLE, "arc: 0");
        // the text white on bar and track: FlatLaf takes these colors from the global defaults only
        progressBar.setUI(new FlatProgressBarUI() {
            @Override
            protected Color getSelectionForeground() {
                return Color.WHITE;
            }

            @Override
            protected Color getSelectionBackground() {
                return Color.WHITE;
            }
        });
        progressBar.setStringPainted(true);
        // a footer, not a thin bar: room for the message (BorderLayout.SOUTH keeps the height, stretches the width)
        progressBar.setPreferredSize(new Dimension(0, UIScale.scale(24)));
        progressBar.setString("Starting SIRIUS...");
        progressBar.setIndeterminate(indeterminate);

        JPanel contentPane = new JPanel();
        this.setContentPane(contentPane);
        contentPane.setLayout(new BorderLayout());
        ImageIcon icon = new ImageIcon(MainFrame.class.getResource("/icons/sirius_splash_scribble.gif"));
        // fake screener is used to init GUI AWT framwork so that JCEF has a canvas to connect to
        if (fake)
            this.setSize(1, 1);
        else
            this.setSize(icon.getIconWidth(), icon.getIconHeight());
        contentPane.add(new JLabel(icon, JLabel.CENTER), BorderLayout.CENTER);
        contentPane.add(progressBar, BorderLayout.SOUTH);

        this.setBackground(Colors.SplashScreen.BACKGROUND);
        this.setLocationRelativeTo(null);
        this.setVisible(true);
    }

    /**
     * Shows a notice in a footer of its own, below the splash: a headline and a line of detail, both larger than the
     * status text in the bar, which a user would overlook. The progress bar runs along the footer's bottom edge.
     */
    public void showNotice(String headline, String detail) {
        int padding = UIScale.scale(12);
        JPanel text = new JPanel(new GridLayout(0, 1, 0, UIScale.scale(4)));
        text.setOpaque(false);
        text.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));
        text.add(noticeLabel(headline, Font.BOLD, 2.2f));
        text.add(noticeLabel(detail, Font.PLAIN, 1.35f));

        progressBar.setStringPainted(false);
        progressBar.setPreferredSize(new Dimension(0, UIScale.scale(6)));

        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(Colors.SplashScreen.PROGRESS_TRACK);
        footer.add(text, BorderLayout.CENTER);
        footer.add(progressBar, BorderLayout.SOUTH);

        Container contentPane = getContentPane();
        int barHeight = progressBar.getHeight();
        contentPane.remove(progressBar);
        contentPane.add(footer, BorderLayout.SOUTH);
        // the footer adds to the splash, it does not cover the image
        setSize(getWidth(), getHeight() - barHeight + footer.getPreferredSize().height);
        setLocationRelativeTo(null);
        contentPane.revalidate();
        contentPane.repaint();
    }

    private static JLabel noticeLabel(String text, int style, float relativeSize) {
        JLabel label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(label.getFont().deriveFont(style, label.getFont().getSize2D() * relativeSize));
        label.setForeground(Color.WHITE);
        return label;
    }

    @Override
    public void progressChanged(JobProgressEvent progressEvent) {
        if (progressEvent.getSource() != source) {
            source = (ProgressJJob<?>) progressEvent.getSource();
            progressBar.setMaximum(progressBar.getMaximum() + (int) progressEvent.getMaxValue());
            progressBar.setMinimum(progressBar.getMinimum() + (int) progressEvent.getMinValue());
        } else {
            progressBar.setMaximum(progressBar.getMaximum() + ((int) progressEvent.getMaxValue() - max));
            progressBar.setMinimum(progressBar.getMinimum() + ((int) progressEvent.getMinValue() - min));
        }

        max = (int) progressEvent.getMaxValue();
        min = (int) progressEvent.getMinValue();

        if (progressEvent.isDetermined()) {
            progressBar.setIndeterminate(false);
            progressBar.setValue(progressBar.getValue() + (int) progressEvent.getProgress());
        } else {
            progressBar.setIndeterminate(true);
        }

        if (progressEvent.hasMessage())
            progressBar.setString(progressEvent.getMessage());

    }
}