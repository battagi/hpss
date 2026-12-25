package com.hps.powerconnect;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** At-least-once relay. Consumer event IDs make replays idempotent. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "apim.kafka.enabled", havingValue = "true")
public class KafkaEventPipeline {
  private final JdbcClient db;
  private final KafkaTemplate<String, String> kafka;
  private final ObjectMapper json;
  private final String topic;

  KafkaEventPipeline(
      JdbcClient db,
      KafkaTemplate<String, String> kafka,
      ObjectMapper json,
      @Value("${apim.kafka.topic:apim.request-events.v1}") String topic) {
    this.db = db;
    this.kafka = kafka;
    this.json = json;
    this.topic = topic;
  }

  @Scheduled(fixedDelayString = "${apim.kafka.relay-delay-ms:1000}")
  public void relay() {
    var rows =
        db.sql(
                "SELECT event_id,payload FROM event_outbox WHERE published_at IS NULL ORDER BY"
                    + " event_id FETCH FIRST 100 ROWS ONLY")
            .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)})
            .list();
    for (var row : rows) {
      db.sql("UPDATE event_outbox SET attempts=attempts+1 WHERE event_id=:id")
          .param("id", row[0])
          .update();
      try {
        kafka.send(topic, row[0], row[1]).get(5, TimeUnit.SECONDS);
        db.sql("UPDATE event_outbox SET published_at=CURRENT_TIMESTAMP WHERE event_id=:id")
            .param("id", row[0])
            .update();
      } catch (Exception unavailable) {
        if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
        return;
      }
    }
  }

  @KafkaListener(
      topics = "${apim.kafka.topic:apim.request-events.v1}",
      groupId = "powerconnect-initial-monitor")
  public void consume(String payload) throws Exception {
    var event = json.readValue(payload, RequestEventService.Event.class);
    if (event.eventId() == null || event.schemaVersion() != 1)
      throw new IllegalArgumentException("Invalid event contract");
    try {
      db.sql("INSERT INTO consumed_events(event_id,received_at) VALUES (:id,CURRENT_TIMESTAMP)")
          .param("id", event.eventId())
          .update();
    } catch (DuplicateKeyException duplicate) {
    }
  }
}
