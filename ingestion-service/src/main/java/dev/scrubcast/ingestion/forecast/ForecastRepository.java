package dev.scrubcast.ingestion.forecast;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.forecast.ParsedForecast.Status;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ForecastRepository {

    public record PendingPdf(long id, String sha256, String s3Key, String fileName) {
    }

    // A forecast belongs to the Florida launch whose NET sat in or near its valid window
    private static final Duration MATCH_SLACK = Duration.ofHours(6);

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public ForecastRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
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

    public List<PendingPdf> pending(int limit) {
        return jdbc.sql("""
                SELECT id, pdf_sha256, pdf_s3_key, file_name FROM weather_forecast
                WHERE parse_status = 'PENDING' ORDER BY id LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, n) -> new PendingPdf(rs.getLong(1), rs.getString(2).strip(), rs.getString(3), rs.getString(4)))
                .list();
    }

    // Names differ between 45 WS and LL2 (KF-4 vs Amazon Leo LF-04), so match on time at Florida pads only.
    // Any snapshot counts, so a launch that has since slipped still matches. Ambiguous means no match
    public Optional<UUID> matchFloridaLaunch(Instant validStart, Instant validEnd) {
        var end = validEnd == null ? validStart : validEnd;
        var matches = jdbc.sql("""
                SELECT DISTINCT s.launch_id FROM launch_snapshot s JOIN launch l ON l.id = s.launch_id
                WHERE l.location_id IN (12, 27) AND s.net BETWEEN :from AND :to
                """)
                .param("from", Timestamp.from(validStart.minus(MATCH_SLACK)))
                .param("to", Timestamp.from(end.plus(MATCH_SLACK)))
                .query(UUID.class)
                .list();
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    public void saveParse(long id, Status status, ParsedForecast f, UUID launchId, String error) {
        var day = f == null ? null : f.launchDay();
        var delay = f == null ? null : f.delayDay();
        jdbc.sql("""
                UPDATE weather_forecast SET
                    parse_status = :status, parsed_at = now(), parse_error = :error, launch_id = :launchId,
                    mission = :mission, issued_at = :issuedAt, valid_start = :validStart, valid_end = :validEnd,
                    backup_valid_start = :backupStart, backup_valid_end = :backupEnd,
                    pov_primary = :pov, pov_24h = :pov24, primary_concerns = :concerns, concerns_24h = :concerns24,
                    liftoff_wind_dir = :windDir, liftoff_wind_min_mph = :windMin, liftoff_wind_max_mph = :windMax,
                    cloud_layers = CAST(:clouds AS jsonb), booster_recovery_risk = :recovery,
                    solar_activity = :solar, discussion = :discussion,
                    parsed = CAST(:parsed AS jsonb), parse_missing = :missing
                WHERE id = :id
                """)
                .param("id", id)
                .param("status", status.name())
                .param("error", error)
                .param("launchId", launchId)
                .param("mission", f == null ? null : f.mission())
                .param("issuedAt", ts(f == null ? null : f.issuedAt()))
                .param("validStart", ts(f == null ? null : f.validStart()))
                .param("validEnd", ts(f == null ? null : f.validEnd()))
                .param("backupStart", ts(f == null ? null : f.backupValidStart()))
                .param("backupEnd", ts(f == null ? null : f.backupValidEnd()))
                .param("pov", day == null ? null : day.pov())
                .param("pov24", delay == null ? null : delay.pov())
                .param("concerns", array(day == null ? null : day.concerns()))
                .param("concerns24", array(delay == null ? null : delay.concerns()))
                .param("windDir", day == null ? null : day.liftoffWindDir())
                .param("windMin", day == null ? null : day.liftoffWindMinMph())
                .param("windMax", day == null ? null : day.liftoffWindMaxMph())
                .param("clouds", toJson(day == null ? null : day.clouds()))
                .param("recovery", day == null ? null : day.boosterRecovery())
                .param("solar", day == null ? null : day.solarActivity())
                .param("discussion", f == null ? null : f.discussion())
                .param("parsed", toJson(f))
                .param("missing", array(f == null ? null : f.missing()))
                .update();
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String[] array(List<String> values) {
        return values == null ? null : values.toArray(String[]::new);
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
