package com.hps.powerconnect;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/events")
public class EventController {
  private final RequestEventService events;
  private final JdbcClient db;

  EventController(RequestEventService events, JdbcClient db) {
    this.events = events;
    this.db = db;
  }

  @GetMapping
  List<RequestEventService.Event> recent() {
    return events.recent();
  }

  @GetMapping("/pipeline")
  Map<String, Long> pipeline() {
    return Map.of(
        "pending", count("SELECT COUNT(*) FROM event_outbox WHERE published_at IS NULL"),
        "published", count("SELECT COUNT(*) FROM event_outbox WHERE published_at IS NOT NULL"),
        "consumed", count("SELECT COUNT(*) FROM consumed_events"));
  }

  private long count(String sql) {
    return db.sql(sql).query(Long.class).single();
  }
}
