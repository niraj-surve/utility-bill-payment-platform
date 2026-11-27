package com.billpay.billers;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestcontainersConfiguration;
import com.billpay.scheduler.Jobs;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The broadband callback: verified by HMAC, and only ever a "check now" for the waiting status job. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "billpay.jobs.enabled=false")
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BillerCallbackTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Jobs jobs;

    @Test
    void aSignedCallbackRunsTheStatusCheckNow() throws Exception {
        String reference = UUID.randomUUID().toString();
        jobs.schedule("BILLER_STATUS_CHECK", "biller-status:" + reference, Map.of("payment_id", reference),
                Instant.now().plusSeconds(3600), 20);
        byte[] body = ("{\"merchant_ref\":\"" + reference + "\",\"state\":\"SUCCESS\"}").getBytes(StandardCharsets.UTF_8);

        client.post().uri("/api/v1/webhooks/billers/broadband")
                .header("X-Broadband-Signature", sign(body, "local-broadband-callback-secret"))
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange().expectStatus().isOk();

        OffsetDateTime runAt = jdbc.sql("SELECT run_at FROM scheduler.job WHERE dedupe_key = :k")
                .param("k", "biller-status:" + reference).query(OffsetDateTime.class).single();
        assertThat(runAt.toInstant()).isBefore(Instant.now().plusSeconds(5));
    }

    @Test
    void aForgedCallbackIsRefused() throws Exception {
        byte[] body = "{\"merchant_ref\":\"x\",\"state\":\"SUCCESS\"}".getBytes(StandardCharsets.UTF_8);

        client.post().uri("/api/v1/webhooks/billers/broadband")
                .header("X-Broadband-Signature", sign(body, "wrong-secret"))
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_WEBHOOK_SIGNATURE");
    }

    private static String sign(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body));
    }
}
