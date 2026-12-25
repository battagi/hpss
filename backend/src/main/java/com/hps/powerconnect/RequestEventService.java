package com.hps.powerconnect;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RequestEventService {
  public record Event(
      String eventId,
      int schemaVersion,
      Instant occurredAt,
      String callerId,
      String apiVersionId,
      String httpMethod,
      int httpStatus,
      int durationMs,
      String rejectionReason) {}

  private final JdbcClient db;
  private final ObjectMapper json;

  RequestEventService(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void record(
      String caller, String version, String method, int status, long duration, String reason) {
    var event =
        new Event(
            UUID.randomUUID().toString(),
            1,
            Instant.now(),
            caller,
            version,
            method,
            status,
            (int) Math.min(Integer.MAX_VALUE, duration),
            reason);
    db.sql(
            "INSERT INTO"
                + " request_events(event_id,occurred_at,caller_id,api_version_id,http_method,http_status,duration_ms,rejection_reason)"
                + " VALUES (:id,:time,:caller,:version,:method,:status,:duration,:reason)")
        .param("id", event.eventId())
        .param("time", Timestamp.from(event.occurredAt()))
        .param("caller", caller)
        .param("version", version)
        .param("method", method)
        .param("status", status)
        .param("duration", event.durationMs())
        .param("reason", reason)
        .update();
    try {
      db.sql("INSERT INTO event_outbox(event_id,payload) VALUES (:id,:payload)")
          .param("id", event.eventId())
          .param("payload", json.writeValueAsString(event))
          .update();
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("Cannot encode request event", e);
    }
  }

  List<Event> recent() {
    return db.sql(
            "SELECT * FROM request_events ORDER BY occurred_at DESC FETCH FIRST 100 ROWS ONLY")
        .query(
            (rs, n) ->
                new Event(
                    rs.getString("event_id"),
                    1,
                    rs.getTimestamp("occurred_at").toInstant(),
                    rs.getString("caller_id"),
                    rs.getString("api_version_id"),
                    rs.getString("http_method"),
                    rs.getInt("http_status"),
                    rs.getInt("duration_ms"),
                    rs.getString("rejection_reason")))
        .list();
  }
}
