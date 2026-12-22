package com.sentinelai.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Guards the local-infrastructure configuration contract (P1-03).
 *
 * <p>The database defaults are intentionally duplicated across three files:
 * {@code docker-compose.yml} (Compose interpolation defaults),
 * {@code .env.example} (documented defaults) and the backend {@code local} profile in
 * {@code application.yml} (Spring placeholders). There is no single source of truth at
 * runtime, and those defaults silently drifted apart twice during development, producing
 * confusing authentication/connection failures. This test fails fast when the files
 * disagree, so drift is caught locally instead of at runtime. It also guards the pinned
 * PostgreSQL image and its healthcheck, which the README's startup flow relies on.</p>
 *
 * <p>It also guards that the stack provisions pgvector on a fresh data volume: the
 * pgvector image merely ships the extension files, so without a bootstrap script the
 * application database starts with only {@code plpgsql}.</p>
 *
 * <p>It only reads files and never starts Docker or opens a connection, so it runs in CI
 * without a daemon. The repository root is located by walking up from the working
 * directory until {@code docker-compose.yml} and {@code .env.example} are found.</p>
 */
class LocalInfraConfigContractTest {

    private static final String POSTGRES_IMAGE = "pgvector/pgvector:0.8.0-pg16";

    private static final String POSTGRES_INITDB_DIR = "/docker-entrypoint-initdb.d";

    private static final String PGVECTOR_INIT_MOUNT =
            "./infra/docker/postgres/init:" + POSTGRES_INITDB_DIR + ":ro";

    private static final List<String> DATABASE_VARIABLES = List.of(
            "DB_HOST", "DB_PORT", "DB_NAME", "DB_USER", "DB_PASSWORD");

