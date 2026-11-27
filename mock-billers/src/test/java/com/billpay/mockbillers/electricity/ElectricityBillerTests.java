package com.billpay.mockbillers.electricity;

import java.time.LocalDate;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.client.RestTestClient;

class ElectricityBillerTests {

    static final String KEY = "test-key";

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"mock.electricity.api-key=" + KEY, "mock.electricity.outage-rate=0"})
    @AutoConfigureRestTestClient
    class WhenHealthy {

        @Autowired
        RestTestClient client;

        @Test
        void returnsTheCurrentBillInItsOwnFormat() {
            client.get().uri("/electricity/bills?consumer_number=1000000001")
                    .header("X-Api-Key", KEY)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.consumerNo").isEqualTo("1000000001")
                    .jsonPath("$.customerName").isEqualTo("Asha Rao")
                    .jsonPath("$.amountDue").isEqualTo(1845.00)
                    .jsonPath("$.dueDate").isEqualTo(LocalDate.now().plusDays(10).toString())
                    .jsonPath("$.status").isEqualTo("UNPAID")
                    .jsonPath("$.payable").isEqualTo(true)
                    .jsonPath("$.billNo").value(String.class, billNo -> billNo.startsWith("EB-"));
        }

        @Test
        void refusesAMissingOrWrongApiKey() {
            client.get().uri("/electricity/bills?consumer_number=1000000001")
                    .exchange()
                    .expectStatus().isUnauthorized();
            client.get().uri("/electricity/bills?consumer_number=1000000001")
                    .header("X-Api-Key", "wrong")
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectBody().jsonPath("$.errorCode").isEqualTo("INVALID_API_KEY");
        }

        @Test
        void unknownConsumerIsNotFound() {
            client.get().uri("/electricity/bills?consumer_number=9999999999")
                    .header("X-Api-Key", KEY)
                    .exchange()
                    .expectStatus().isNotFound()
                    .expectBody().jsonPath("$.errorCode").isEqualTo("CONSUMER_NOT_FOUND");
        }

        @Test
        void malformedConsumerNumberIsRejected() {
            client.get().uri("/electricity/bills?consumer_number=12ab")
                    .header("X-Api-Key", KEY)
                    .exchange()
                    .expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.errorCode").isEqualTo("INVALID_CONSUMER_NUMBER");
        }

        @Test
        void aPaidBillIsNotPayable() {
            client.get().uri("/electricity/bills?consumer_number=1000000003")
                    .header("X-Api-Key", KEY)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody()
                    .jsonPath("$.status").isEqualTo("PAID")
                    .jsonPath("$.payable").isEqualTo(false);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"mock.electricity.api-key=" + KEY, "mock.electricity.outage-rate=1"})
    @AutoConfigureRestTestClient
    class WhenHavingABadMoment {

        @Autowired
        RestTestClient client;

        @Test
        void answers503() {
            client.get().uri("/electricity/bills?consumer_number=1000000001")
                    .header("X-Api-Key", KEY)
                    .exchange()
                    .expectStatus().isEqualTo(503)
                    .expectBody().jsonPath("$.errorCode").isEqualTo("TEMPORARILY_UNAVAILABLE");
        }
    }
}
