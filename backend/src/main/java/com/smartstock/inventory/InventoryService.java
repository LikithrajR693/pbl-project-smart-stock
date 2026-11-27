package com.smartstock.inventory;

import com.smartstock.inventory.InventoryDtos.BatchResponse;
import com.smartstock.inventory.InventoryDtos.MovementResponse;
import com.smartstock.inventory.InventoryDtos.MovementSearch;
import com.smartstock.inventory.InventoryDtos.MovementType;
import com.smartstock.inventory.InventoryDtos.OpeningStockRequest;
import com.smartstock.inventory.InventoryDtos.PageResponse;
import com.smartstock.inventory.InventoryDtos.StockAdjustmentRequest;
import com.smartstock.inventory.InventoryDtos.StockChangeResult;
import com.smartstock.inventory.InventoryDtos.StockDecreaseRequest;
import com.smartstock.inventory.InventoryDtos.StockDetail;
import com.smartstock.inventory.InventoryDtos.StockIncreaseRequest;
import com.smartstock.inventory.InventoryDtos.StockItem;
import com.smartstock.inventory.InventoryDtos.StockSearch;
import com.smartstock.inventory.InventoryDtos.StockStatus;
import com.smartstock.inventory.InventoryDtos.WriteOffRequest;
import com.smartstock.inventory.InventoryDtos.WriteOffType;
import com.smartstock.inventory.InventoryRepository.BatchRow;
import com.smartstock.inventory.InventoryRepository.BatchStock;
import com.smartstock.inventory.InventoryRepository.MovementRow;
import com.smartstock.inventory.InventoryRepository.ProductLock;
import com.smartstock.inventory.InventoryRepository.StockRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Inventory business rules.
 *
 * Guarantees for every stock change:
 *  - it runs in one transaction, with the product row locked first;
 *  - it creates at least one stock_movements row (the ledger) and updates the batches
 *    in the same transaction, so ledger and batches cannot disagree;
 *  - stock can never go below zero;
 *  - manual changes need a written reason and record who made them;
 *  - it is limited to the given storeId.
 *
 * WHO may call each method is decided in the controller (per-store role check).
 */
