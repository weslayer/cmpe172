package com.cmpe172.rental.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

// Nothing listens on port 1, so every cache call fails; the listing must still come back from Postgres.
@SpringBootTest(properties = "spring.data.redis.port=1")
@AutoConfigureMockMvc
class CacheDownIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void slotsAreServedFromTheDatabaseWhenRedisIsDown() throws Exception {
        mvc.perform(get("/api/slots"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }
}
