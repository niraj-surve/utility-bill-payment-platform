package com.billpay.payments.internal;

import com.billpay.shared.Ids;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payments.gateway_order: the Razorpay order behind each payment. */
@Repository
class GatewayOrderRepository {

    record GatewayOrder(UUID id, UUID paymentId, String razorpayOrderId, long amountPaise, String status,
            String razorpayPaymentId) {
    }

    private final JdbcClient jdbc;

    GatewayOrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID paymentId, String razorpayOrderId, long amountPaise) {
        jdbc.sql("""
                INSERT INTO payments.gateway_order (id, payment_id, razorpay_order_id, amount_paise, status)
                VALUES (:id, :paymentId, :orderId, :paise, 'CREATED')
                """)
                .param("id", Ids.newId()).param("paymentId", paymentId)
                .param("orderId", razorpayOrderId).param("paise", amountPaise)
                .update();
    }

    Optional<GatewayOrder> findByPayment(UUID paymentId) {
        return find("payment_id = :value", paymentId);
    }

    Optional<GatewayOrder> findByOrderId(String razorpayOrderId) {
        return find("razorpay_order_id = :value", razorpayOrderId);
    }

    void markStatus(String razorpayOrderId, String status, String razorpayPaymentId) {
        jdbc.sql("""
                UPDATE payments.gateway_order
                SET status = :status, razorpay_payment_id = COALESCE(:paymentId, razorpay_payment_id), updated_at = now()
                WHERE razorpay_order_id = :orderId
                """)
                .param("status", status).param("paymentId", razorpayPaymentId).param("orderId", razorpayOrderId)
                .update();
    }

    void recordCheckoutPayment(UUID paymentId, String razorpayPaymentId) {
        jdbc.sql("""
                UPDATE payments.gateway_order SET razorpay_payment_id = :rp, updated_at = now()
                WHERE payment_id = :paymentId AND razorpay_payment_id IS NULL
                """)
                .param("rp", razorpayPaymentId).param("paymentId", paymentId).update();
    }

    private Optional<GatewayOrder> find(String where, Object value) {
        return jdbc.sql("""
                SELECT id, payment_id, razorpay_order_id, amount_paise, status, razorpay_payment_id
                FROM payments.gateway_order WHERE """ + " " + where + " ORDER BY created_at DESC LIMIT 1")
                .param("value", value)
                .query((rs, n) -> new GatewayOrder(rs.getObject("id", UUID.class), rs.getObject("payment_id", UUID.class),
                        rs.getString("razorpay_order_id"), rs.getLong("amount_paise"), rs.getString("status"),
                        rs.getString("razorpay_payment_id")))
                .optional();
    }
}
