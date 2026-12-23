package com.sentinelai.config;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guards the behaviour of {@code scripts/run-backend-local.sh} (P1-03).
 *
 * <p>The helper is the documented way to start the backend when {@code .env}
 * credentials differ from the built-in defaults. It used to load {@code .env}
 * by sourcing it as shell code, which broke on unquoted values containing
 * spaces or shell metacharacters and silently executed command substitutions.
 * These tests run a copy of the real script against a stub Maven wrapper in a
 * throwaway repository, so they prove the shipped file parses Compose-style
 * dotenv values as data, forwards Maven arguments, and fails clearly on
 * malformed input. They need only {@code bash}; no Docker daemon, database or
 * Maven build is involved.</p>
 */
class LocalRunScriptContractTest {

    private static final String STUB_MVNW = """
            #!/usr/bin/env bash
            out="${SENTINEL_TEST_OUT:?}"
            mkdir -p "$out"
            printf '%s' "$#" > "$out/argc"
            index=0
            for arg in "$@"; do
              printf '%s' "$arg" > "$out/arg-$index"
              index=$((index + 1))
            done
            printf '%s' "${DB_HOST-}" > "$out/DB_HOST"
            printf '%s' "${DB_PORT-}" > "$out/DB_PORT"
            printf '%s' "${DB_NAME-}" > "$out/DB_NAME"
            printf '%s' "${DB_USER-}" > "$out/DB_USER"
            printf '%s' "${DB_PASSWORD-}" > "$out/DB_PASSWORD"
            printf '%s' "${SPRING_PROFILES_ACTIVE-}" > "$out/SPRING_PROFILES_ACTIVE"
            printf '%s' "${SENTINEL_TEST_EXTERNAL-}" > "$out/SENTINEL_TEST_EXTERNAL"
            """;

