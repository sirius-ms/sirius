package de.unijena.bioinf.ms.gui.fingerid.custom_db;

import de.unijena.bioinf.ChemistryBase.utils.FileUtils;
import de.unijena.bioinf.babelms.MsExperimentParser;
import de.unijena.bioinf.ms.frontend.core.SiriusProperties;
import de.unijena.bioinf.ms.frontend.io.FileChooserPanel;
import de.unijena.bioinf.ms.frontend.subtools.custom_db.ImportDBOptions;
import de.unijena.bioinf.ms.gui.compute.SubToolConfigPanel;
import de.unijena.bioinf.ms.gui.compute.jjobs.Jobs;
import de.unijena.bioinf.ms.gui.configs.Buttons;
import de.unijena.bioinf.ms.gui.dialogs.InfoDialog;
import de.unijena.bioinf.ms.gui.dialogs.input.DragAndDrop;
import de.unijena.bioinf.ms.gui.net.ConnectionChecks;
import de.unijena.bioinf.ms.gui.net.ConnectionMonitor;
import de.unijena.bioinf.ms.gui.utils.*;
import de.unijena.bioinf.ms.gui.utils.toggleswitch.toggle.JToggleSwitch;
import de.unijena.bioinf.ms.properties.PropertyManager;
import io.sirius.ms.sdk.model.ConnectionCheck;
import io.sirius.ms.sdk.model.SearchableDatabase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.filechooser.FileFilter;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static de.unijena.bioinf.chemdb.custom.CustomDatabases.CUSTOM_DB_SUFFIX;
import static de.unijena.bioinf.ms.gui.net.ConnectionChecks.isConnected;
import static de.unijena.bioinf.ms.gui.net.ConnectionChecks.isLoggedIn;


public class DatabaseImportConfigPanel extends SubToolConfigPanel<ImportDBOptions> {

    private PlaceholderTextField dbDisplayNameField;
    private PlaceholderTextField dbFileNameField;
    private FileChooserPanel dbLocationField;
    private DefaultListModel<File> fileListModel;


    private final FileFilter supportedStructureFiles = new FileNameExtensionFilter("Structure files (tab-separated .tsv/.csv, .sdf)", "tsv", "csv", "sdf");

    private final FileFilter supportedSpectraFiles = new FileFilter() {
        @Override
        public boolean accept(File f) {
            String filename = f.getName().toLowerCase();
            if (filename.endsWith(".mzml") || filename.endsWith(".mzxml"))
                return false;
            return MsExperimentParser.isSupportedFileName(filename);
        }

        @Override
        public String getDescription() {
            return "Spectra files (" + MsExperimentParser.DESCRIPTION.replace(".mzml, ", "").replace(".mzxml, ", "") + ")";
        }
    };

    private final FileFilter supportedFiles = new FileFilter() {
        @Override
        public boolean accept(File f) {
            return supportedStructureFiles.accept(f) || supportedSpectraFiles.accept(f);
        }

        @Override
        public String getDescription() {
            return "Structure and spectra files (e.g. .tsv, .sdf, .msp, .json, .mgf, mat, .ms)";
        }
    };


    public JButton importButton;

    private boolean validDbDisplayName = true; // optional: empty is valid
    private boolean validDbName;
    private boolean validDbDirectory;

    private boolean loggedIn = false;

    private final MessageBanner connectionErrorBanner = new MessageBanner(false);

    private final CustomDbContext context;

    private final boolean existingDb;

    /**
     * Window used as parent for popups of this panel.
     */
    private final Window owner;

    private final PropertyChangeListener connectionListener;
    private JToggleSwitch biotransformerSwitch;
    private BiotransformerConfigPanel biotransformerConfigPanel;

    public DatabaseImportConfigPanel(@NotNull CustomDbContext context, @NotNull Window owner, @Nullable SearchableDatabase db) {
        super(ImportDBOptions.class);
        this.context = context;
        this.owner = owner;
        this.existingDb = db != null;
        setLayout(new BorderLayout());

        add(createParametersPanel(db), BorderLayout.NORTH);
        add(createCompoundsBox(), BorderLayout.CENTER);
        add(createImportButton(), BorderLayout.SOUTH);

        connectionListener = evt -> {
            ConnectionCheck check = ((ConnectionMonitor.ConnectionEvent) evt).getConnectionCheck();
            setLoggedIn(check);
        };

        context.connectionMonitor().addConnectionListener(connectionListener);
        Jobs.runInBackground(() -> setLoggedIn(context.connectionMonitor().checkConnection()));
    }

