package com.billpay.mockbillers;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The water (XML, slow) and broadband (own field names, rate limited, async) billers, and failure injection. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.profiles.active=demo", "mock.admin.secret=s3cret", "mock.water.latency-ms=50",
        "mock.broadband.callback-url=", "mock.broadband.callback-delay-ms=100", "mock.electricity.outage-rate=0"})
@AutoConfigureRestTestClient
class OtherBillersTests {

    @Autowired
    RestTestClient client;

    @Test
    void waterAnswersInXml() {
        String xml = client.get().uri("/water/bills?consumer=2000000001").header("X-Api-Key", "local-water-key")
                .exchange().expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_XML)
                .expectBody(String.class).returnResult().getResponseBody();

        assertThat(xml).contains("<consumer>2000000001</consumer>").contains("<amount currency=\"INR\">540.00</amount>")
                .contains("<status>DUE</status>");
    }

    @Test
    void waterRefusesXmlWithADoctype() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<payment><consumer>&x;</consumer><amount>1</amount><reference>r</reference></payment>";

        client.post().uri("/water/payments").header("X-Api-Key", "local-water-key")
                .contentType(MediaType.APPLICATION_XML).body(xxe)
                .exchange().expectStatus().isBadRequest();
    }

    @Test
    void broadbandUsesItsOwnFieldsAndConfirmsLater() throws InterruptedException {
        client.get().uri("/broadband/accounts/BB10000001/invoice").header("Authorization", "Bearer local-broadband-key")
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.outstanding.value").isEqualTo("799.00").jsonPath("$.state").isEqualTo("OPEN");

        client.post().uri("/broadband/payments").header("Authorization", "Bearer local-broadband-key")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"account_ref\":\"BB10000001\",\"amount\":{\"value\":\"799.00\"},\"merchant_ref\":\"pay-bb-1\"}")
                .exchange().expectStatus().isAccepted()
                .expectBody().jsonPath("$.state").isEqualTo("PENDING");

        Thread.sleep(Duration.ofMillis(400));
        client.get().uri("/broadband/payments?merchant_ref=pay-bb-1").header("Authorization", "Bearer local-broadband-key")
                .exchange().expectBody().jsonPath("$.state").isEqualTo("SUCCESS");
    }

    @Test
    void failureInjectionNeedsTheSecretAndTakesEffect() {
        client.post().uri("/admin/billers/electricity/behaviour").contentType(MediaType.APPLICATION_JSON)
                .body("{\"mode\":\"DOWN\",\"seconds\":60}").exchange().expectStatus().isUnauthorized();

        client.post().uri("/admin/billers/electricity/behaviour").header("X-Mock-Admin-Secret", "s3cret")
                .contentType(MediaType.APPLICATION_JSON).body("{\"mode\":\"DOWN\",\"seconds\":60}")
                .exchange().expectStatus().isOk();
        client.get().uri("/electricity/bills?consumer_number=1000000001").header("X-Api-Key", "local-electricity-key")
                .exchange().expectStatus().isEqualTo(503);

        client.delete().uri("/admin/billers/electricity/behaviour").header("X-Mock-Admin-Secret", "s3cret")
                .exchange().expectStatus().isOk();
        client.get().uri("/electricity/bills?consumer_number=1000000001").header("X-Api-Key", "local-electricity-key")
                .exchange().expectStatus().isOk();
    }
}
