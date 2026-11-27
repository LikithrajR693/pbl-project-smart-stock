package com.smartstock.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * All invoice arithmetic in one place, with no framework dependencies so it can be
 * tested on its own. Every amount has exactly 2 decimals (HALF_UP rounding).
 *
 * Rules (they match the CHECK constraints on sales_invoices / sales_invoice_items):
 *   line gross   = round(quantity x unitPrice)
 *   subtotal     = sum of line gross                      (before any discount)
 *   discount     = sum of line discounts + bill discount
 *   taxable      = subtotal - discount
 *   tax          = round(taxable x taxRate / 100)         (tax is added on top)
 *   total        = subtotal - discount + tax
 *
 * The bill-level discount is spread over the lines in proportion to what each line is
 * worth after its own discount. The share is stored on the line, so the line totals add
 * up exactly to (subtotal - discount). This keeps product-level profit figures correct.
 */
public final class InvoiceCalculator {

    /** Largest amount the database columns can hold (DECIMAL(14,2)). */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");

    private static final BigDecimal CENT = new BigDecimal("0.01");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private InvoiceCalculator() {
    }

    /** One requested line. lineDiscount may be null (= no discount). */
    public record LineInput(BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineDiscount) {
    }

    /**
     * Calculated line. discount = own discount + share of the bill discount.
     * lineTotal = gross - discount.
     */
    public record LineResult(BigDecimal gross, BigDecimal discount, BigDecimal lineTotal) {
    }

    public record Totals(
            List<LineResult> lines,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal tax,
            BigDecimal total) {
    }

    /**
     * @param billDiscount   discount on the whole bill, or null for none
     * @param taxRatePercent store tax rate (0 to 100), or null for none
     * @throws IllegalArgumentException with a user-readable message if the input is invalid
     *                                  (a discount larger than what it applies to, amounts too large ...)
     */
    public static Totals calculate(List<LineInput> inputs, BigDecimal billDiscount, BigDecimal taxRatePercent) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("An invoice needs at least one item");
        }
        int n = inputs.size();
        BigDecimal[] gross = new BigDecimal[n];
        BigDecimal[] own = new BigDecimal[n];
        BigDecimal[] net = new BigDecimal[n];

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal netSum = BigDecimal.ZERO;
        BigDecimal ownSum = BigDecimal.ZERO;

        for (int i = 0; i < n; i++) {
            LineInput in = inputs.get(i);
            gross[i] = in.quantity().multiply(in.unitPrice()).setScale(2, RoundingMode.HALF_UP);
            own[i] = money(in.lineDiscount());
            if (own[i].compareTo(gross[i]) > 0) {
                throw new IllegalArgumentException("Item " + (i + 1) + ": discount is larger than the line amount");
            }
            net[i] = gross[i].subtract(own[i]);
            subtotal = subtotal.add(gross[i]);
            netSum = netSum.add(net[i]);
            ownSum = ownSum.add(own[i]);
        }
        if (subtotal.compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("Invoice amount is too large");
        }

        BigDecimal bill = money(billDiscount);
        if (bill.compareTo(netSum) > 0) {
            throw new IllegalArgumentException("Discount is larger than the invoice amount");
        }

        BigDecimal[] share = allocate(bill, net, netSum);

        List<LineResult> lines = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            BigDecimal discount = own[i].add(share[i]);
            lines.add(new LineResult(gross[i], discount, gross[i].subtract(discount)));
        }

        BigDecimal discount = ownSum.add(bill);
        BigDecimal taxable = subtotal.subtract(discount);
        BigDecimal rate = taxRatePercent == null ? BigDecimal.ZERO : taxRatePercent;
        BigDecimal tax = taxable.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal total = taxable.add(tax);
        if (total.compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("Invoice amount is too large");
        }
        return new Totals(List.copyOf(lines), subtotal, discount, tax, total);
    }

    /**
     * Splits {@code amount} over the lines in proportion to {@code weights}. The shares always
     * add up to exactly {@code amount}, and no share exceeds its line's weight.
     */
    private static BigDecimal[] allocate(BigDecimal amount, BigDecimal[] weights, BigDecimal weightSum) {
        int n = weights.length;
        BigDecimal[] share = new BigDecimal[n];
        for (int i = 0; i < n; i++) {
            share[i] = BigDecimal.ZERO.setScale(2);
        }
        if (amount.signum() == 0 || weightSum.signum() == 0) {
            return share;
        }

        // First pass: proportional shares, rounded to cents.
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            BigDecimal exact = amount.multiply(weights[i]).divide(weightSum, 2, RoundingMode.HALF_UP);
            share[i] = exact.min(weights[i]);
            allocated = allocated.add(share[i]);
        }

        // Second pass: rounding can leave a few cents over or under; fix one cent at a time
        // on lines that still have room.
        BigDecimal diff = amount.subtract(allocated);
        int guard = n * n + 10;
        int i = 0;
        while (diff.signum() != 0) {
            if (guard-- < 0) {
                throw new IllegalStateException("Could not allocate the discount over the lines");
            }
            if (diff.signum() > 0 && share[i].compareTo(weights[i]) < 0) {
                share[i] = share[i].add(CENT);
                diff = diff.subtract(CENT);
            } else if (diff.signum() < 0 && share[i].signum() > 0) {
                share[i] = share[i].subtract(CENT);
                diff = diff.add(CENT);
            }
            i = (i + 1) % n;
        }
        return share;
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
