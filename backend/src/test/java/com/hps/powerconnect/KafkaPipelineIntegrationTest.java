package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:kafka-test;DB_CLOSE_DELAY=-1;MODE=Oracle",
      "apim.kafka.enabled=true"
    })
@ActiveProfiles("test")
@EmbeddedKafka(
    partitions = 1,
    topics = "apim.request-events.v1",
    bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class KafkaPipelineIntegrationTest {
  @Autowired RequestEventService events;
  @Autowired JdbcClient db;
  @Autowired KafkaEventPipeline pipeline;

  @Test
  void committedOutboxIsPublishedConsumedAndDeduplicated() throws Exception {
    events.record(null, null, "GET", 401, 3, "INVALID_API_KEY");
    await()
        .atMost(30, TimeUnit.SECONDS)
        .untilAsserted(
            () -> {
              assertThat(
                      db.sql("SELECT COUNT(*) FROM event_outbox WHERE published_at IS NOT NULL")
                          .query(Long.class)
                          .single())
                  .isEqualTo(1);
              assertThat(db.sql("SELECT COUNT(*) FROM consumed_events").query(Long.class).single())
                  .isEqualTo(1);
            });
    String payload = db.sql("SELECT payload FROM event_outbox").query(String.class).single();
    pipeline.consume(payload);
    assertThat(db.sql("SELECT COUNT(*) FROM consumed_events").query(Long.class).single())
        .isEqualTo(1);
  }
}
