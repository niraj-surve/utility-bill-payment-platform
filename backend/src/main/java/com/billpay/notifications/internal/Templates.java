package com.billpay.notifications.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * The fixed wording of every message (UI/UX Design: Status wording rules): no state names, no
 * error codes, no blame; always whether money moved and whether the customer needs to act.
 */
final class Templates {

    record Message(String title, String body, String link) {
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private Templates() {
    }

    static Message render(String template, Map<String, String> v) {
        return switch (template) {
            case "PAYMENT_COMPLETED" -> new Message("Your bill is paid",
                    "We paid " + rupees(v.get("amount")) + " to " + v.get("biller_name") + ". You were charged "
                            + rupees(v.get("total")) + " including the " + rupees(v.get("fee")) + " fee. Your receipt is ready.",
                    "/payments/" + v.get("payment_id"));
            case "PAYMENT_FAILED" -> new Message("Your payment did not go through",
                    "You were not charged for your " + v.get("biller_name") + " bill. You can try again any time.",
                    "/payments/" + v.get("payment_id"));
            case "PAYMENT_REFUND_REQUESTED" -> new Message("Your refund is on its way",
                    "We could not complete your " + v.get("biller_name") + " payment, so we started a refund of "
                            + rupees(v.get("total")) + ". You do not need to do anything.",
                    "/payments/" + v.get("payment_id"));
            case "PAYMENT_REFUNDED" -> new Message("Your refund is complete",
                    rupees(v.get("total")) + " is back with your bank. When it shows in your account depends on your bank.",
                    "/payments/" + v.get("payment_id"));
            case "PAYMENT_MANUAL_REVIEW" -> new Message("We are checking your payment",
                    "Our team is checking your " + v.get("biller_name") + " payment and will update you by email. "
                            + "Your money is safe. Please do not pay again.",
                    "/payments/" + v.get("payment_id"));
            case "REMINDER_DUE_IN_3_DAYS" -> new Message("Bill due in 3 days",
                    "Your " + v.get("biller_name") + " bill of " + rupees(v.get("amount")) + " is due on " + date(v.get("due_date")) + ".",
                    "/pay/" + v.get("bill_id"));
            case "REMINDER_DUE_TODAY" -> new Message("Bill due today",
                    "Your " + v.get("biller_name") + " bill of " + rupees(v.get("amount")) + " is due today.",
                    "/pay/" + v.get("bill_id"));
            case "REMINDER_OVERDUE" -> new Message("Bill overdue",
                    "Your " + v.get("biller_name") + " bill of " + rupees(v.get("amount")) + " was due on "
                            + date(v.get("due_date")) + ". Pay now to avoid late charges.",
                    "/pay/" + v.get("bill_id"));
            case "DISPUTE_REPLY" -> new Message("New reply on your dispute",
                    "There is a new reply on your dispute. Open it to read and respond.", "/disputes/" + v.get("dispute_id"));
            case "DISPUTE_RESOLVED" -> new Message("Your dispute is closed",
                    "Your dispute was " + ("REJECTED".equals(v.get("status")) ? "closed without a change" : "resolved") + ": "
                            + v.get("resolution"), "/disputes/" + v.get("dispute_id"));
            default -> throw new IllegalArgumentException("Unknown template " + template);
        };
    }

    /** "184500.00" becomes "₹1,84,500.00": Indian grouping, from the text, never via a double. */
    static String rupees(String amount) {
        String plain = new BigDecimal(amount).setScale(2).toPlainString();
        String rupees = plain.substring(0, plain.indexOf('.'));
        String paise = plain.substring(plain.indexOf('.'));
        String lastThree = rupees.length() > 3 ? rupees.substring(rupees.length() - 3) : rupees;
        String rest = rupees.length() > 3 ? rupees.substring(0, rupees.length() - 3) : "";
        String grouped = rest.isEmpty() ? lastThree : rest.replaceAll("\\B(?=(\\d{2})+$)", ",") + "," + lastThree;
        return "₹" + grouped + paise;
    }

    private static String date(String isoDate) {
        return DATE.format(LocalDate.parse(isoDate));
    }
}
