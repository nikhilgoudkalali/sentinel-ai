package com.sentinelai;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Boots the full application context with its default ({@code local}) configuration.
 *
 * <p>Loading the real auto-configuration (rather than disabling it) proves the backend
 * skeleton is wired end to end. The PostgreSQL {@link HikariDataSource} is created lazily
 * from the documented defaults, so no database connection is opened and this test runs
 * without Docker.</p>
 */
@SpringBootTest
class SentinelAiApplicationTests {

    @Autowired
    private HikariDataSource dataSource;

    @Test
    void contextLoadsWithDefaultPostgresDataSource() {
        assertThat(dataSource.getJdbcUrl())
                .startsWith("jdbc:postgresql://")
                .contains("/sentinel");
        assertThat(dataSource.getDriverClassName()).isEqualTo("org.postgresql.Driver");
    }
}
