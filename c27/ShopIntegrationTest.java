import com.smartstock.billing.InvoiceCalculator;
import com.smartstock.billing.InvoiceCalculator.*;
import com.smartstock.dashboard.DashboardDtos.AlertLevel;
import com.smartstock.dashboard.DashboardDtos.StockAlert;
import com.smartstock.dashboard.StockAlertClassifier;
import com.smartstock.dashboard.StockAlertClassifier.ProductStock;
import com.smartstock.finance.ProfitCalculator;
import com.smartstock.finance.ProfitCalculator.*;

import java.io.PrintWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Executed integration test of the REAL pure-Java business logic from the repo
 * (InvoiceCalculator -> stock -> ProfitCalculator -> StockAlertClassifier) over a simulated shop.
 * The "database" below is a small in-memory test double that follows the rules written in HANDOFF.md
 * (FEFO batch consumption, COGS frozen per invoice line). It is NOT the application's SQL.
 */
public class ShopIntegrationTest {
    static int pass = 0, fail = 0;
    static final List<String> failures = new ArrayList<>();
    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("PASS  " + name + (detail.isEmpty() ? "" : "\n        " + detail)); }
        else { fail++; failures.add(name); System.out.println("FAIL  " + name + "\n        " + detail); }
    }
    static BigDecimal d(String s) { return new BigDecimal(s); }
    static BigDecimal m(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }

    // ---- test double: batches and invoices
    static class Batch { long id; long productId; String expiry; BigDecimal initial, remaining, cost;
        Batch(long id, long p, String e, String q, String c) { this.id = id; productId = p; expiry = e; initial = remaining = d(q); cost = d(c); } }
    static class Product { long id; String name, sku, unit; BigDecimal price, min; Integer lead;
        Product(long id, String n, String sku, String unit, String price, String min, Integer lead) { this.id = id; name = n; this.sku = sku; this.unit = unit; this.price = d(price); this.min = d(min); this.lead = lead; } }
    static class Line { long productId; BigDecimal qty, lineTotal, cogs; }
    static class Invoice { String no; BigDecimal subtotal, discount, tax, total; List<Line> lines = new ArrayList<>(); }

    static final Map<Long, Product> products = new LinkedHashMap<>();
    static final List<Batch> batches = new ArrayList<>();
    static final List<Invoice> invoices = new ArrayList<>();
    static final BigDecimal TAX_RATE = d("5");
    static int seq = 0;

    static BigDecimal onHand(long pid) { BigDecimal s = BigDecimal.ZERO; for (Batch b : batches) if (b.productId == pid) s = s.add(b.remaining); return s; }

    /** returns null on success, or the rejection message. Atomic: nothing is deducted unless everything fits. */
    static String bill(Map<Long, String> items, String billDiscount) {
        List<LineInput> in = new ArrayList<>(); List<Long> ids = new ArrayList<>(items.keySet());
        for (long id : ids) {
            if (onHand(id).compareTo(d(items.get(id))) < 0) return "Insufficient stock for " + products.get(id).name;
            in.add(new LineInput(d(items.get(id)), products.get(id).price, null));
        }
        Totals t;
        try { t = InvoiceCalculator.calculate(in, billDiscount == null ? null : d(billDiscount), TAX_RATE); }
        catch (IllegalArgumentException e) { return e.getMessage(); }
        Invoice inv = new Invoice(); inv.no = "INV-" + String.format("%04d", ++seq);
        inv.subtotal = t.subtotal(); inv.discount = t.discount(); inv.tax = t.tax(); inv.total = t.total();
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i); BigDecimal need = d(items.get(id)), cogs = BigDecimal.ZERO;
            List<Batch> order = new ArrayList<>(); for (Batch b : batches) if (b.productId == id && b.remaining.signum() > 0) order.add(b);
            order.sort(Comparator.comparing((Batch b) -> b.expiry).thenComparingLong(b -> b.id));   // earliest expiry first
            for (Batch b : order) { if (need.signum() == 0) break; BigDecimal take = b.remaining.min(need);
                b.remaining = b.remaining.subtract(take); need = need.subtract(take); cogs = cogs.add(take.multiply(b.cost)); }
            Line l = new Line(); l.productId = id; l.qty = d(items.get(id)); l.lineTotal = t.lines().get(i).lineTotal(); l.cogs = m(cogs); inv.lines.add(l);
        }
        invoices.add(inv); return null;
    }

    public static void main(String[] args) throws Exception {
        // ---- registration/product creation/opening stock (simulated data)
        products.put(1L, new Product(1, "Rice", "RICE-1", "kg", "60.00", "20", 3));
        products.put(2L, new Product(2, "Oil", "OIL-1", "l", "150.00", "0", 14));
        products.put(3L, new Product(3, "Soap", "SOAP-1", "pc", "25.00", "0", 2));
        products.put(4L, new Product(4, "Salt", "SALT-1", "kg", "20.00", "10", 2));
        products.put(5L, new Product(5, "Sugar", "SUGAR-1", "kg", "44.00", "5", 2));
        batches.add(new Batch(1, 1, "2027-01-10", "100", "40.00")); batches.add(new Batch(2, 1, "2027-03-01", "100", "45.00"));
        batches.add(new Batch(3, 2, "2027-06-01", "20", "140.00"));
        batches.add(new Batch(4, 3, "2028-01-01", "50", "30.00"));      // sells BELOW cost
        batches.add(new Batch(5, 4, "2027-02-01", "40", "12.00"));
        // Sugar: product exists, no stock
        BigDecimal opening = BigDecimal.ZERO; for (Batch b : batches) opening = opening.add(m(b.initial.multiply(b.cost)));

        // ---- customer billing
        String[] errs = new String[8];
        errs[0] = bill(Map.of(1L, "30"), null);
        errs[1] = bill(linked(1L, "80", 2L, "10", 3L, "12"), "50.00");
        errs[2] = bill(linked(1L, "25.5", 4L, "35"), "17.33");                       // rounding-sensitive discount
        errs[3] = bill(linked(2L, "5", 3L, "9"), null);
        errs[4] = bill(Map.of(3L, "20"), "0.01");
        errs[5] = bill(Map.of(2L, "6"), null);                                         // only 5 Oil left -> must be rejected
        errs[6] = bill(Map.of(5L, "1"), null);                                         // Sugar has no stock -> rejected
        errs[7] = bill(Map.of(1L, "1"), "999.00");                                     // discount larger than bill -> rejected
        check("J1 successful bills accepted, invalid ones rejected with a message",
            errs[0] == null && errs[1] == null && errs[2] == null && errs[3] == null && errs[4] == null
                && errs[5] != null && errs[6] != null && errs[7] != null,
            "rejected: [" + errs[5] + "] [" + errs[6] + "] [" + errs[7] + "]; invoices created=" + invoices.size());

        // ---- automatic stock deduction
        boolean ledger = true; StringBuilder sb = new StringBuilder(); Map<Long, BigDecimal> soldQty = new HashMap<>();
        for (Invoice i : invoices) for (Line l : i.lines) soldQty.merge(l.productId, l.qty, BigDecimal::add);
        for (Product p : products.values()) {
            BigDecimal init = BigDecimal.ZERO; for (Batch b : batches) if (b.productId == p.id) init = init.add(b.initial);
            BigDecimal expect = init.subtract(soldQty.getOrDefault(p.id, BigDecimal.ZERO));
            if (onHand(p.id).compareTo(expect) != 0) ledger = false;
            sb.append(p.name).append(": ").append(init.stripTrailingZeros().toPlainString()).append(" - ")
              .append(soldQty.getOrDefault(p.id, BigDecimal.ZERO).stripTrailingZeros().toPlainString()).append(" = ").append(onHand(p.id).stripTrailingZeros().toPlainString()).append("; ");
        }
        for (Batch b : batches) if (b.remaining.signum() < 0) ledger = false;
        check("J2 stock deducted exactly by quantities sold; no negative batch", ledger, sb.toString());
        check("J3 earliest-expiry batch consumed first (Rice: batch 1 emptied before batch 2 touched)",
            batches.get(0).remaining.signum() == 0 && batches.get(1).remaining.compareTo(batches.get(1).initial) < 0,
            "batch1 remaining=" + batches.get(0).remaining + ", batch2 remaining=" + batches.get(1).remaining);
        check("J4 rejected bills left stock untouched (Oil still 5 after the failed bill of 6)", onHand(2).compareTo(d("5")) == 0, "Oil on hand=" + onHand(2));

        // ---- invoice arithmetic identities
        boolean inv = true; StringBuilder ib = new StringBuilder();
        for (Invoice i : invoices) {
            BigDecimal sumLines = BigDecimal.ZERO; for (Line l : i.lines) sumLines = sumLines.add(l.lineTotal);
            boolean a = sumLines.compareTo(i.subtotal.subtract(i.discount)) == 0;
            boolean b = i.total.compareTo(i.subtotal.subtract(i.discount).add(i.tax)) == 0;
            boolean c = i.tax.compareTo(m(i.subtotal.subtract(i.discount).multiply(TAX_RATE).divide(d("100")))) == 0;
            inv &= a && b && c; ib.append(i.no).append(" sub=").append(i.subtotal).append(" disc=").append(i.discount).append(" tax=").append(i.tax).append(" total=").append(i.total).append(a && b && c ? " ok; " : " BAD; ");
        }
        check("J5 every invoice: sum(line totals)=subtotal-discount, tax=5% of taxable, total=taxable+tax", inv, ib.toString());

        // ---- sales analytics + profit calculations (real ProfitCalculator)
        Map<Long, BigDecimal[]> agg = new LinkedHashMap<>();   // revenue, cogs, qty
        for (Invoice i : invoices) for (Line l : i.lines) { BigDecimal[] a = agg.computeIfAbsent(l.productId, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            a[0] = a[0].add(l.lineTotal); a[1] = a[1].add(l.cogs); a[2] = a[2].add(l.qty); }
        List<SalesLine> sales = new ArrayList<>();
        for (var e : agg.entrySet()) { Product p = products.get(e.getKey()); sales.add(new SalesLine(p.id, p.name, p.sku, e.getValue()[2], e.getValue()[0], e.getValue()[1])); }
        Report rep = ProfitCalculator.calculate(sales, List.of(), List.of(), null);
        BigDecimal independentRevenue = BigDecimal.ZERO, taxTotal = BigDecimal.ZERO, cogsTotal = BigDecimal.ZERO, grossTotal = BigDecimal.ZERO;
        for (Invoice i : invoices) { independentRevenue = independentRevenue.add(i.subtotal.subtract(i.discount)); taxTotal = taxTotal.add(i.tax); grossTotal = grossTotal.add(i.total); }
        for (Invoice i : invoices) for (Line l : i.lines) cogsTotal = cogsTotal.add(l.cogs);
        Summary s = rep.summary();
        check("J6 net revenue = sum(subtotal - discount) of invoices, i.e. EXCLUDES tax and the tax is not leaked into revenue",
            s.netRevenue().compareTo(independentRevenue) == 0 && s.netRevenue().compareTo(grossTotal) < 0,
            "netRevenue=" + s.netRevenue() + ", independent=" + independentRevenue + ", tax collected=" + taxTotal + ", invoice totals incl tax=" + grossTotal);
        check("J7 gross profit = net revenue - COGS; summary equals sum of product rows",
            s.grossProfit().compareTo(s.netRevenue().subtract(cogsTotal)) == 0
                && rep.products().stream().map(ProductProfit::grossProfit).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(s.grossProfit()) == 0,
            "revenue=" + s.netRevenue() + " cogs=" + s.costOfGoodsSold() + " gross profit=" + s.grossProfit() + " margin=" + s.grossMarginPercent() + "%");
        BigDecimal closing = BigDecimal.ZERO; for (Batch b : batches) closing = closing.add(m(b.remaining.multiply(b.cost)));
        check("J8 inventory value after sales = opening value - COGS (billing cost and inventory valuation agree to the cent)",
            closing.compareTo(opening.subtract(cogsTotal)) == 0, "opening=" + opening + ", COGS=" + cogsTotal + ", closing=" + closing);
        ProductProfit soap = rep.products().stream().filter(p -> p.productId() == 3).findFirst().orElseThrow();
        check("J9 product priced below cost is reported as LOSS with negative margin and sorted last",
            soap.result() == ProductResult.LOSS && soap.grossMarginPercent().signum() < 0 && rep.products().get(rep.products().size() - 1).productId() == 3,
            "Soap revenue=" + soap.revenue() + " cogs=" + soap.costOfGoodsSold() + " profit=" + soap.profitAfterWriteOffs() + " margin=" + soap.grossMarginPercent() + "%");

        // ---- returns + write-off + expenses
        BigDecimal retRev = d("60.00"), retCost = d("40.00");
        Report rep2 = ProfitCalculator.calculate(sales,
            List.of(new ReturnLine(1, "Rice", "RICE-1", d("1"), retRev, retCost)),
            List.of(new WriteOffLine(4, "Salt", "SALT-1", d("24.00"))), d("100.00"));
        Summary s2 = rep2.summary();
        check("J10 return (restocked) + write-off + expenses: identities hold",
            s2.netRevenue().compareTo(s.netRevenue().subtract(retRev)) == 0
                && s2.costOfGoodsSold().compareTo(s.costOfGoodsSold().subtract(retCost)) == 0
                && s2.grossProfit().compareTo(s2.netRevenue().subtract(s2.costOfGoodsSold())) == 0
                && s2.netProfit().compareTo(s2.grossProfit().subtract(s2.stockWriteOffs()).subtract(s2.operatingExpenses())) == 0,
            "net revenue " + s.netRevenue() + " -> " + s2.netRevenue() + "; net profit=" + s2.netProfit());

        // ---- stock alerts (real classifier), 30-day window
        List<ProductStock> ps = new ArrayList<>();
        for (Product p : products.values()) ps.add(new ProductStock(p.id, p.name, p.sku, p.unit, onHand(p.id), p.min, p.lead, soldQty.getOrDefault(p.id, BigDecimal.ZERO)));
        var alerts = StockAlertClassifier.classify(ps, 30);
        Set<String> crit = new TreeSet<>(), low = new TreeSet<>(); StringBuilder ab = new StringBuilder();
        for (StockAlert a : alerts.critical()) { crit.add(a.name()); ab.append("CRITICAL ").append(a.name()).append(" (").append(a.reason()).append("); "); }
        for (StockAlert a : alerts.low()) { low.add(a.name()); ab.append("LOW ").append(a.name()).append(" (").append(a.reason()).append("); "); }
        check("J11 alerts derived from the post-sale stock: Sugar+Oil CRITICAL (out of stock / runs out before delivery), Salt LOW",
            crit.equals(new TreeSet<>(List.of("Oil", "Sugar"))) && low.contains("Salt"), ab.toString());

        // ---- cross-language export for the Python procurement check
        try (PrintWriter w = new PrintWriter(args.length > 0 ? args[0] : "java_alert_cases.csv")) {
            Random r = new Random(7); w.println("id,qty,min,lead,sold,windowDays,javaLevel");
            List<ProductStock> all = new ArrayList<>();
            for (int i = 0; i < 20000; i++) {
                BigDecimal q = r.nextInt(4) == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(r.nextInt(50000), 3);
                BigDecimal mn = r.nextInt(3) == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(r.nextInt(30000), 3);
                Integer lead = r.nextInt(5) == 0 ? null : 1 + r.nextInt(21);
                BigDecimal sold = r.nextInt(4) == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(r.nextInt(300000), 3);
                all.add(new ProductStock(i, "p" + i, "s" + i, "u", q, mn, lead, sold));
            }
            var res = StockAlertClassifier.classify(all, 30); Map<Long, String> lvl = new HashMap<>();
            res.critical().forEach(a -> lvl.put(a.productId(), "CRITICAL")); res.low().forEach(a -> lvl.put(a.productId(), "LOW"));
            for (ProductStock p : all) w.println(p.productId() + "," + p.quantity() + "," + p.minStockLevel() + "," + (p.leadTimeDays() == null ? "" : p.leadTimeDays()) + "," + p.unitsSoldInWindow() + ",30," + lvl.getOrDefault(p.productId(), "NONE"));
        }
        System.out.println("\nJAVA TOTAL " + (pass + fail) + ": " + pass + " passed, " + fail + " failed" + (fail > 0 ? " -> " + failures : ""));
        System.exit(fail > 0 ? 1 : 0);
    }
    static Map<Long, String> linked(Object... kv) { Map<Long, String> m = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put((Long) kv[i], (String) kv[i + 1]); return m; }
}