    public void destroy(){
        if (connectionListener != null)
            context.connectionMonitor().removePropertyChangeListener(connectionListener);
    }

    private synchronized void setLoggedIn(ConnectionCheck check) {
        loggedIn = isConnected(check) && isLoggedIn(check);

        if (connectionErrorBanner != null)
            connectionErrorBanner.setVisible(false);

        if (ConnectionChecks.isInternet(check) && !ConnectionChecks.isLoggedIn(check)) {
            connectionErrorBanner.update("Not logged in! Please login with a verified user account to import compounds.",
                    MessageBanner.BannerType.WARNING, true);
        } else if (!ConnectionChecks.isInternet(check)) {
            connectionErrorBanner.update("No Connection! Webservice connection is needed to download fingerprints during import.",
                    MessageBanner.BannerType.ERROR, true);
        }

        refreshImportButton();
    }


    private boolean checkName(String name) {
        final String n = !name.endsWith(CUSTOM_DB_SUFFIX) ? (name + CUSTOM_DB_SUFFIX) : name;
        return context.client().databases().getDatabaseWithResponseSpec(n, false)
                .bodyToMono(SearchableDatabase.class).onErrorComplete().blockOptional().isPresent();
    }

    private JPanel createParametersPanel(@Nullable SearchableDatabase db) {
        final JPanel withErrorMessageWrapper = new JPanel(new BorderLayout());
        withErrorMessageWrapper.add(connectionErrorBanner, BorderLayout.NORTH);

        final TwoColumnPanel smalls = new TwoColumnPanel();
        withErrorMessageWrapper.add(smalls, BorderLayout.CENTER);

        dbDisplayNameField = new PlaceholderTextField("");
        smalls.addNamed("Name", dbDisplayNameField, GuiUtils.formatToolTip("Displayable name of the custom database. " +
                "This is the preferred name to be shown in the GUI. Maximum length: 15 characters. " +
                "If not given, the filename will be used."));
        dbFileNameField = new PlaceholderTextField("");
        smalls.addNamed("Filename", dbFileNameField, GuiUtils.formatToolTip("Filename and unique identifier of the new custom database, should end in " + CUSTOM_DB_SUFFIX));

        Path dbFilePath = db != null && db.getLocation() != null ? Path.of(db.getLocation()) : null;
        String dbDirectory = dbFilePath != null ? dbFilePath.getParent().toString() : PropertyManager.getProperty(SiriusProperties.DEFAULT_SAVE_CUSTOM_DB_PATH, null, "");

        dbLocationField = new FileChooserPanel(dbDirectory, JFileChooser.DIRECTORIES_ONLY);
        smalls.addNamed("Location", dbLocationField, "The directory where the custom database file will be stored.");
        validDbDirectory = !dbDirectory.isBlank();

        if (db != null) {
            dbDisplayNameField.setText(db.getDisplayName());
            dbDisplayNameField.setEnabled(false);
            dbFileNameField.setText(dbFilePath != null ? dbFilePath.getFileName().toString() : null);
            dbFileNameField.setEnabled(false);
            dbLocationField.setEnabled(false);
            validDbName = true;
            validDbDisplayName = true;
        } else {
            dbDisplayNameField.setPlaceholder("My Database");
            dbFileNameField.setPlaceholder("my_database" + CUSTOM_DB_SUFFIX);
        }

        dbDisplayNameField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                String name = dbDisplayNameField.getText();

                if (dbFileNameField.getText() == null || dbFileNameField.getText().isBlank()) {
                    if (!name.isBlank()) {
                        name = FileUtils.sanitizeFilename(name).toLowerCase();
                        if (!name.endsWith(CUSTOM_DB_SUFFIX))
                            name = name + CUSTOM_DB_SUFFIX;
                        dbFileNameField.setText(name);
                    }
                }
            }
        });

        dbFileNameField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                String name = dbFileNameField.getText();

                if (name.isBlank()) {
                    String displayName = dbDisplayNameField.getText();
                    if (!displayName.isBlank()) {
                        name = FileUtils.sanitizeFilename(displayName).toLowerCase();
                        if (!name.endsWith(CUSTOM_DB_SUFFIX))
                            name = name + CUSTOM_DB_SUFFIX;
                        dbFileNameField.setText(name);
                    }
                } else if (!name.endsWith(CUSTOM_DB_SUFFIX)) {
                    dbFileNameField.setText(name + CUSTOM_DB_SUFFIX);
                }
            }
        });

        dbDisplayNameField.setInputVerifier(new ErrorReportingDocumentListener(dbDisplayNameField) {
            @Override
            public String getErrorMessage(JComponent input) {
                String name = ((JTextField) input).getText();
                String error = null;
                if (name != null) {
                    if (name.length() > 15) {
                        error = "DB Display name must have not more than 15 characters.";
                    } else if (!name.isEmpty() && name.isBlank()) {
                        error = "DB Display name must not contain only white spaces.";
                    }
                }
                if (validDbDisplayName != (error == null)) {
                    validDbDisplayName = error == null;
                    refreshImportButton();
                }
                return error;
            }
        });

        dbFileNameField.setInputVerifier(new ErrorReportingDocumentListener(dbFileNameField) {
            @Override
            public String getErrorMessage(JComponent input) {
                String name = ((JTextField) input).getText();
                String error = null;
                if (name == null || name.isBlank()) {
                    error = "DB name missing";
                } else if (!name.endsWith(CUSTOM_DB_SUFFIX)) {
                    error = "DB filename should end with " + CUSTOM_DB_SUFFIX;
                } else if (!name.equals(FileUtils.sanitizeFilename(name.replace(CUSTOM_DB_SUFFIX, "")) + CUSTOM_DB_SUFFIX)) {
                    error = "DB filename should not contain special characters";
                } else if (checkName(name)) {
                    error = "This name is already in use";
                }
                if (validDbName != (error == null)) {
                    validDbName = error == null;
                    refreshImportButton();
                }
                return error;
            }
        });

        dbLocationField.field.setInputVerifier(new ErrorReportingDocumentListener(dbLocationField.field) {
            @Override
            public String getErrorMessage(JComponent input) {
                String text = ((JTextField) input).getText();
                String error = null;
                if (text == null || text.isBlank()) {
                    error = "DB location not set";
                } else if (!new File(text).isDirectory()) {
                    error = "DB location is not a valid directory";
                }
                if (validDbDirectory != (error == null)) {
                    validDbDirectory = error == null;
                    refreshImportButton();
                }
                return error;
            }
        });

        final String buf = "buffer";
        JSpinner bufferSize = makeGenericOptionSpinner(buf,
                getOptionDefaultByName(buf).map(Integer::parseInt).orElse(1),
                1, Integer.MAX_VALUE, 1,
                (v) -> String.valueOf(v.getNumber().intValue()));
        smalls.addNamed("Buffer Size", bufferSize);

        JPanel toggleBox = new JPanel(new FlowLayout(FlowLayout.LEFT));
        biotransformerSwitch = new JToggleSwitch();
        biotransformerSwitch.setPreferredSize(new Dimension(40, 28));
        toggleBox.add(biotransformerSwitch);
        toggleBox.add(Box.createHorizontalGlue());

        smalls.addNamed("BioTransformer 3", toggleBox, GuiUtils.formatToolTip("If enabled BioTransformer 3 will be used to apply configured biotransformations to all input structures. Input structures and their transformation products will be added to the database."), GuiUtils.SMALL_GAP);
        biotransformerConfigPanel = new BiotransformerConfigPanel();
        smalls.add(biotransformerConfigPanel);
        biotransformerSwitch.addEventToggleSelected(evt -> {
            biotransformerConfigPanel.setVisible(evt);
            biotransformerConfigPanel.setEnabled(evt);
        });
        biotransformerConfigPanel.setVisible(biotransformerSwitch.isSelected());
        biotransformerConfigPanel.setEnabled(biotransformerSwitch.isSelected());
        return withErrorMessageWrapper;
    }

    private JComponent createCompoundsBox() {
        final Box box = Box.createVerticalBox();

        fileListModel = new DefaultListModel<>();
        JList<File> fileList = new JListDropImage<>(fileListModel);

        final JScrollPane pane = new JScrollPane(fileList, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        box.add(pane);

        ToolbarButton addFiles = Buttons.getAddButton16("Add files");
        ToolbarButton removeFiles = Buttons.getRemoveButton16("Remove files");
        removeFiles.setEnabled(false);

        Box fileListButtons = Box.createHorizontalBox();
        fileListButtons.add(Box.createHorizontalGlue());
        fileListButtons.add(removeFiles);
        fileListButtons.add(addFiles);

        box.add(fileListButtons);

        JFileChooser importFileChooser = new JFileChooser();
        importFileChooser.setMultiSelectionEnabled(true);
        importFileChooser.addChoosableFileFilter(supportedFiles);
        importFileChooser.addChoosableFileFilter(supportedSpectraFiles);
        importFileChooser.addChoosableFileFilter(supportedStructureFiles);
        importFileChooser.setFileFilter(supportedFiles);

        addFiles.addActionListener(e -> {
            if (importFileChooser.showOpenDialog(DatabaseImportConfigPanel.this) == JFileChooser.APPROVE_OPTION) {
                File[] files = importFileChooser.getSelectedFiles();

                for (File f : files) {
                    fileListModel.addElement(f);
                }
                refreshImportButton();
            }
        });

        DropTarget dropTarget = new DropTarget() {
            @Override
            public synchronized void drop(DropTargetDropEvent evt) {
                List<File> sf = DragAndDrop.getFileListFromDrop(owner, evt)
                        .stream().filter(supportedFiles::accept).toList();
                evt.dropComplete(!sf.isEmpty());
                if (sf.isEmpty())
                    // Show the dialog after the native drop callback has returned, so the drag source is not blocked.
                    Jobs.runEDTLater(() -> new InfoDialog(owner, "No supported files found in input. " + supportedFiles.getDescription() + " are supported."));
                else {
                    fileListModel.addAll(sf);
                    refreshImportButton();
                }
            }
        };
        setDropTarget(dropTarget);

        fileList.addListSelectionListener(e -> removeFiles.setEnabled(!fileList.isSelectionEmpty()));

        Action removeSelectedFiles = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int[] selectedIndices = fileList.getSelectedIndices();
                for (int i = selectedIndices.length - 1; i >= 0; i--) {
                    fileListModel.removeElementAt(selectedIndices[i]);
                }
                refreshImportButton();
            }
        };

        removeFiles.addActionListener(removeSelectedFiles);

        String removeFilesActionName = "removeSelectedFiles";
        fileList.getInputMap().put(KeyStroke.getKeyStroke("DELETE"), removeFilesActionName);
        fileList.getActionMap().put(removeFilesActionName, removeSelectedFiles);

        TextHeaderPanel<Box> r =  new TextHeaderPanel<>("Add compound and/or spectra files" , box,0, GuiUtils.MEDIUM_GAP);
        r.setBorder(BorderFactory.createEmptyBorder(0,GuiUtils.MEDIUM_GAP,0,GuiUtils.MEDIUM_GAP));
        getPositionalParameterDescription(0).map(description -> GuiUtils.formatToolTip(300, description)).ifPresent(toolTip -> {
            r.setToolTipText(toolTip);
            fileList.setToolTipText(toolTip); // the drop field: child components do not inherit the panel's tooltip
        });
        return r;
    }

    private JPanel createImportButton() {
        JPanel panel = new JPanel(new BorderLayout());
        importButton = new JButton(existingDb ? "Import structures and spectra" : "Create database");
        importButton.setEnabled(false);

        panel.add(importButton, BorderLayout.SOUTH);
        return panel;
    }

    private void refreshImportButton() {
        final List<String> missing = new ArrayList<>();
        if (!loggedIn)
            missing.add("Log in to SIRIUS.");
        if (!validDbDisplayName)
            missing.add("Name: at most 15 characters, not only spaces.");
        if (!validDbName)
            missing.add("Filename: letters, digits, '_' and '-' only, ending in " + CUSTOM_DB_SUFFIX + ", not used by another database.");
        if (!validDbDirectory)
            missing.add("Location: choose an existing folder.");
        if (existingDb && fileListModel.isEmpty())
            missing.add("Add files to import.");
        importButton.setEnabled(missing.isEmpty());
        // A disabled button does not say why: the tooltip does.
        importButton.setToolTipText(missing.isEmpty() ? null : GuiUtils.formatToolTip(missing));
    }

    public String getDbSaveDir() {
        return dbLocationField.getFilePath();
    }

    public String getDbFilePath() {
        return Path.of(dbLocationField.getFilePath(), dbFileNameField.getText()).toString();
    }

    public String getDBDisplayName() {
        return dbDisplayNameField.getText();
    }

    public String getDBBaseFileName() {
        return dbFileNameField.getText().replace(CUSTOM_DB_SUFFIX, "");
    }

    /**
     * @return list of absolute paths to files to import
     */
    public List<String> getFiles() {
        return Arrays.stream(fileListModel.toArray()).map(f -> ((File) f).getAbsolutePath()).distinct().toList();
    }

    public boolean hasSpectraFiles() {
        return Arrays.stream(fileListModel.toArray()).anyMatch(f -> supportedSpectraFiles.accept((File) f));
    }

    @Override
    public List<String> asParameterList() {
        List<String> paras = super.asParameterList();
        if (biotransformerSwitch != null && biotransformerSwitch.isSelected() && biotransformerConfigPanel != null)
            paras.addAll(biotransformerConfigPanel.asParameterList());
        paras.addAll(getFiles());
        return paras;
    }
}
