package com.sentinelai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Sentinel AI backend entry point.
 *
 * <p>Sentinel AI is a local-first incident management platform. This module is the
 * modular-monolith backend: REST/SSE API in front of domain modules
 * ({@code identity}, {@code servicecatalog}, {@code alert}, {@code incident},
 * {@code investigation}, {@code remediation}, ...), backed by PostgreSQL, Kafka and
 * (locally) Ollama.</p>
 */
@SpringBootApplication
public class SentinelAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(SentinelAiApplication.class, args);
    }
}
