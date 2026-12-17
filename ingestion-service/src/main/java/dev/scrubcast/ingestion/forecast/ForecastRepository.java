package dev.scrubcast.ingestion.forecast;

import java.sql.Timestamp;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ForecastRepository {

    private final JdbcClient jdbc;

    public ForecastRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // The sha256 is the dedupe key, so a repeated message changes nothing. True when a row was added
    public boolean recordPdf(ForecastPdfMessage pdf) {
        return jdbc.sql("""
                INSERT INTO weather_forecast (pdf_sha256, pdf_s3_key, file_name, source, archived_at)
                VALUES (:sha256, :s3Key, :fileName, :source, :archivedAt)
                ON CONFLICT (pdf_sha256) DO NOTHING
                """)
                .param("sha256", pdf.sha256())
                .param("s3Key", pdf.s3Key())
                .param("fileName", pdf.fileName())
                .param("source", pdf.source())
                .param("archivedAt", Timestamp.from(pdf.archivedAt()))
                .update() == 1;
    }
}
