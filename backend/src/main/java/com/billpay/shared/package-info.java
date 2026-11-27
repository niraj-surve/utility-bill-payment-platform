/**
 * Foundation (shared kernel) layer: Money type, ids, the error model, the outbox writer and the processed-event guard. Every module may use it.
 * <p>
 * Other modules may use only the types in this package (the module's public API).
 * Anything under an {@code internal} sub-package is private to this module, and
 * Spring Modulith fails the build if another module reaches into it.
 */
package com.billpay.shared;
