package com.stoploss.monitor.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.stoploss.monitor.support.JwtTestSupport;

/**
 * Client mistakes get a 4xx, not a 500 (they used to hit the catch-all handler),
 * and brokers can't read actuator internals.
 */
@SpringBootTest
@Import(JwtTestSupport.class)
class ClientErrorStatusTest {

    @Autowired WebApplicationContext ctx;
    @Autowired JwtTestSupport jwt;

    private MockMvc mvc;
    private String analyst;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        analyst = jwt.bearerFor("analyst@example.test");
    }

    @Test
    void malformedJsonAtLoginIs400() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{bad"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void nonNumericGroupIdIs400() throws Exception {
        mvc.perform(get("/api/groups/abc/alerts").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingRequiredParameterIs400() throws Exception {
        mvc.perform(get("/api/groups/1/spend").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownApiPathIs404() throws Exception {
        mvc.perform(get("/api/nope").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadWithoutFilePartIs400() throws Exception {
        mvc.perform(multipart("/api/groups/1/claim-files")
                        .file(new MockMultipartFile("notfile", "x.csv", "text/csv", new byte[] {1}))
                        .header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isBadRequest());
    }

    @Test
    void wrongHttpMethodIs405() throws Exception {
        mvc.perform(get("/api/alerts/1/acknowledge").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void acknowledgeWithoutBodyIs400() throws Exception {
        mvc.perform(post("/api/alerts/1/acknowledge").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isBadRequest());
    }

    @Test
    void brokerCannotReadActuatorMetricsOrInfo() throws Exception {
        String broker = jwt.bearerFor("broker.a@example.test");
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, broker))
                .andExpect(status().isNotFound());
        mvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, broker))
                .andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
