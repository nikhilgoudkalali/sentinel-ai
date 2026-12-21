package com.sentinelai.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Guards the CI contract for the open PR stack (P1-02/P1-03).
 *
 * <p>The PRs cannot be merged by the agent and no CI existed before this workflow, so a
 * reviewer had no automated signal that the branch builds. These assertions make sure the
 * workflow keeps running the backend verification and the Compose contract check, and that
 * it stays pinned to Java 21 and the Ubuntu 24.04 runner image instead of drifting to moving
 * toolchain versions.</p>
 *
 * <p>The test only reads files: it needs no Docker daemon and no network access.</p>
 */
class CiWorkflowContractTest {

    private static Path workflowFile;

    @BeforeAll
    static void locateWorkflow() {
        Path start = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = start; candidate != null; candidate = candidate.getParent()) {
            Path file = candidate.resolve(".github/workflows/ci.yml");
            if (Files.isRegularFile(file)) {
                workflowFile = file;
                return;
            }
        }
        throw new IllegalStateException("Could not locate .github/workflows/ci.yml from " + start);
    }

    @Test
    void workflowRunsOnPullRequestsAndPushesToMain() throws IOException {
        assertThat(triggers(readWorkflow()))
                .as("CI must run for every pull request and for pushes to main")
                .contains("pull_request", "push");
    }

    @Test
    void workflowVerifiesBackendAndComposeFile() throws IOException {
        String runs = allRunSteps(readWorkflow());

        assertThat(runs)
                .as("CI must compile and test the backend with the Maven wrapper")
                .contains("./mvnw", "verify");
        assertThat(runs)
                .as("CI must validate the Compose file whenever the branch declares one")
                .contains("docker compose config -q");
    }

    @Test
    void workflowPinsTheRunnerImageInsteadOfUbuntuLatest() throws IOException {
        String text = Files.readString(workflowFile);

        assertThat(text)
                .as("CI must pin the GitHub-hosted runner image rather than tracking the moving ubuntu-latest label")
                .contains("runs-on: ubuntu-24.04")
                .doesNotContain("ubuntu-latest");
    }

    @Test
    void workflowUsesJava21AndCurrentActionVersions() throws IOException {
        String text = Files.readString(workflowFile);

        assertThat(text).as("CI must use the Temurin Java 21 toolchain").contains("distribution: temurin");
        assertThat(text).as("CI must use Java 21").contains("java-version: '21'");
        assertThat(text)
                .as("CI must use Node 24 actions, not the deprecated Node 20 v4 releases")
                .contains("actions/checkout@v5", "actions/setup-java@v5")
                .doesNotContain("@latest", "@v4");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readWorkflow() throws IOException {
        try (Reader reader = Files.newBufferedReader(workflowFile)) {
            Map<String, Object> workflow = new Yaml().load(reader);
            assertThat(workflow).as("%s must contain a YAML mapping", workflowFile.getFileName()).isNotNull();
            return workflow;
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> triggers(Map<String, Object> workflow) {
        // SnakeYAML's default (YAML 1.1) resolver reads the key `on` as Boolean.TRUE.
        Object triggers = workflow.get("on");
        if (triggers == null) {
            triggers = workflow.get(Boolean.TRUE);
        }
        assertThat(triggers).as("workflow must declare 'on' triggers").isInstanceOf(Map.class);
        return ((Map<String, Object>) triggers).keySet();
    }

    @SuppressWarnings("unchecked")
    private static String allRunSteps(Map<String, Object> workflow) {
        Map<String, Object> jobs = (Map<String, Object>) workflow.get("jobs");
        assertThat(jobs).as("workflow must declare jobs").isNotNull();

        StringBuilder runs = new StringBuilder();
        for (Object value : jobs.values()) {
            Map<String, Object> job = (Map<String, Object>) value;
            assertThat(job.get("steps")).as("each job must declare steps").isInstanceOf(List.class);
            for (Object stepValue : (List<Object>) job.get("steps")) {
                Map<String, Object> step = (Map<String, Object>) stepValue;
                if (step.get("run") instanceof String run) {
                    runs.append(run).append('\n');
                }
            }
        }
        return runs.toString();
    }
}
