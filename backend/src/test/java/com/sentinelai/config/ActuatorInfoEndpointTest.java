package com.sentinelai.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Guards the actuator {@code info} endpoint documented in the README (P1-02/P1-03).
 *
 * <p>The application declares {@code info.app.*} metadata and exposes the {@code info}
 * endpoint, but Spring Boot does not contribute {@code info.*} properties unless
 * {@code management.info.env.enabled=true}. Without that flag the documented endpoint
 * returns {@code {}}. The test boots the default ({@code local}) context, but the info
 * endpoint never touches the datasource, so it runs without Docker.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class ActuatorInfoEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void infoEndpointExposesApplicationMetadata() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app.name").value("Sentinel AI"))
                .andExpect(jsonPath("$.app.description")
                        .value("Local-first incident management platform"));
    }
}
