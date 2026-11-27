import { HttpErrorResponse } from '@angular/common/http';
import { Problem } from '../generated';

/** What a screen needs from a failed request: a friendly message, field errors and the trace id. */
export interface FriendlyError {
  code: string;
  message: string;
  fieldErrors: Record<string, string>;
  traceId?: string;
}

/**
 * One shared map from the API's stable error codes to the words customers see (UI/UX Design:
 * Forms). Screens switch on the code, never on the server's text. No blame, no jargon.
 */
const MESSAGES: Record<string, string> = {
  INVALID_CREDENTIALS: 'The email or password is not right. Please try again.',
  ACCOUNT_LOCKED: 'Too many attempts. For your safety, sign-in is paused for a while. Please try again later.',
  RATE_LIMITED: 'That was a lot of requests in a short time. Please wait a moment and try again.',
  EMAIL_ALREADY_REGISTERED: 'An account with this email already exists. Sign in instead.',
  VALIDATION_FAILED: 'Some details need a second look. Check the highlighted fields.',
  ACCOUNT_ALREADY_LINKED: 'You have already linked this account.',
  CONSUMER_NOT_FOUND: 'The biller does not recognise this consumer number. Check it on your paper bill.',
  BILLER_UNAVAILABLE: 'This biller is not responding right now. Please try again in a few minutes.',
  NOT_FOUND: 'We could not find that. It may have been removed.',
  BILL_ALREADY_PAID: 'This bill is already paid, or a payment for it is in progress. Check My payments.',
  BILL_NOT_PAYABLE: 'Your biller is not accepting online payment for this bill right now. Please contact them.',
  AMOUNT_NOT_BILL_AMOUNT: 'The amount must be the full bill amount. Partial payments are not possible.',
  GATEWAY_UNAVAILABLE: 'We could not reach our payment partner. You were not charged. Please try again.',
  RECEIPT_NOT_READY: 'Your receipt will be ready as soon as the payment completes.',
  IDEMPOTENCY_KEY_REUSED: 'Something got mixed up with this payment. Please go back and start again.',
  FORBIDDEN: 'This area is not available for your account.',
  UNAUTHENTICATED: 'Please sign in again to continue.',
  NETWORK: 'We could not reach BillPay. Check your connection and try again.',
};

const FALLBACK = 'Something went wrong on our side. Please try again.';

export function friendlyError(error: unknown): FriendlyError {
  if (!(error instanceof HttpErrorResponse)) {
    return { code: 'UNKNOWN', message: FALLBACK, fieldErrors: {} };
  }
  if (error.status === 0) {
    return { code: 'NETWORK', message: MESSAGES['NETWORK'], fieldErrors: {} };
  }
  const problem = error.error as Partial<Problem> | null;
  const code = problem?.code ?? 'UNKNOWN';
  const fieldErrors: Record<string, string> = {};
  for (const violation of problem?.errors ?? []) {
    fieldErrors[violation.field] = violation.message;
  }
  return {
    code,
    message: MESSAGES[code] ?? problem?.detail ?? FALLBACK,
    fieldErrors,
    traceId: problem?.trace_id,
  };
}
