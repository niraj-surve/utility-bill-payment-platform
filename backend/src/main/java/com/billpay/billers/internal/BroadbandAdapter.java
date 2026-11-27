package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import com.billpay.billers.FetchedBill;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adapter for the mock broadband company: its own field names, rate limited (429 counts as "not
 * processed", safe to retry), and payments that are only PENDING until a later callback. A pending
 * payment is reported as Unknown, which is exactly what it is until the biller confirms.
 */
class BroadbandAdapter implements BillerAdapter {

    static final String CODE = "MOCK_BROADBAND";
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private final RestClient http;

    BroadbandAdapter(BillerConnectionProperties.Connection connection) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(connection.readTimeout());
        this.http = RestClient.builder().baseUrl(connection.baseUrl()).requestFactory(requests)
                .defaultHeader("Authorization", "Bearer " + connection.apiKey()).build();
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public BillFetchResult fetchBill(String accountRef) {
        return http.get().uri("/accounts/{ref}/invoice", accountRef).accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (status == 404) {
                        return new BillFetchResult.ConsumerNotFound();
                    }
                    if (status == 429) {
                        throw new BillerNotProcessedException("Broadband rate limit");
                    }
                    if (status != 200) {
                        throw new BillerCallException("Broadband answered " + status);
                    }
                    JsonNode node = JSON.readTree(body);
                    LocalDate due = LocalDate.parse(node.get("due_on").asString());
                    boolean settled = "SETTLED".equals(node.get("state").asString());
                    return new BillFetchResult.Found(new FetchedBill(
                            node.get("invoice_id").asString(), LocalDate.parse(node.get("invoice_date").asString()), due,
                            new BigDecimal(node.get("outstanding").get("value").asString()).setScale(2),
                            settled ? FetchedBill.Status.PAID : due.isBefore(LocalDate.now()) ? FetchedBill.Status.OVERDUE
                                    : FetchedBill.Status.UNPAID,
                            !settled, body));
                });
    }

    @Override
    public BillerPayResult pay(String accountRef, BigDecimal amount, String reference) {
        return http.post().uri("/payments").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("account_ref", accountRef, "amount", Map.of("value", amount.toPlainString(), "currency", "INR"),
                        "merchant_ref", reference))
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 202) {
                        return new BillerPayResult.Unknown("PENDING_CALLBACK");   // confirmed later
                    }
                    if (status == 404) {
                        return new BillerPayResult.Rejected("ACCOUNT_NOT_FOUND");
                    }
                    if (status == 429 || status == 503 || status == 401) {
                        throw new BillerNotProcessedException("Broadband did not process: " + status);
                    }
                    throw new BillerCallException("Broadband answered " + status);
                });
    }

    @Override
    public BillerStatusResult status(String reference) {
        return http.get().uri(u -> u.path("/payments").queryParam("merchant_ref", reference).build())
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 404) {
                        return new BillerStatusResult.NotFound();
                    }
                    if (status != 200) {
                        throw new BillerCallException("Broadband status answered " + status);
                    }
                    JsonNode node = JSON.readTree(response.getBody().readAllBytes());
                    return switch (node.get("state").asString()) {
                        case "SUCCESS" -> new BillerStatusResult.Accepted(
                                new BigDecimal(node.get("amount").get("value").asString()).setScale(2), node.get("txn_id").asString());
                        case "FAILED" -> new BillerStatusResult.Rejected("FAILED");
                        default -> new BillerStatusResult.Pending("PENDING");
                    };
                });
    }
}
