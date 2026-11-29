package com.smartstock.product;

import com.smartstock.product.ProductDtos.ProductPage;
import com.smartstock.product.ProductDtos.ProductRequest;
import com.smartstock.product.ProductDtos.ProductResponse;
import com.smartstock.product.ProductDtos.ProductSearch;
import com.smartstock.product.ProductRepository.ProductData;
import com.smartstock.product.ProductRepository.ProductRow;
import com.smartstock.product.ProductRepository.SearchResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

/**
 * Product business rules.
 *
 * Who may call which method is decided in the controller (per-store role check).
 * Here we only guarantee that every call is limited to the given storeId.
 */
@Service
public class ProductService {

    private static final int MAX_PAGE_SIZE = 100;

    private final ProductRepository products;

    public ProductService(ProductRepository products) {
        this.products = products;
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public ProductResponse create(long storeId, ProductRequest request) {
        ProductData data = normalise(request);
        checkCategory(storeId, data.categoryId(), null);
        checkSupplier(storeId, data.supplierId(), null);

        long id;
        try {
            id = products.insert(storeId, data);
        } catch (DuplicateKeyException e) {
            throw duplicateSku();
        } catch (DataIntegrityViolationException e) {
            // Safety net: the composite foreign keys reject another store's category/supplier.
            throw badRequest("Category or supplier does not belong to this store");
        }
        return toResponse(load(storeId, id), true);
    }

    // -------------------------------------------------------------------- read

    @Transactional(readOnly = true)
    public ProductResponse get(long storeId, long productId, boolean includeCost) {
        return toResponse(load(storeId, productId), includeCost);
    }

    @Transactional(readOnly = true)
    public ProductPage search(long storeId, ProductSearch criteria, boolean includeCost) {
        if (criteria.sort() != null && !ProductRepository.isSortable(criteria.sort())) {
            throw badRequest("Unknown sort field '" + criteria.sort()
                    + "'. Use one of: name, sku, sellingPrice, createdAt");
        }
        int size = Math.min(Math.max(criteria.size(), 1), MAX_PAGE_SIZE);
        int page = Math.max(criteria.page(), 0);
        ProductSearch safe = new ProductSearch(criteria.q(), criteria.categoryId(), criteria.supplierId(),
                criteria.active(), criteria.sort(), criteria.ascending(), page, size);

        SearchResult result = products.search(storeId, safe);
        List<ProductResponse> items = result.rows().stream()
                .map(row -> toResponse(row, includeCost))
                .toList();
        int totalPages = (int) Math.ceil(result.totalItems() / (double) size);
        return new ProductPage(items, page, size, result.totalItems(), totalPages);
    }

    // -------------------------------------------------------------------- edit

    @Transactional
    public ProductResponse update(long storeId, long productId, ProductRequest request) {
        ProductRow current = load(storeId, productId);
        ProductData data = normalise(request);
        // Only check active status for values that are being changed, so an existing
        // (now inactive) category or supplier does not block unrelated edits.
        checkCategory(storeId, data.categoryId(), current.categoryId());
        checkSupplier(storeId, data.supplierId(), current.supplierId());

        try {
            products.update(storeId, productId, data);
        } catch (DuplicateKeyException e) {
            throw duplicateSku();
        } catch (DataIntegrityViolationException e) {
            throw badRequest("Category or supplier does not belong to this store");
        }
        return toResponse(load(storeId, productId), true);
    }

    // ------------------------------------------------------------- deactivate

    /** Products are never deleted: history (sales, batches) keeps pointing at them. */
    @Transactional
    public ProductResponse deactivate(long storeId, long productId) {
        load(storeId, productId);
        products.setActive(storeId, productId, false);
        return toResponse(load(storeId, productId), true);
    }

    @Transactional
    public ProductResponse activate(long storeId, long productId) {
        load(storeId, productId);
        products.setActive(storeId, productId, true);
        return toResponse(load(storeId, productId), true);
    }

    // ----------------------------------------------------------------- helpers

    private ProductRow load(long storeId, long productId) {
        return products.findById(storeId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    private void checkCategory(long storeId, Long categoryId, Long currentCategoryId) {
        if (categoryId == null || categoryId.equals(currentCategoryId)) {
            return;
        }
        boolean active = products.categoryActive(storeId, categoryId)
                .orElseThrow(() -> badRequest("Category not found in this store"));
        if (!active) {
            throw badRequest("Category is inactive");
        }
    }

    private void checkSupplier(long storeId, Long supplierId, Long currentSupplierId) {
        if (supplierId == null || supplierId.equals(currentSupplierId)) {
            return;
        }
        boolean active = products.supplierActive(storeId, supplierId)
                .orElseThrow(() -> badRequest("Supplier not found in this store"));
        if (!active) {
            throw badRequest("Supplier is inactive");
        }
    }

    /** Trims text, lower-cases the unit and defaults the minimum stock to zero. */
    private static ProductData normalise(ProductRequest r) {
        BigDecimal minStock = r.minStockLevel() != null ? r.minStockLevel() : BigDecimal.ZERO;
        return new ProductData(
                r.name().trim(),
                r.sku().trim(),
                r.unit().trim().toLowerCase(Locale.ROOT),
                r.categoryId(),
                r.supplierId(),
                r.purchasePrice(),
                r.sellingPrice(),
                minStock,
                r.leadTimeDays());
    }

    /** Cashiers must not see what the shop paid, so purchasePrice is hidden unless includeCost. */
    private static ProductResponse toResponse(ProductRow row, boolean includeCost) {
        return new ProductResponse(
                row.id(),
                row.name(),
                row.sku(),
                row.unit(),
                row.categoryId(),
                row.categoryName(),
                row.supplierId(),
                row.supplierName(),
                includeCost ? row.purchasePrice() : null,
                row.sellingPrice(),
                row.minStockLevel(),
                row.leadTimeDays(),
                row.effectiveLeadTimeDays(),
                row.active(),
                toUtc(row),
                row.updatedAt().atOffset(ZoneOffset.UTC));
    }

    /** Timestamps are stored in UTC; expose them with an explicit offset. */
    private static OffsetDateTime toUtc(ProductRow row) {
        return row.createdAt().atOffset(ZoneOffset.UTC);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException duplicateSku() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "A product with this SKU already exists in this store");
    }
}
