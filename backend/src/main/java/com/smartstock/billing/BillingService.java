package com.smartstock.billing;

import com.smartstock.auth.StoreAccessService.Access;
import com.smartstock.billing.BillingDtos.CreateInvoiceRequest;
import com.smartstock.billing.BillingDtos.CreatedInvoice;
import com.smartstock.billing.BillingDtos.InvoiceItemRequest;
import com.smartstock.billing.BillingDtos.InvoicePage;
import com.smartstock.billing.BillingDtos.InvoiceResponse;
import com.smartstock.billing.BillingDtos.InvoiceSearch;
import com.smartstock.billing.BillingDtos.PaymentMethod;
import com.smartstock.billing.BillingRepository.InvoiceSearchResult;
import com.smartstock.billing.BillingRepository.ProductSale;
import com.smartstock.inventory.InventoryRepository;
import com.smartstock.inventory.InventoryRepository.BatchStock;
import com.smartstock.inventory.InventoryRepository.ProductLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class BillingService {

    private static final int MAX_PAGE_SIZE = 100;

    private final BillingRepository billing;
    private final InventoryRepository inventory;

    public BillingService(BillingRepository billing, InventoryRepository inventory) {
        this.billing = billing;
        this.inventory = inventory;
    }

    @Transactional
    public CreatedInvoice create(long storeId, Access caller, CreateInvoiceRequest request, String key) {
        validateKey(key);
        BigDecimal taxRate = billing.lockStoreAndGetTaxRate(storeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
        var existingId = billing.findInvoiceIdByIdempotencyKey(storeId, key);
        if (existingId.isPresent()) {
            return new CreatedInvoice(load(storeId, existingId.get(), caller.canViewCosts()), true);
        }

        Set<Long> uniqueProducts = new HashSet<>();
        List<Long> sortedProductIds = request.items().stream()
                .map(InvoiceItemRequest::productId)
                .sorted()
                .toList();
        for (Long productId : sortedProductIds) {
            if (!uniqueProducts.add(productId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A product may appear only once on an invoice");
            }
            ProductLock product = inventory.lockProduct(storeId, productId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "Product " + productId + " was not found in this store"));
            if (!product.active()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Product " + productId + " is inactive");
            }
        }

        List<ProductSale> products = new ArrayList<>();
        List<InvoiceCalculator.LineInput> inputs = new ArrayList<>();
        for (InvoiceItemRequest item : request.items()) {
            ProductSale product = billing.productForSale(storeId, item.productId());
            if (product == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A product is no longer available for sale");
            }
            products.add(product);
            inputs.add(new InvoiceCalculator.LineInput(item.quantity(), product.sellingPrice(), item.discountAmount()));
        }

        PaymentMethod paymentMethod = request.paymentMethod() == null
                ? PaymentMethod.CASH : request.paymentMethod();
        InvoiceCalculator.Totals totals;
        try {
            totals = InvoiceCalculator.calculate(inputs, request.discountAmount(), taxRate);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }

        List<List<BatchUse>> batchUses = new ArrayList<>();
        List<BigDecimal> lineCogs = new ArrayList<>();
        for (InvoiceItemRequest item : request.items()) {
            List<BatchUse> uses = consumePlan(storeId, item.productId(), item.quantity());
            batchUses.add(uses);
            BigDecimal cost = uses.stream()
                    .map(use -> use.quantity().multiply(use.batch().unitCost()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP);
            lineCogs.add(cost);
        }

        long sequence = billing.nextInvoiceSequence(storeId);
        String invoiceNumber = "INV-%06d".formatted(sequence);
        LocalDateTime createdAt = LocalDateTime.now(ZoneOffset.UTC);
        long invoiceId;
        try {
            invoiceId = billing.insertInvoice(
                    storeId, invoiceNumber, key, createdAt, clean(request.customerName()),
                    clean(request.customerPhone()), paymentMethod, totals.subtotal(), totals.discount(),
                    totals.tax(), totals.total(), caller.userId());
        } catch (DuplicateKeyException e) {
            Long originalId = billing.findInvoiceIdByIdempotencyKey(storeId, key).orElse(null);
            if (originalId != null) {
                return new CreatedInvoice(load(storeId, originalId, caller.canViewCosts()), true);
            }
            throw e;
        }

        for (int i = 0; i < request.items().size(); i++) {
            InvoiceItemRequest item = request.items().get(i);
            ProductSale product = products.get(i);
            InvoiceCalculator.LineResult line = totals.lines().get(i);
            long invoiceItemId = billing.insertInvoiceItem(
                    storeId, invoiceId, item.productId(), product.name(), product.sku(), item.quantity(),
                    product.sellingPrice(), line.discount(), lineCogs.get(i));
            for (BatchUse use : batchUses.get(i)) {
                if (inventory.reduceBatch(storeId, use.batch().id(), use.quantity()) != 1) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "Stock changed while creating the invoice; please retry");
                }
                billing.insertSaleMovement(storeId, item.productId(), use.batch().id(), invoiceItemId,
                        use.quantity(), use.batch().unitCost(), caller.userId());
            }
        }
        return new CreatedInvoice(load(storeId, invoiceId, caller.canViewCosts()), false);
    }

    @Transactional(readOnly = true)
    public InvoiceResponse get(long storeId, long invoiceId, Access caller) {
        return load(storeId, invoiceId, caller.canViewCosts());
    }

    @Transactional(readOnly = true)
    public InvoicePage search(long storeId, InvoiceSearch criteria) {
        if (criteria.from() != null && criteria.to() != null && criteria.to().isBefore(criteria.from())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'to' must not be before 'from'");
        }
        int page = Math.max(criteria.page(), 0);
        int size = Math.max(1, Math.min(criteria.size(), MAX_PAGE_SIZE));
        InvoiceSearchResult result = billing.search(storeId, criteria.from(), criteria.to(), page, size);
        int pages = (int) Math.ceil((double) result.totalItems() / size);
        return new InvoicePage(result.rows(), page, size, result.totalItems(), pages);
    }

    private List<BatchUse> consumePlan(long storeId, long productId, BigDecimal requested) {
        List<BatchUse> uses = new ArrayList<>();
        BigDecimal remaining = requested;
        for (BatchStock batch : inventory.consumableBatches(storeId, productId)) {
            if (remaining.signum() <= 0) break;
            BigDecimal take = remaining.min(batch.remaining());
            if (take.signum() > 0) {
                uses.add(new BatchUse(batch, take));
                remaining = remaining.subtract(take);
            }
        }
        if (remaining.signum() > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Insufficient stock for product " + productId);
        }
        return uses;
    }

    private InvoiceResponse load(long storeId, long invoiceId, boolean includeCost) {
        return billing.findInvoice(storeId, invoiceId, includeCost)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required and must be at most 64 characters");
        }
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private record BatchUse(BatchStock batch, BigDecimal quantity) {
    }
}
