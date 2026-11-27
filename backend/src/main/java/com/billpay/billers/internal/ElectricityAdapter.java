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
 * Adapter for the mock electricity biller: JSON over REST with an X-Api-Key header.
 * <p>
 * Its fields are translated one by one (consumerNo, billNo, amountDue, ...), because a real
 * biller's names are its own. Amounts are read as exact decimals: the JSON parser is told to
 * use BigDecimal, so 1845.00 never passes through a double.
 */
class ElectricityAdapter implements BillerAdapter {

    static final String CODE = "MOCK_ELECTRICITY";

    /** Its own parser: the app-wide one expects snake_case, the biller sends camelCase. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final RestClient http;
    private final String apiKey;

    ElectricityAdapter(BillerConnectionProperties.Connection connection) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(connection.readTimeout());
        this.http = RestClient.builder().baseUrl(connection.baseUrl()).requestFactory(requests).build();
        this.apiKey = connection.apiKey();
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public BillFetchResult fetchBill(String consumerNumber) {
        return http.get()
                .uri(uri -> uri.path("/bills").queryParam("consumer_number", consumerNumber).build())
                .header("X-Api-Key", apiKey)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    return switch (status) {
                        case 200 -> new BillFetchResult.Found(toBill(body));
                        // Unknown or malformed number: the biller gave a definite "no such consumer".
                        case 404, 400 -> new BillFetchResult.ConsumerNotFound();
                        // 401 (our key is wrong), 503, anything else: a failure the breaker should count.
                        default -> throw new BillerCallException("Electricity biller answered " + status);
                    };
                });
    }

    /**
     * POST /payments with our payment id as reference. A 4xx with a reason is a definite refusal;
     * "busy" (503 TEMPORARILY_UNAVAILABLE) and a refused key mean nothing was processed; anything
     * else is thrown, so the executor reports Unknown.
     */
    @Override
    public BillerPayResult pay(String consumerNumber, BigDecimal amount, String reference) {
        return http.post()
                .uri("/payments")
                .header("X-Api-Key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("consumerNo", consumerNumber, "amount", amount, "reference", reference))
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    JsonNode body = readOrNull(response.getBody().readAllBytes());
                    String code = body == null ? "" : body.path("errorCode").asString("");
                    if (status == 200 && body != null && "ACCEPTED".equals(body.path("status").asString(""))) {
                        return new BillerPayResult.Accepted(body.path("receiptNo").asString());
                    }
                    if ((status == 404 || status == 409 || status == 422) && !code.isEmpty()) {
                        return new BillerPayResult.Rejected(code);
                    }
                    if ((status == 503 && "TEMPORARILY_UNAVAILABLE".equals(code)) || status == 401) {
                        throw new BillerNotProcessedException("Electricity biller did not process: " + status + " " + code);
                    }
                    throw new BillerCallException("Electricity biller answered " + status + " " + code);
                });
    }

    /** GET /payments/{reference}: what happened to our payment. */
    @Override
    public BillerStatusResult status(String reference) {
        return http.get()
                .uri("/payments/{reference}", reference)
                .header("X-Api-Key", apiKey)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    JsonNode body = readOrNull(response.getBody().readAllBytes());
                    if (status == 200 && body != null && "ACCEPTED".equals(body.path("status").asString(""))) {
                        return new BillerStatusResult.Accepted(money(body.path("amount").decimalValue()),
                                body.path("receiptNo").asString());
                    }
                    if (status == 404) {
                        return new BillerStatusResult.NotFound();
                    }
                    throw new BillerCallException("Electricity biller status answered " + status);
                });
    }

    private static JsonNode readOrNull(byte[] bytes) {
        try {
            return bytes.length == 0 ? null : JSON.readTree(bytes);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static FetchedBill toBill(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            return new FetchedBill(
                    required(node, "billNo").asString(),
                    LocalDate.parse(required(node, "billDate").asString()),
                    LocalDate.parse(required(node, "dueDate").asString()),
                    money(required(node, "amountDue").decimalValue()),
                    FetchedBill.Status.valueOf(required(node, "status").asString()),
                    required(node, "payable").asBoolean(),
                    body);
        } catch (RuntimeException e) {
            throw new BillerCallException("Electricity biller sent a bill we cannot read: " + e.getMessage());
        }
    }

    private static JsonNode required(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException("missing " + field);
        }
        return value;
    }

    /** Rupees with at most two decimals (1845 becomes 1845.00); more decimals is a bad answer. */
    private static BigDecimal money(BigDecimal amount) {
        if (amount.scale() > 2 || amount.signum() < 0) {
            throw new IllegalArgumentException("invalid amount " + amount);
        }
        return amount.setScale(2);
    }
}
