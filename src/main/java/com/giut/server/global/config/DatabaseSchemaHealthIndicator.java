package com.giut.server.global.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component("databaseSchema")
public class DatabaseSchemaHealthIndicator implements HealthIndicator {

    private final JdbcTemplate jdbcTemplate;

    public DatabaseSchemaHealthIndicator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Health health() {
        try {
            // Validate columns used by the current app without reading user data.
            jdbcTemplate.query("SELECT deadline_sort_at FROM competitions WHERE 1 = 0", result -> null);
            jdbcTemplate.query("SELECT image_urls, links FROM portfolio_items WHERE 1 = 0", result -> null);
            return Health.up().build();
        } catch (DataAccessException exception) {
            return Health.down().build();
        }
    }
}
