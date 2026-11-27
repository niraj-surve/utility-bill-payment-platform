import { PaymentState } from 'api-client';
import { BannerKind } from 'ui';

/**
 * The reassurance text for each state (UI/UX Design: Status wording). Rules: no state names, no
 * error codes, no blame; always say whether money left the account and whether to do anything.
 */
export const STATUS_COPY: Record<PaymentState, { kind: BannerKind; text: string; final: boolean }> = {
  INITIATED: { kind: 'info', text: 'Complete the payment in the payment window.', final: false },
  GATEWAY_PAID: { kind: 'info', text: 'We have your payment and are paying your biller now. No action needed.', final: false },
  BILLER_CONFIRMED: { kind: 'info', text: 'Your biller has accepted the payment. Almost done.', final: false },
  COMPLETED: { kind: 'success', text: 'Your bill is paid. Your receipt is ready.', final: true },
  BILLER_UNKNOWN: {
    kind: 'warning',
    text: 'Your money is safe. This can take a few minutes. You do not need to pay again.',
    final: false,
  },
  REFUND_PENDING: { kind: 'warning', text: 'We could not complete this payment. Your refund has started.', final: false },
  REFUNDED: { kind: 'info', text: 'Your money is back with your bank; timing depends on the bank.', final: true },
  FAILED: { kind: 'error', text: 'You were not charged. You can try again.', final: true },
  MANUAL_REVIEW: { kind: 'warning', text: 'We will update you by email. No need to pay again.', final: false },
};
