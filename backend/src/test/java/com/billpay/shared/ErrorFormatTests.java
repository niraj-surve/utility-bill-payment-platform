package com.billpay.shared;

import com.billpay.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Every error, whether raised by our code, Spring MVC or Spring Security, uses the same problem format. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class ErrorFormatTests {

    @Autowired
    RestTestClient client;

    @Test
    void requestWithoutATokenIsAProblemWithCodeAndTraceId() {
        // Unknown and protected paths look the same to an anonymous caller: 401, not 404.
        client.get().uri("/api/v1/does-not-exist").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists("X-Trace-Id")
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.code").isEqualTo("UNAUTHENTICATED")
                .jsonPath("$.type").isEqualTo("urn:billpay:problem:unauthenticated")
                .jsonPath("$.trace_id").isNotEmpty();
    }

    @Test
    void frameworkErrorsGetTheSameFormat() {
        client.get().uri("/api/v1/auth/register").exchange()   // register only accepts POST
                .expectStatus().isEqualTo(405)
                .expectBody()
                .jsonPath("$.code").isEqualTo("METHOD_NOT_ALLOWED")
                .jsonPath("$.trace_id").isNotEmpty();
    }

    @Test
    void malformedJsonIsAValidationError() {
        client.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{not json")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }
}
