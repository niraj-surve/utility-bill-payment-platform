package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import com.billpay.billers.FetchedBill;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** Adapter for the mock water board: XML over HTTP, slow. */
class WaterAdapter implements BillerAdapter {

    static final String CODE = "MOCK_WATER";

    private final RestClient http;
    private final String apiKey;

    WaterAdapter(BillerConnectionProperties.Connection connection) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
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
        return http.get().uri(u -> u.path("/bills").queryParam("consumer", consumerNumber).build())
                .header("X-Api-Key", apiKey).accept(MediaType.APPLICATION_XML)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (status == 404) {
                        return new BillFetchResult.ConsumerNotFound();
                    }
                    if (status != 200) {
                        throw new BillerCallException("Water board answered " + status);
                    }
                    try {
                        Element bill = parse(body).getDocumentElement();
                        String billStatus = text(bill, "status");
                        return new BillFetchResult.Found(new FetchedBill(
                                text(bill, "billNumber"), LocalDate.parse(text(bill, "issued")), LocalDate.parse(text(bill, "due")),
                                new BigDecimal(text(bill, "amount")).setScale(2),
                                switch (billStatus) {
                                    case "PAID" -> FetchedBill.Status.PAID;
                                    case "OVERDUE" -> FetchedBill.Status.OVERDUE;
                                    default -> FetchedBill.Status.UNPAID;
                                },
                                !"PAID".equals(billStatus), body));
                    } catch (Exception e) {
                        throw new BillerCallException("Water board sent a bill we cannot read: " + e.getMessage());
                    }
                });
    }

    @Override
    public BillerPayResult pay(String consumerNumber, BigDecimal amount, String reference) {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><payment><consumer>%s</consumer><amount>%s</amount><reference>%s</reference></payment>"
                .formatted(consumerNumber, amount.toPlainString(), reference);
        return http.post().uri("/payments").header("X-Api-Key", apiKey)
                .contentType(MediaType.APPLICATION_XML).accept(MediaType.APPLICATION_XML).body(xml)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    String code = errorCode(body);
                    if (status == 200) {
                        return new BillerPayResult.Accepted(textOrThrow(body, "receiptNumber"));
                    }
                    if ((status == 404 || status == 422) && code != null) {
                        return new BillerPayResult.Rejected(code);
                    }
                    if (status == 503 || status == 401) {
                        throw new BillerNotProcessedException("Water board did not process: " + status + " " + code);
                    }
                    throw new BillerCallException("Water board answered " + status + " " + code);   // 409 duplicate, 504 ...
                });
    }

    @Override
    public BillerStatusResult status(String reference) {
        return http.get().uri("/payments/{ref}", reference).header("X-Api-Key", apiKey).accept(MediaType.APPLICATION_XML)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (status == 200) {
                        return new BillerStatusResult.Accepted(new BigDecimal(textOrThrow(body, "amount")).setScale(2),
                                textOrThrow(body, "receiptNumber"));
                    }
                    if (status == 404) {
                        return new BillerStatusResult.NotFound();
                    }
                    throw new BillerCallException("Water board status answered " + status);
                });
    }

    /** DTDs off, so a hostile answer cannot make the parser read local files (XXE). */
    static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String text(Element parent, String tag) {
        return parent.getElementsByTagName(tag).item(0).getTextContent().strip();
    }

    private static String textOrThrow(String xml, String tag) {
        try {
            return text(parse(xml).getDocumentElement(), tag);
        } catch (Exception e) {
            throw new BillerCallException("Unreadable answer from the water board");
        }
    }

    private static String errorCode(String xml) {
        try {
            return text(parse(xml).getDocumentElement(), "code");
        } catch (Exception e) {
            return null;
        }
    }
}
