/**
 * Adapter layer: biller registry, biller health and the three mock-biller adapters behind BillerClient.
 * <p>
 * Other modules may use only the types in this package (the module's public API).
 * Anything under an {@code internal} sub-package is private to this module, and
 * Spring Modulith fails the build if another module reaches into it.
 */
package com.billpay.billers;
