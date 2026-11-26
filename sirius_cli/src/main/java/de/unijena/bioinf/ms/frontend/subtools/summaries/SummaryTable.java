package de.unijena.bioinf.ms.frontend.subtools.summaries;

import de.unijena.bioinf.ms.persistence.model.core.DataSource;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;

import java.io.IOException;

public abstract class SummaryTable implements AutoCloseable {

    protected final SummaryTableWriter writer;

    protected SummaryTable(SummaryTableWriter writer) {
        this.writer = writer;
    }

    public void flush() throws IOException {
        writer.flush();
    }

    public static String getMappingIdOrFallback(AlignedFeatures feature){
        String id = feature.getExternalFeatureId();
        if (id != null && !id.isBlank())
            return id;

        StringBuilder builder = new StringBuilder(String.valueOf(feature.getAlignedFeatureId()));

        DataSource source = feature.getDataSource().orElse(DataSource.builder().format(DataSource.Format.UNKNOWN).build());
        if (source.getFormat() == DataSource.Format.UNKNOWN || source.getSource() == null || source.getSource().isBlank()) {
            builder.append("_").append(DataSource.Format.UNKNOWN.name());
        } else {
            builder.append("_").append(fileNameWithoutExtension(source.getSource()));
        }
        String name = feature.getName();
        if (name != null && !name.isBlank())
            builder.append("_").append(name);

        return builder.toString();
    }

    /**
     * The stored source is not a path of this computer: a file uploaded over the API on Windows is stored as
     * {@code /C:/...}, which {@link java.nio.file.Path#of} rejects on Windows. So split at either separator.
     */
    private static String fileNameWithoutExtension(String source) {
        String fileName = source.substring(Math.max(source.lastIndexOf('/'), source.lastIndexOf('\\')) + 1);
        int extension = fileName.lastIndexOf('.');
        return extension > 0 ? fileName.substring(0, extension) : fileName;
    }

    @Override
    public void close() throws Exception {
        writer.close();
    }
}