    /** Matches both Compose {@code ${VAR:-default}} and Spring {@code ${VAR:default}}. */
    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)(?::-|:)([^}]*)}");

    private static Path repoRoot;

    @BeforeAll
    static void locateRepositoryRoot() {
        repoRoot = findRepositoryRoot();
    }

    @Test
    void composePinsThePostgresImageToAnExactVersion() throws IOException {
        assertThat(postgresService().get("image"))
                .as("docker-compose.yml must pin the pgvector image to an exact tag, never :latest")
                .isEqualTo(POSTGRES_IMAGE);
    }

    @Test
    void composeDeclaresAHealthcheckForPostgres() throws IOException {
        Object healthcheck = postgresService().get("healthcheck");

        assertThat(healthcheck)
                .as("postgres must declare a healthcheck so `docker compose ps` can report healthy")
                .isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> healthcheckMap = (Map<String, Object>) healthcheck;
        assertThat(healthcheckMap.get("test"))
                .as("the healthcheck must probe Postgres readiness with pg_isready")
                .asString()
                .contains("pg_isready");
        assertThat(healthcheckMap)
                .as("the healthcheck must define a start period so startup is not reported unhealthy")
                .containsKey("start_period");
    }

    @Test
    void composeProvisionsPgvectorOnFirstDatabaseInit() throws IOException {
        assertThat(postgresVolumes())
                .as("postgres must mount the bundled init scripts read-only into " + POSTGRES_INITDB_DIR)
                .contains(PGVECTOR_INIT_MOUNT);
        assertThat(pgvectorInitScripts())
                .as("the mounted init directory must contain a .sql script")
                .isNotEmpty();
    }

    @Test
    void pgvectorInitScriptEnablesVectorExtensionIdempotently() throws IOException {
        StringBuilder statements = new StringBuilder();
        for (Path script : pgvectorInitScripts()) {
            statements.append(readSqlWithoutComments(script)).append('\n');
        }

        assertThat(statements.toString())
                .as("the init script must enable pgvector in the application database")
                .containsPattern("(?i)CREATE\\s+EXTENSION\\s+IF\\s+NOT\\s+EXISTS\\s+vector\\b");
    }

    @Test
    void envExampleDocumentsEveryDatabaseVariable() throws IOException {
        Map<String, String> env = readEnvExample();

        assertThat(env.keySet())
                .as(".env.example must document every DB_* variable used by the app and Compose")
                .containsAll(DATABASE_VARIABLES);
    }

    @Test
    void composeDefaultsMatchEnvExample() throws IOException {
        Map<String, String> env = readEnvExample();
        Map<String, String> composeDefaults = new LinkedHashMap<>();
        placeholdersIn(postgresService(), composeDefaults);

        assertThat(composeDefaults.keySet())
                .as("docker-compose.yml must configure the postgres database from DB_* variables")
                .contains("DB_PORT", "DB_NAME", "DB_USER", "DB_PASSWORD");

        composeDefaults.forEach((variable, fallback) -> assertThat(fallback)
                .as("Compose default for %s must match .env.example", variable)
                .isEqualTo(env.get(variable)));
    }

    @Test
    void backendLocalProfileDefaultsMatchEnvExample() throws IOException {
        Map<String, String> env = readEnvExample();
        Map<String, String> backendDefaults = new LinkedHashMap<>();
        placeholdersIn(localProfileDatasource(), backendDefaults);

        assertThat(backendDefaults.keySet())
                .as("the local profile datasource must be driven by all DB_* variables")
                .containsAll(DATABASE_VARIABLES);

        backendDefaults.forEach((variable, fallback) -> assertThat(fallback)
                .as("Spring default for %s must match .env.example", variable)
                .isEqualTo(env.get(variable)));
    }

    private static Map<String, String> readEnvExample() throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        for (String rawLine : Files.readAllLines(repoRoot.resolve(".env.example"))) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int separator = line.indexOf('=');
            if (separator < 0) {
                continue;
            }
            values.put(line.substring(0, separator).trim(), line.substring(separator + 1).trim());
        }
        return values;
    }

    @SuppressWarnings("unchecked")
    private static List<String> postgresVolumes() throws IOException {
        Object volumes = postgresService().get("volumes");
        assertThat(volumes)
                .as("docker-compose.yml postgres service must declare volumes")
                .isInstanceOf(List.class);
        return (List<String>) volumes;
    }

    private static List<Path> pgvectorInitScripts() throws IOException {
        Path initDir = repoRoot.resolve("infra/docker/postgres/init");
        assertThat(initDir).as("init directory must exist").isDirectory();
        try (Stream<Path> files = Files.list(initDir)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".sql")).sorted().toList();
        }
    }

    private static String readSqlWithoutComments(Path script) throws IOException {
        return Files.readAllLines(script).stream()
                .map(line -> {
                    int comment = line.indexOf("--");
                    return comment >= 0 ? line.substring(0, comment) : line;
                })
                .collect(Collectors.joining("\n"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> postgresService() throws IOException {
        Map<String, Object> compose = readSingleDocument(repoRoot.resolve("docker-compose.yml"));
        Map<String, Object> services = (Map<String, Object>) compose.get("services");
        assertThat(services).as("docker-compose.yml must declare services").isNotNull();
        Map<String, Object> postgres = (Map<String, Object>) services.get("postgres");
        assertThat(postgres).as("docker-compose.yml must declare a postgres service").isNotNull();
        return postgres;
    }

    private static Map<String, Object> localProfileDatasource() throws IOException {
        Path applicationYml = repoRoot.resolve("backend/src/main/resources/application.yml");
        try (Reader reader = Files.newBufferedReader(applicationYml)) {
            for (Object document : new Yaml().loadAll(reader)) {
                if (!(document instanceof Map<?, ?> root)) {
                    continue;
                }
                Object spring = root.get("spring");
                if (spring instanceof Map<?, ?> springMap && springMap.get("datasource") instanceof Map<?, ?> datasource) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) datasource;
                    return typed;
                }
            }
        }
        throw new IllegalStateException("No spring.datasource block found in " + applicationYml);
    }

    private static Map<String, Object> readSingleDocument(Path yamlFile) throws IOException {
        try (Reader reader = Files.newBufferedReader(yamlFile)) {
            Map<String, Object> document = new Yaml().load(reader);
            assertThat(document).as("%s must contain a YAML mapping", yamlFile.getFileName()).isNotNull();
            return document;
        }
    }

    private static void placeholdersIn(Object node, Map<String, String> collected) {
        if (node instanceof Map<?, ?> map) {
            map.values().forEach(value -> placeholdersIn(value, collected));
        } else if (node instanceof Iterable<?> items) {
            items.forEach(item -> placeholdersIn(item, collected));
        } else if (node instanceof String text) {
            Matcher matcher = PLACEHOLDER.matcher(text);
            while (matcher.find()) {
                collected.put(matcher.group(1), matcher.group(2));
            }
        }
    }

    private static Path findRepositoryRoot() {
        Path start = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = start; candidate != null; candidate = candidate.getParent()) {
            if (Files.isRegularFile(candidate.resolve("docker-compose.yml"))
                    && Files.isRegularFile(candidate.resolve(".env.example"))) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not locate the repository root (docker-compose.yml + .env.example) from " + start);
    }
}
