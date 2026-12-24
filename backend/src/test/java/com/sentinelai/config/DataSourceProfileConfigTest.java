package com.sentinelai.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies that the {@code local} profile wires a PostgreSQL {@link javax.sql.DataSource}
 * from environment variables (P1-03). It never opens a connection, so it runs without Docker.
 */
@SpringBootTest(properties = {
        "DB_HOST=pg.internal",
        "DB_PORT=6543",
        "DB_NAME=sentinel_test",
        "DB_USER=db_user",
        "DB_PASSWORD=db_pass"
})
@ActiveProfiles("local")
class DataSourceProfileConfigTest {

    @Autowired
    private HikariDataSource dataSource;

    @Test
    void localProfileBuildsPostgresDataSourceFromEnvironment() {
        assertThat(dataSource.getJdbcUrl())
                .isEqualTo("jdbc:postgresql://pg.internal:6543/sentinel_test");
        assertThat(dataSource.getUsername()).isEqualTo("db_user");
        assertThat(dataSource.getPassword()).isEqualTo("db_pass");
        assertThat(dataSource.getDriverClassName()).isEqualTo("org.postgresql.Driver");
        assertThat(dataSource.getPoolName()).isEqualTo("sentinel-pool");
        assertThat(dataSource.getMaximumPoolSize()).isEqualTo(10);
        assertThat(dataSource.getConnectionTimeout()).isEqualTo(3000);
    }
}
