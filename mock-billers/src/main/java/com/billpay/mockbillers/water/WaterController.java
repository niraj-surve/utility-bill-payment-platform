package com.billpay.mockbillers.water;

import com.billpay.mockbillers.admin.Behaviours;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.w3c.dom.Document;

/**
 * The mock water board (FR-MB-1): XML over HTTP and slow (about 1.5 s per answer). Payments are
 * stored by reference like the other billers (FR-MB-3).
 */
@RestController
@RequestMapping(value = "/water", produces = MediaType.APPLICATION_XML_VALUE)
class WaterController {

    static final String NAME = "water";

    private final WaterBilling billing;
    private final Behaviours behaviours;
    private final String apiKey;
    private final long latencyMillis;

    WaterController(WaterBilling billing, Behaviours behaviours, @Value("${mock.water.api-key}") String apiKey,
            @Value("${mock.water.latency-ms:1500}") long latencyMillis) {
        this.billing = billing;
        this.behaviours = behaviours;
        this.apiKey = apiKey;
        this.latencyMillis = latencyMillis;
    }

    @GetMapping("/bills")
    ResponseEntity<String> bill(@RequestHeader(name = "X-Api-Key", required = false) String key,
            @RequestParam(name = "consumer", required = false) String consumer) {
        ResponseEntity<String> refused = guard(key);
        if (refused != null) {
            return refused;
        }
        return billing.bill(consumer == null ? "" : consumer)
                .map(b -> ResponseEntity.ok("""
                        <?xml version="1.0" encoding="UTF-8"?>
                        <bill>
                          <consumer>%s</consumer><name>%s</name><billNumber>%s</billNumber>
                          <issued>%s</issued><due>%s</due><amount currency="INR">%s</amount>
                          <status>%s</status><asOf>%s</asOf>
                        </bill>""".formatted(xml(b.consumer()), xml(b.name()), xml(b.billNumber()), b.issued(), b.due(),
                        b.amount().toPlainString(), b.status(), b.asOf())))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "UNKNOWN_CONSUMER"));
    }

    @PostMapping(value = "/payments", consumes = MediaType.APPLICATION_XML_VALUE)
    ResponseEntity<String> pay(@RequestHeader(name = "X-Api-Key", required = false) String key, @RequestBody String body) {
        ResponseEntity<String> refused = guard(key);
        if (refused != null) {
            return refused;
        }
        Behaviours.Mode mode = behaviours.current(NAME);
        if (mode == Behaviours.Mode.REJECT) {
            return error(HttpStatus.UNPROCESSABLE_CONTENT, "REJECTED");
        }
        Document doc;
        try {
            doc = parse(body);
        } catch (Exception e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_XML");
        }
        String consumer = text(doc, "consumer");
        String reference = text(doc, "reference");
        BigDecimal amount = new BigDecimal(text(doc, "amount"));
        if (mode == Behaviours.Mode.DUPLICATE_REFERENCE && billing.payment(reference).isPresent()) {
            return error(HttpStatus.CONFLICT, "DUPLICATE_REFERENCE");
        }
        WaterBilling.Outcome outcome = billing.pay(consumer, amount, reference);
        if (mode == Behaviours.Mode.TIMEOUT_AFTER_ACCEPT) {
            Behaviours.stall();
        }
        return switch (outcome) {
            case WaterBilling.Outcome.Paid paid -> ResponseEntity.ok(receipt(paid.payment()));
            case WaterBilling.Outcome.Refused r -> error(
                    "UNKNOWN_CONSUMER".equals(r.code()) ? HttpStatus.NOT_FOUND : HttpStatus.UNPROCESSABLE_CONTENT, r.code());
        };
    }

    @GetMapping("/payments/{reference}")
    ResponseEntity<String> payment(@RequestHeader(name = "X-Api-Key", required = false) String key, @PathVariable String reference) {
        ResponseEntity<String> refused = guard(key);
        if (refused != null) {
            return refused;
        }
        return billing.payment(reference).map(p -> ResponseEntity.ok(receipt(p)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "NO_SUCH_PAYMENT"));
    }

    /** API key, slowness, and the injected misbehaviours shared by every route. */
    private ResponseEntity<String> guard(String key) {
        if (key == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), apiKey.getBytes(StandardCharsets.UTF_8))) {
            return error(HttpStatus.UNAUTHORIZED, "BAD_KEY");
        }
        Behaviours.Mode mode = behaviours.current(NAME);
        if (mode == Behaviours.Mode.DOWN) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "MAINTENANCE");
        }
        if (mode == Behaviours.Mode.TIMEOUT) {
            Behaviours.stall();
            return error(HttpStatus.GATEWAY_TIMEOUT, "TIMEOUT");
        }
        sleep(latencyMillis);   // the water board is slow, always
        return null;
    }

    private static String receipt(WaterBilling.Payment p) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <receipt><reference>%s</reference><receiptNumber>%s</receiptNumber><amount>%s</amount><status>OK</status></receipt>"""
                .formatted(xml(p.reference()), p.receiptNumber(), p.amount().toPlainString());
    }

    private static ResponseEntity<String> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_XML)
                .body("<?xml version=\"1.0\" encoding=\"UTF-8\"?><error><code>" + code + "</code></error>");
    }

    /** DTDs off: an XML parser that follows external entities can be tricked into reading files (XXE). */
    static Document parse(String body) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static String text(Document doc, String tag) {
        return doc.getElementsByTagName(tag).item(0).getTextContent().strip();
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
