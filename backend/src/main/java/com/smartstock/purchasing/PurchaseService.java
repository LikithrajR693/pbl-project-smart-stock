package com.smartstock.purchasing;

import com.smartstock.auth.StoreAccessService.Access;
import com.smartstock.purchasing.PurchaseRepository.OrderLine;
import com.smartstock.purchasing.PurchaseRepository.OrderPageRows;
import com.smartstock.purchasing.PurchaseRepository.ProductInfo;
import com.smartstock.purchasing.PurchaseRepository.SupplierInfo;
import com.smartstock.purchasing.PurchasingDtos.CreatePurchaseOrderRequest;
import com.smartstock.purchasing.PurchasingDtos.CreatedPurchaseOrder;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderItemRequest;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderPage;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderResponse;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderSearch;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderStatus;
import com.smartstock.purchasing.PurchasingDtos.ReceiveGoodsRequest;
import com.smartstock.purchasing.PurchasingDtos.ReceiptItemRequest;
import com.smartstock.purchasing.PurchasingDtos.ReceiptResponse;
import com.smartstock.purchasing.PurchasingDtos.ReceivedGoods;
import com.smartstock.inventory.InventoryRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class PurchaseService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");

    private final PurchaseRepository purchases;
    private final InventoryRepository inventory;

    public PurchaseService(PurchaseRepository purchases, InventoryRepository inventory) {
        this.purchases = purchases;
        this.inventory = inventory;
    }

    @Transactional
    public CreatedPurchaseOrder create(
            long storeId, Access caller, CreatePurchaseOrderRequest request, String key) {
        validateKey(key);
        Long existingId = purchases.findOrderIdByKey(storeId, key).orElse(null);
        if (existingId != null) return new CreatedPurchaseOrder(load(storeId, existingId), true);

        SupplierInfo supplier = purchases.supplier(storeId, request.supplierId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supplier not found"));
        if (!supplier.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot order from an inactive supplier");
        }
        LocalDate orderDate = request.orderDate() == null ? purchases.storeToday(storeId) : request.orderDate();
        LocalDate expectedDate = request.expectedDeliveryDate() == null
                ? orderDate.plusDays(supplier.defaultLeadTimeDays()) : request.expectedDeliveryDate();
        if (expectedDate.isBefore(orderDate)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Expected delivery date must not be before the order date");
        }

        Set<Long> productIds = new HashSet<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        List<ResolvedOrderLine> lines = new java.util.ArrayList<>();
        for (PurchaseOrderItemRequest item : request.items()) {
            if (!productIds.add(item.productId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A product may appear only once on a purchase order");
            }
            ProductInfo product = purchases.product(storeId, item.productId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "Product " + item.productId() + " not found"));
            if (!product.active()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Product " + item.productId() + " is inactive");
            }
            BigDecimal price = item.unitPrice();
            if (price == null) {
                price = purchases.currentSupplierPrice(storeId, request.supplierId(), item.productId(), orderDate)
                        .orElse(product.purchasePrice());
            }
            price = money(price);
            BigDecimal lineTotal = item.quantity().multiply(price).setScale(2, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal);
            lines.add(new ResolvedOrderLine(item, price));
        }
        BigDecimal tax = money(request.taxAmount());
        BigDecimal total = subtotal.add(tax).setScale(2, RoundingMode.HALF_UP);
        if (total.compareTo(MAX_AMOUNT) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Purchase order amount is too large");
        }

        long sequence = purchases.nextOrderSequence(storeId);
        existingId = purchases.findOrderIdByKey(storeId, key).orElse(null);
        if (existingId != null) return new CreatedPurchaseOrder(load(storeId, existingId), true);
        String number = "PO-%06d".formatted(sequence);
        PurchaseOrderStatus status = Boolean.FALSE.equals(request.placeOrder())
                ? PurchaseOrderStatus.DRAFT : PurchaseOrderStatus.ORDERED;
        long orderId;
        try {
            orderId = purchases.insertOrder(storeId, request.supplierId(), number, key, status.name(),
                    orderDate, expectedDate, subtotal, tax, total, clean(request.notes()), caller.userId());
        } catch (DuplicateKeyException e) {
            Long originalId = purchases.findOrderIdByKey(storeId, key).orElse(null);
            if (originalId != null) return new CreatedPurchaseOrder(load(storeId, originalId), true);
            throw e;
        }
        for (ResolvedOrderLine line : lines) {
            purchases.insertOrderLine(storeId, orderId, line.request().productId(),
                    line.request().quantity(), line.price());
        }
        return new CreatedPurchaseOrder(load(storeId, orderId), false);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderPage search(long storeId, PurchaseOrderSearch criteria) {
        if (criteria.supplierId() != null && criteria.supplierId() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "supplierId must be positive");
        }
        if (criteria.from() != null && criteria.to() != null && criteria.to().isBefore(criteria.from())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'to' must not be before 'from'");
        }
        int page = Math.max(0, criteria.page());
        int size = Math.max(1, Math.min(criteria.size(), MAX_PAGE_SIZE));
        OrderPageRows result = purchases.search(storeId, criteria, page, size);
        int pages = (int) Math.ceil((double) result.totalItems() / size);
        return new PurchaseOrderPage(result.rows(), page, size, result.totalItems(), pages);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderResponse get(long storeId, long orderId) {
        return load(storeId, orderId);
    }

    @Transactional
    public ReceivedGoods receive(
            long storeId, long orderId, Access caller, ReceiveGoodsRequest request, String key) {
        validateKey(key);
        var lockedOrder = purchases.lockOrder(storeId, orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Purchase order not found"));
        Long priorReceiptId = purchases.findReceiptIdByKey(storeId, key).orElse(null);
        if (priorReceiptId != null) {
            ReceiptResponse prior = loadReceipt(storeId, priorReceiptId);
            if (prior.purchaseOrderId() != orderId) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different purchase order");
            }
            return new ReceivedGoods(prior, lockedOrder.status(), true);
        }
        if (lockedOrder.status() != PurchaseOrderStatus.ORDERED
                && lockedOrder.status() != PurchaseOrderStatus.PARTIALLY_RECEIVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Goods can only be received for an ordered purchase order");
        }

        List<OrderLine> orderLines = purchases.orderLines(storeId, orderId);
        java.util.Map<Long, OrderLine> byId = new java.util.HashMap<>();
        for (OrderLine line : orderLines) byId.put(line.id(), line);
        Set<Long> uniqueItems = new HashSet<>();
        List<ResolvedReceiptLine> resolved = new java.util.ArrayList<>();
        Set<Long> productIds = new java.util.TreeSet<>();
        for (ReceiptItemRequest item : request.items()) {
            if (!uniqueItems.add(item.purchaseOrderItemId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A purchase-order line may appear only once on a receipt");
            }
            OrderLine line = byId.get(item.purchaseOrderItemId());
            if (line == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Receipt line does not belong to this purchase order");
            }
            if (item.quantity().compareTo(line.remaining()) > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Received quantity exceeds the remaining quantity for " + line.productName());
            }
            if (item.manufacturedDate() != null && item.expiryDate() != null
                    && item.expiryDate().isBefore(item.manufacturedDate())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Expiry date must not be before the manufactured date");
            }
            BigDecimal unitCost = item.unitCost() == null ? line.unitPrice() : money(item.unitCost());
            resolved.add(new ResolvedReceiptLine(item, line, unitCost));
            productIds.add(line.productId());
        }
        for (long productId : productIds) {
            inventory.lockProduct(storeId, productId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT, "A product on this purchase order no longer exists"));
        }

        long receiptSequence = purchases.nextReceiptSequence(storeId);
        priorReceiptId = purchases.findReceiptIdByKey(storeId, key).orElse(null);
        if (priorReceiptId != null) {
            ReceiptResponse prior = loadReceipt(storeId, priorReceiptId);
            if (prior.purchaseOrderId() != orderId) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different purchase order");
            }
            return new ReceivedGoods(prior, lockedOrder.status(), true);
        }
        long receiptId;
        try {
            receiptId = purchases.insertReceipt(storeId, lockedOrder.supplierId(), orderId,
                    "GR-%06d".formatted(receiptSequence), key,
                    clean(request.supplierInvoiceNumber()), clean(request.notes()), caller.userId());
        } catch (DuplicateKeyException e) {
            Long originalId = purchases.findReceiptIdByKey(storeId, key).orElse(null);
            if (originalId != null) {
                ReceiptResponse prior = loadReceipt(storeId, originalId);
                return new ReceivedGoods(prior, lockedOrder.status(), true);
            }
            throw e;
        }
        for (ResolvedReceiptLine line : resolved) {
            long batchId = purchases.insertReceiptBatch(
                    storeId, line.orderLine().productId(), receiptId, line.orderLine().id(),
                    clean(line.request().batchCode()), line.unitCost(), line.request().quantity(),
                    line.request().manufacturedDate(), line.request().expiryDate());
            purchases.insertReceiptMovement(storeId, line.orderLine().productId(), batchId, receiptId,
                    line.request().quantity(), line.unitCost(), caller.userId());
        }
        PurchaseOrderStatus status = statusAfterReceipt(storeId, orderId);
        purchases.updateOrderStatus(storeId, orderId, status);
        return new ReceivedGoods(loadReceipt(storeId, receiptId), status, false);
    }

    private PurchaseOrderStatus statusAfterReceipt(long storeId, long orderId) {
        List<OrderLine> lines = purchases.orderLines(storeId, orderId);
        return lines.stream().allMatch(line -> line.remaining().signum() == 0)
                ? PurchaseOrderStatus.RECEIVED : PurchaseOrderStatus.PARTIALLY_RECEIVED;
    }

    private PurchaseOrderResponse load(long storeId, long orderId) {
        return purchases.findOrder(storeId, orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Purchase order not found"));
    }

    private ReceiptResponse loadReceipt(long storeId, long receiptId) {
        return purchases.findReceipt(storeId, receiptId)
                .orElseThrow(() -> new IllegalStateException("Recorded goods receipt could not be loaded"));
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required and must be at most 64 characters");
        }
    }

    private record ResolvedOrderLine(PurchaseOrderItemRequest request, BigDecimal price) {
    }

    private record ResolvedReceiptLine(
            ReceiptItemRequest request, OrderLine orderLine, BigDecimal unitCost) {
    }
}