@Service
public class InventoryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final InventoryRepository inventory;

    public InventoryService(InventoryRepository inventory) {
        this.inventory = inventory;
    }

    // ===================================================================== writes

    /**
     * Records the first stock of a product. Several opening batches are allowed (different
     * expiry dates or costs), but only before the product has any other stock activity.
     * Later additions must use {@link #increase}.
     */
    @Transactional
    public StockChangeResult openingStock(long storeId, long userId, OpeningStockRequest r) {
        ProductLock product = lockProduct(storeId, r.productId());
        requireActive(product);
        checkDates(r.manufacturedDate(), r.expiryDate());
        if (inventory.hasNonOpeningMovements(storeId, product.id())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Opening stock can only be recorded before other stock activity for this product. "
                            + "Use 'increase stock' or a stock adjustment instead");
        }

        BigDecimal previous = inventory.currentQuantity(storeId, product.id());
        long movementId = addBatch(storeId, userId, product, "OPENING", MovementType.OPENING_STOCK,
                r.quantity(), r.unitCost(), r.batchCode(), r.manufacturedDate(), r.expiryDate(), null);
        return result(storeId, product, previous, List.of(movementId));
    }

    /** Manual increase. Creates a new batch; unit cost defaults to the product's purchase price. */
    @Transactional
    public StockChangeResult increase(long storeId, long userId, StockIncreaseRequest r) {
        ProductLock product = lockProduct(storeId, r.productId());
        requireActive(product);
        checkDates(r.manufacturedDate(), r.expiryDate());

        BigDecimal previous = inventory.currentQuantity(storeId, product.id());
        BigDecimal cost = r.unitCost() != null ? r.unitCost() : product.purchasePrice();
        long movementId = addBatch(storeId, userId, product, "ADJUSTMENT", MovementType.ADJUSTMENT_IN,
                r.quantity(), cost, r.batchCode(), r.manufacturedDate(), r.expiryDate(), r.reason().trim());
        return result(storeId, product, previous, List.of(movementId));
    }

    /** Manual decrease. Allowed even for deactivated products (to clear leftover stock). */
    @Transactional
    public StockChangeResult decrease(long storeId, long userId, StockDecreaseRequest r) {
        ProductLock product = lockProduct(storeId, r.productId());
        BigDecimal previous = inventory.currentQuantity(storeId, product.id());
        List<Long> ids = consume(storeId, userId, product, r.quantity(), r.batchId(),
                MovementType.ADJUSTMENT_OUT, r.reason().trim());
        return result(storeId, product, previous, ids);
    }

    /** Damaged or expired stock. */
    @Transactional
    public StockChangeResult writeOff(long storeId, long userId, WriteOffRequest r) {
        ProductLock product = lockProduct(storeId, r.productId());
        MovementType type = (r.type() == WriteOffType.EXPIRED) ? MovementType.EXPIRED : MovementType.DAMAGE;
        BigDecimal previous = inventory.currentQuantity(storeId, product.id());
        List<Long> ids = consume(storeId, userId, product, r.quantity(), r.batchId(), type, r.reason().trim());
        return result(storeId, product, previous, ids);
    }

    /**
     * Stock-count correction. The system works out the difference between the counted and the
     * recorded quantity and books it as ADJUSTMENT_IN or ADJUSTMENT_OUT.
     */
    @Transactional
    public StockChangeResult adjust(long storeId, long userId, StockAdjustmentRequest r) {
        ProductLock product = lockProduct(storeId, r.productId());
        BigDecimal previous = inventory.currentQuantity(storeId, product.id());
        BigDecimal difference = r.countedQuantity().subtract(previous);
        String reason = r.reason().trim();

        if (difference.signum() == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The counted quantity equals the recorded stock; there is nothing to adjust");
        }

        List<Long> ids;
        if (difference.signum() > 0) {
            requireActive(product);
            BigDecimal cost = r.unitCost() != null ? r.unitCost() : product.purchasePrice();
            long movementId = addBatch(storeId, userId, product, "ADJUSTMENT", MovementType.ADJUSTMENT_IN,
                    difference, cost, null, null, null, reason);
            ids = List.of(movementId);
        } else {
            ids = consume(storeId, userId, product, difference.negate(), null, MovementType.ADJUSTMENT_OUT, reason);
        }
        return result(storeId, product, previous, ids);
    }

    // ====================================================================== reads

    /** includeCost = false hides stock value (cashiers must not see what the shop paid). */
    @Transactional(readOnly = true)
    public PageResponse<StockItem> listStock(long storeId, StockSearch criteria, boolean includeCost) {
        if (criteria.sort() != null && !InventoryRepository.isStockSortable(criteria.sort())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown sort field '" + criteria.sort() + "'. Use one of: name, sku, quantity");
        }
        int size = clampSize(criteria.size());
        int page = Math.max(criteria.page(), 0);
        StockSearch safe = new StockSearch(criteria.q(), criteria.categoryId(), criteria.lowOnly(),
                criteria.includeInactive(), criteria.sort(), criteria.ascending(), page, size);

        var result = inventory.searchStock(storeId, safe);
        List<StockItem> items = result.rows().stream().map(row -> toStockItem(row, includeCost)).toList();
        return new PageResponse<>(items, page, size, result.totalItems(), totalPages(result.totalItems(), size));
    }

    @Transactional(readOnly = true)
    public StockDetail getStock(long storeId, long productId, boolean includeCost) {
        StockRow row = inventory.findStock(storeId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        List<BatchResponse> batches = inventory.listBatches(storeId, productId).stream()
                .map(b -> toBatchResponse(b, includeCost))
                .toList();
        return new StockDetail(toStockItem(row, includeCost), batches);
    }

    @Transactional(readOnly = true)
    public PageResponse<MovementResponse> listMovements(long storeId, MovementSearch criteria) {
        if (criteria.from() != null && criteria.to() != null && criteria.to().isBefore(criteria.from())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'to' must not be before 'from'");
        }
        int size = clampSize(criteria.size());
        int page = Math.max(criteria.page(), 0);
        MovementSearch safe = new MovementSearch(criteria.productId(), criteria.type(),
                criteria.from(), criteria.to(), page, size);

        var result = inventory.searchMovements(storeId, safe);
        List<MovementResponse> items = result.rows().stream().map(InventoryService::toMovementResponse).toList();
        return new PageResponse<>(items, page, size, result.totalItems(), totalPages(result.totalItems(), size));
    }

    // =================================================================== helpers

    private ProductLock lockProduct(long storeId, long productId) {
        return inventory.lockProduct(storeId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    private static void requireActive(ProductLock product) {
        if (!product.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Product is inactive. Reactivate it before adding stock");
        }
    }

    private static void checkDates(LocalDate manufactured, LocalDate expiry) {
        if (manufactured != null && expiry != null && expiry.isBefore(manufactured)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Expiry date must not be before the manufacturing date");
        }
    }

    /** Creates a batch and its +quantity ledger row. Returns the movement id. */
    private long addBatch(long storeId, long userId, ProductLock product, String source, MovementType type,
                          BigDecimal quantity, BigDecimal unitCost, String batchCode,
                          LocalDate manufactured, LocalDate expiry, String reason) {
        String code = (batchCode == null || batchCode.isBlank()) ? null : batchCode.trim();
        long batchId = inventory.insertBatch(storeId, product.id(), source, code, unitCost, quantity,
                manufactured, expiry);
        return inventory.insertMovement(storeId, product.id(), batchId, type.name(), quantity, unitCost,
                reason, userId);
    }

    /**
     * Removes stock and writes one negative ledger row per batch touched.
     * With a batchId only that batch is used; otherwise batches that expire first are used first.
     * Fails (and rolls everything back) if there is not enough stock.
     */
    private List<Long> consume(long storeId, long userId, ProductLock product, BigDecimal quantity,
                               Long batchId, MovementType type, String reason) {
        List<BatchStock> sources;
        if (batchId != null) {
            BatchStock batch = inventory.findBatch(storeId, product.id(), batchId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Batch not found for this product"));
            sources = List.of(batch);
        } else {
            sources = inventory.consumableBatches(storeId, product.id());
        }

        BigDecimal available = sources.stream().map(BatchStock::remaining).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (available.compareTo(quantity) < 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Not enough stock: requested " + quantity.stripTrailingZeros().toPlainString()
                            + ", available " + available.stripTrailingZeros().toPlainString());
        }

        List<Long> movementIds = new ArrayList<>();
        BigDecimal remainingToTake = quantity;
        for (BatchStock batch : sources) {
            if (remainingToTake.signum() == 0) {
                break;
            }
            BigDecimal take = batch.remaining().min(remainingToTake);
            if (take.signum() == 0) {
                continue;
            }
            if (inventory.reduceBatch(storeId, batch.id(), take) != 1) {
                // Should not happen while the product row is locked; fail safe.
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock changed while processing; please retry");
            }
            movementIds.add(inventory.insertMovement(storeId, product.id(), batch.id(), type.name(),
                    take.negate(), batch.unitCost(), reason, userId));
            remainingToTake = remainingToTake.subtract(take);
        }
        return movementIds;
    }

    private StockChangeResult result(long storeId, ProductLock product, BigDecimal previous, List<Long> movementIds) {
        BigDecimal now = inventory.currentQuantity(storeId, product.id());
        List<MovementResponse> movements = inventory.findMovementsByIds(storeId, movementIds).stream()
                .map(InventoryService::toMovementResponse)
                .toList();
        return new StockChangeResult(product.id(), product.name(), previous, now, movements);
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    private static int totalPages(long totalItems, int size) {
        return (int) Math.ceil(totalItems / (double) size);
    }

    private static StockItem toStockItem(StockRow row, boolean includeCost) {
        StockStatus status;
        if (row.quantity().signum() <= 0) {
            status = StockStatus.OUT_OF_STOCK;
        } else if (row.quantity().compareTo(row.minStockLevel()) <= 0) {
            status = StockStatus.LOW;
        } else {
            status = StockStatus.OK;
        }
        return new StockItem(row.productId(), row.name(), row.sku(), row.unit(), row.categoryId(),
                row.categoryName(), row.quantity(), row.minStockLevel(), status,
                includeCost ? row.stockValue() : null, row.active());
    }

    private static BatchResponse toBatchResponse(BatchRow b, boolean includeCost) {
        return new BatchResponse(b.id(), b.source(), b.batchCode(), includeCost ? b.unitCost() : null,
                b.initialQuantity(), b.remainingQuantity(), b.receivedAt().atOffset(ZoneOffset.UTC),
                b.manufacturedDate(), b.expiryDate());
    }

    private static MovementResponse toMovementResponse(MovementRow m) {
        return new MovementResponse(m.id(), m.productId(), m.productName(), m.sku(), m.batchId(),
                MovementType.valueOf(m.movementType()), m.quantityChange(), m.unitCost(), m.reason(),
                m.createdByUserId(), m.createdByName(), m.createdAt().atOffset(ZoneOffset.UTC));
    }
}