    private static Path repoRoot;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void locateRepositoryRoot() {
        Path start = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = start; candidate != null; candidate = candidate.getParent()) {
            if (Files.isRegularFile(candidate.resolve("scripts/run-backend-local.sh"))
                    && Files.isRegularFile(candidate.resolve("docker-compose.yml"))) {
                repoRoot = candidate;
                return;
            }
        }
        throw new IllegalStateException(
                "Could not locate scripts/run-backend-local.sh from " + start);
    }

    @Test
    void loadsShippedEnvExampleAndForwardsExtraMavenArguments() throws Exception {
        Fixture fixture = fixture(Files.readString(repoRoot.resolve(".env.example")));

        Result result = fixture.run(Map.of(),
                "-Dspring-boot.run.profiles=test", "--server.port=0");

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(result.stdout()).contains("Loading environment from");
        assertThat(fixture.variable("DB_HOST")).isEqualTo("localhost");
        assertThat(fixture.variable("DB_PORT")).isEqualTo("5432");
        assertThat(fixture.variable("DB_NAME")).isEqualTo("sentinel");
        assertThat(fixture.variable("DB_USER")).isEqualTo("sentinel");
        assertThat(fixture.variable("DB_PASSWORD")).isEqualTo("change-me-local-only");
        assertThat(fixture.variable("SPRING_PROFILES_ACTIVE")).isEqualTo("local");

        assertThat(fixture.argumentCount()).isEqualTo(5);
        assertThat(fixture.argument(0)).isEqualTo("-f");
        assertThat(fixture.argument(1)).isEqualTo(fixture.repo().resolve("backend/pom.xml").toString());
        assertThat(fixture.argument(2)).isEqualTo("spring-boot:run");
        assertThat(fixture.argument(3)).isEqualTo("-Dspring-boot.run.profiles=test");
        assertThat(fixture.argument(4)).isEqualTo("--server.port=0");
    }

    @Test
    void unquotedValuesKeepShellMetacharactersWithoutBeingExecuted() throws Exception {
        Path substitutionMarker = tempDir.resolve("substitution-marker").toAbsolutePath();
        String substitution = "$(touch " + substitutionMarker + ")";
        Fixture substitutionFixture = fixture("DB_PASSWORD=" + substitution + "\n");

        Result substitutionResult = substitutionFixture.run(Map.of());

        assertThat(substitutionResult.exitCode())
                .as("stderr: %s", substitutionResult.stderr())
                .isZero();
        assertThat(substitutionFixture.variable("DB_PASSWORD")).isEqualTo(substitution);
        assertThat(substitutionMarker).doesNotExist();

        Path marker = tempDir.resolve("injected-marker").toAbsolutePath();
        String password = "pa ss&word;$(touch " + marker + ")`touch " + marker + "`|done";
        Fixture fixture = fixture("DB_PASSWORD=" + password + "\n");

        Result result = fixture.run(Map.of());

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(fixture.variable("DB_PASSWORD")).isEqualTo(password);
        assertThat(marker).doesNotExist();
    }

    @Test
    void supportsQuotesEscapesCommentsInterpolationAndExportPrefix() throws Exception {
        Fixture fixture = fixture("""
                # full-line comment
                DB_HOST = db.internal   # spaced key/value and trailing comment
                export DB_USER='literal $HOME value' # single quotes stay literal
                DB_PASSWORD="pa ss&\\"quoted\\"\\\\slash\\ttab\\nnewline\\$HOME" # escaped dollar
                SENTINEL_TEST_EXTERNAL="prefix-${DB_HOST}-suffix"
                DB_PORT='5432'
                """);

        Result result = fixture.run(Map.of());

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(fixture.variable("DB_HOST")).isEqualTo("db.internal");
        assertThat(fixture.variable("DB_USER")).isEqualTo("literal $HOME value");
        assertThat(fixture.variable("DB_PASSWORD"))
                .isEqualTo("pa ss&\"quoted\"\\slash\ttab\nnewline$HOME");
        assertThat(fixture.variable("SENTINEL_TEST_EXTERNAL")).isEqualTo("prefix-db.internal-suffix");
        assertThat(fixture.variable("DB_PORT")).isEqualTo("5432");
    }

    @Test
    void expandsDefaultsUsingParentEnvironmentAndPreviouslyDefinedValues() throws Exception {
        Fixture fixture = fixture("""
                DB_HOST=${SENTINEL_TEST_MISSING:-fallback-host}
                DB_PORT=${SENTINEL_TEST_EMPTY:-5433}
                DB_NAME=${SENTINEL_TEST_MISSING-fallback-name}
                DB_USER=${SENTINEL_TEST_SET:+alternate-user}
                SENTINEL_TEST_EXTERNAL=${SENTINEL_TEST_SET}
                SPRING_PROFILES_ACTIVE=${SENTINEL_TEST_MISSING:-staging}
                DB_PASSWORD="$DB_HOST-$$-$DB_USER"
                """);

        Result result = fixture.run(Map.of(
                "SENTINEL_TEST_SET", "parent-value",
                "SENTINEL_TEST_EMPTY", ""));

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(fixture.variable("DB_HOST")).isEqualTo("fallback-host");
        assertThat(fixture.variable("DB_PORT")).isEqualTo("5433");
        assertThat(fixture.variable("DB_NAME")).isEqualTo("fallback-name");
        assertThat(fixture.variable("DB_USER")).isEqualTo("alternate-user");
        assertThat(fixture.variable("SENTINEL_TEST_EXTERNAL")).isEqualTo("parent-value");
        assertThat(fixture.variable("SPRING_PROFILES_ACTIVE")).isEqualTo("staging");
        assertThat(fixture.variable("DB_PASSWORD")).isEqualTo("fallback-host-$-alternate-user");
    }

    @Test
    void stripsCarriageReturnsAndParsesLastLineWithoutNewline() throws Exception {
        Fixture fixture = fixture(
                "DB_HOST=crlf-host\r\nDB_PORT=6543\r\nDB_NAME=crlf-db\r\nDB_USER=final-user");

        Result result = fixture.run(Map.of());

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(fixture.variable("DB_HOST")).isEqualTo("crlf-host");
        assertThat(fixture.variable("DB_PORT")).isEqualTo("6543");
        assertThat(fixture.variable("DB_NAME")).isEqualTo("crlf-db");
        assertThat(fixture.variable("DB_USER")).isEqualTo("final-user");
    }

    @Test
    void defaultProfileAppliesWhenEnvIsAbsentAndDatabaseVariablesStayUnset() throws Exception {
        Fixture fixture = fixture(null);

        Result result = fixture.run(Map.of());

        assertThat(result.exitCode()).as("stderr: %s", result.stderr()).isZero();
        assertThat(result.stdout()).contains("No .env found");
        assertThat(fixture.variable("SPRING_PROFILES_ACTIVE")).isEqualTo("local");
        assertThat(fixture.variable("DB_HOST")).isEmpty();
        assertThat(fixture.variable("DB_PORT")).isEmpty();
        assertThat(fixture.variable("DB_NAME")).isEmpty();
        assertThat(fixture.variable("DB_USER")).isEmpty();
        assertThat(fixture.variable("DB_PASSWORD")).isEmpty();
        assertThat(fixture.argumentCount()).isEqualTo(3);
    }

    @Test
    void rejectsMalformedEnvEntriesWithFileAndLineErrors() throws Exception {
        record InvalidCase(String content, String expectedError) {
        }
        List<InvalidCase> cases = List.of(
                new InvalidCase("DB_HOST=localhost\nnot-an-assignment\n",
                        ".env:2: expected KEY=VALUE"),
                new InvalidCase("DB_HOST=localhost\n1BAD=x\n",
                        ".env:2: invalid variable name"),
                new InvalidCase("DB_HOST='unterminated\n",
                        ".env:1: unterminated single-quoted value"),
                new InvalidCase("DB_HOST=\"unterminated\n",
                        ".env:1: unterminated double-quoted value"),
                new InvalidCase("DB_HOST=\"closed\"junk\n",
                        ".env:1: unexpected characters after closing quote"),
                new InvalidCase("DB_HOST=${1BAD}\n",
                        ".env:1: unsupported variable expression"),
                new InvalidCase("DB_HOST=${BROKEN\n",
                        ".env:1: unterminated ${...} expression"),
                new InvalidCase("DB_HOST=${SENTINEL_TEST_MISSING:?must be set}\n",
                        ".env:1: required variable ${SENTINEL_TEST_MISSING} is missing or empty: must be set"));

        for (InvalidCase invalid : cases) {
            Fixture fixture = fixture(invalid.content());

            Result result = fixture.run(Map.of());

            assertThat(result.exitCode())
                    .as("expected failure for %s but got exit 0 (stderr: %s)", invalid.content(), result.stderr())
                    .isNotZero();
            assertThat(result.stderr())
                    .as("error message for %s", invalid.content())
                    .contains(invalid.expectedError());
            assertThat(fixture.output())
                    .as("Maven wrapper must not run for an invalid .env")
                    .isEmptyDirectory();
        }
    }

    private Fixture fixture(String envContent) throws IOException {
        Path base = Files.createTempDirectory(tempDir, "case");
        Path repo = Files.createDirectories(base.resolve("repo"));
        Path script = Files.createDirectories(repo.resolve("scripts")).resolve("run-backend-local.sh");
        Files.copy(repoRoot.resolve("scripts/run-backend-local.sh"), script);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path mvnw = Files.createDirectories(repo.resolve("backend")).resolve("mvnw");
        Files.writeString(mvnw, STUB_MVNW, UTF_8);
        Files.setPosixFilePermissions(mvnw, PosixFilePermissions.fromString("rwxr-xr-x"));
        if (envContent != null) {
            Files.writeString(repo.resolve(".env"), envContent, UTF_8);
        }
        Path output = Files.createDirectories(base.resolve("output"));
        return new Fixture(repo, output, base);
    }

    private record Fixture(Path repo, Path output, Path base) {

        Result run(Map<String, String> extraEnvironment, String... args) throws IOException, InterruptedException {
            List<String> command = new ArrayList<>();
            command.add("bash");
            command.add(repo.resolve("scripts/run-backend-local.sh").toString());
            command.addAll(List.of(args));

            Path stdout = base.resolve("stdout.txt");
            Path stderr = base.resolve("stderr.txt");
            ProcessBuilder builder = new ProcessBuilder(command).directory(repo.toFile());
            Map<String, String> environment = builder.environment();
            environment.keySet().removeIf(name -> name.startsWith("DB_")
                    || name.equals("SPRING_PROFILES_ACTIVE")
                    || name.startsWith("SENTINEL_TEST_"));
            environment.put("SENTINEL_TEST_OUT", output.toString());
            environment.putAll(extraEnvironment);
            builder.redirectOutput(stdout.toFile());
            builder.redirectError(stderr.toFile());

            Process process = builder.start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("run-backend-local.sh did not finish within 30 seconds");
            }
            return new Result(process.exitValue(),
                    Files.readString(stdout, UTF_8), Files.readString(stderr, UTF_8));
        }

        String variable(String name) throws IOException {
            return Files.readString(output.resolve(name), UTF_8);
        }

        int argumentCount() throws IOException {
            return Integer.parseInt(Files.readString(output.resolve("argc"), UTF_8));
        }

        String argument(int index) throws IOException {
            return Files.readString(output.resolve("arg-" + index), UTF_8);
        }
    }

    private record Result(int exitCode, String stdout, String stderr) {
    }
}
