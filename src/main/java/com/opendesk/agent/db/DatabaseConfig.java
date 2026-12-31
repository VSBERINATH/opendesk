package com.opendesk.agent.db;

import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Picks the database at start-up:
 *  - OPENDESK_DB_PASSWORD is set  -> MySQL (default jdbc:mysql://localhost:3306/opendesk, user "opendesk")
 *  - not set                      -> an H2 file database in ./data, so the app still runs anywhere
 * The password only ever comes from an environment variable, never from a file in the repo.
 */
@Configuration
public class DatabaseConfig {

    private static final Logger log = LoggerFactory.getLogger(DatabaseConfig.class);

    @Bean
    DataSource dataSource(
            @Value("${OPENDESK_DB_URL:jdbc:mysql://localhost:3306/opendesk?createDatabaseIfNotExist=true&serverTimezone=UTC}") String url,
            @Value("${OPENDESK_DB_USER:opendesk}") String user,
            @Value("${OPENDESK_DB_PASSWORD:}") String password) {
        if (password == null || password.isBlank()) {
            log.warn("OPENDESK_DB_PASSWORD not set: using a local H2 file database in ./data (demo only). Set it to use MySQL.");
            return DataSourceBuilder.create()
                .url("jdbc:h2:file:./data/opendesk;MODE=MySQL;AUTO_SERVER=TRUE")
                .username("sa")
                .password("")
                .build();
        }
        log.info("Using MySQL at {} as user {}", url.replaceAll("\\?.*", ""), user);
        return DataSourceBuilder.create().url(url).username(user).password(password).build();
    }
}
