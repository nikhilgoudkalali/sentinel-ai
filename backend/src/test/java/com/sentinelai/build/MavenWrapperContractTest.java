package com.sentinelai.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MavenWrapperContractTest {

    private static final String MAVEN_VERSION = "3.9.10";
    private static final String DISTRIBUTION_URL =
            "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/"
                    + MAVEN_VERSION + "/apache-maven-" + MAVEN_VERSION + "-bin.zip";
    private static final String DISTRIBUTION_SHA256 =
            "b917e5e8c9f86a063e621241392f43619f414e68de93c1a6753cd56594cdac40";

    private static Path wrapperProperties;

    @BeforeAll
    static void locateWrapperProperties() {
        Path start = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = start; candidate != null; candidate = candidate.getParent()) {
            Path file = candidate.resolve("backend/.mvn/wrapper/maven-wrapper.properties");
            if (Files.isRegularFile(file)) {
                wrapperProperties = file;
                return;
            }
        }
        throw new IllegalStateException("Could not locate backend/.mvn/wrapper/maven-wrapper.properties from " + start);
    }

    @Test
    void wrapperPinsExactMavenDistribution() throws IOException {
        Properties properties = readProperties();

        assertThat(properties.getProperty("wrapperVersion")).isEqualTo("3.3.4");
        assertThat(properties.getProperty("distributionType")).isEqualTo("only-script");
        assertThat(properties.getProperty("distributionUrl")).isEqualTo(DISTRIBUTION_URL);
    }

    @Test
    void wrapperVerifiesDownloadedDistributionChecksum() throws IOException {
        Properties properties = readProperties();

        assertThat(properties.getProperty("distributionSha256Sum"))
                .as("the wrapper must verify the Maven distribution instead of trusting the download")
                .isEqualTo(DISTRIBUTION_SHA256);
    }

    private static Properties readProperties() throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(wrapperProperties)) {
            properties.load(reader);
        }
        return properties;
    }
}
