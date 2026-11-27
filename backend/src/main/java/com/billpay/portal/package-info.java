/**
 * Entry layer: biller user API: collections, failed payments, settlement CSV and disputes. Read models only; the biller always comes from the signed-in user.
 * <p>
 * Other modules may use only the types in this package (the module's public API).
 * Anything under an {@code internal} sub-package is private to this module, and
 * Spring Modulith fails the build if another module reaches into it.
 */
package com.billpay.portal;
