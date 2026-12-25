package com.hps.powerconnect;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AuditTrail {
  private final JdbcClient db;

  AuditTrail(JdbcClient db) {
    this.db = db;
  }

  void record(String actor, String action, String target, String summary) {
    db.sql(
            "INSERT INTO"
                + " audit_events(id,actor_id,action_name,target_type,target_id,change_summary,occurred_at)"
                + " VALUES (:id,:actor,:action,:type,:target,:summary,CURRENT_TIMESTAMP)")
        .param("id", UUID.randomUUID().toString())
        .param("actor", actor)
        .param("action", action)
        .param(
            "type",
            action.startsWith("KEY_")
                ? "API_KEY"
                : action.startsWith("VERSION_")
                    ? "API_VERSION"
                    : action.startsWith("API_") ? "API" : "ACCOUNT")
        .param("target", target)
        .param("summary", summary)
        .update();
  }
}
