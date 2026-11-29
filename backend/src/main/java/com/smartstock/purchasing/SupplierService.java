package com.smartstock.purchasing;

import com.smartstock.purchasing.PurchasingDtos.SupplierPriceRequest;
import com.smartstock.purchasing.PurchasingDtos.SupplierPriceResponse;
import com.smartstock.purchasing.PurchasingDtos.SupplierRequest;
import com.smartstock.purchasing.PurchasingDtos.SupplierResponse;
import com.smartstock.purchasing.SupplierRepository.PriceRow;
import com.smartstock.purchasing.SupplierRepository.SupplierData;
import com.smartstock.purchasing.SupplierRepository.SupplierRow;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class SupplierService {

    private final SupplierRepository suppliers;

    public SupplierService(SupplierRepository suppliers) {
        this.suppliers = suppliers;
    }

    @Transactional(readOnly = true)
    public List<SupplierResponse> list(long storeId, String query, boolean includeInactive) {
        return suppliers.list(storeId, query, includeInactive).stream()
                .map(SupplierService::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public SupplierResponse get(long storeId, long supplierId) {
        return toResponse(load(storeId, supplierId));
    }

    @Transactional
    public SupplierResponse create(long storeId, SupplierRequest request) {
        try {
            long id = suppliers.insert(storeId, data(request));
            return get(storeId, id);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A supplier with this name already exists");
        }
    }

    @Transactional
    public SupplierResponse update(long storeId, long supplierId, SupplierRequest request) {
        load(storeId, supplierId);
        try {
            if (suppliers.update(storeId, supplierId, data(request)) != 1) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Supplier not found");
            }
            return get(storeId, supplierId);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A supplier with this name already exists");
        }
    }

    @Transactional
    public SupplierResponse deactivate(long storeId, long supplierId) {
        load(storeId, supplierId);
        suppliers.setActive(storeId, supplierId, false);
        return get(storeId, supplierId);
    }

    @Transactional(readOnly = true)
    public List<SupplierPriceResponse> currentPrices(long storeId, long supplierId) {
        load(storeId, supplierId);
        return suppliers.currentPrices(storeId, supplierId).stream()
                .map(SupplierService::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SupplierPriceResponse> priceHistory(long storeId, long supplierId, long productId) {
        load(storeId, supplierId);
        return suppliers.priceHistory(storeId, supplierId, productId).stream()
                .map(SupplierService::toResponse)
                .toList();
    }

    @Transactional
    public SupplierPriceResponse recordPrice(
            long storeId,
            long supplierId,
            long userId,
            SupplierPriceRequest request) {
        SupplierRow supplier = load(storeId, supplierId);
        if (!supplier.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot record a price for an inactive supplier");
        }
        boolean activeProduct = suppliers.productActive(storeId, request.productId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Product not found in this store"));
        if (!activeProduct) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product is inactive");
        }
        long id = suppliers.insertPrice(
                storeId, supplierId, request.productId(), request.unitPrice().setScale(2),
                request.effectiveDate() == null ? LocalDate.now(ZoneOffset.UTC) : request.effectiveDate(),
                request.note() == null || request.note().isBlank() ? null : request.note().trim(),
                userId);
        PriceRow row = suppliers.findPrice(storeId, id)
                .orElseThrow(() -> new IllegalStateException("Recorded supplier price could not be loaded"));
        return toResponse(row);
    }

    private SupplierRow load(long storeId, long supplierId) {
        return suppliers.findById(storeId, supplierId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Supplier not found"));
    }

    private static SupplierData data(SupplierRequest request) {
        return new SupplierData(
                request.name().trim(),
                clean(request.contactPerson()),
                clean(request.phone()),
                request.email() == null ? null : request.email().trim().toLowerCase(),
                clean(request.address()),
                request.defaultLeadTimeDays() == null ? 1 : request.defaultLeadTimeDays(),
                clean(request.notes()));
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static SupplierResponse toResponse(SupplierRow row) {
        return new SupplierResponse(
                row.id(), row.name(), row.contactPerson(), row.phone(), row.email(), row.address(),
                row.defaultLeadTimeDays(), row.notes(), row.active(),
                row.createdAt().atOffset(ZoneOffset.UTC), row.updatedAt().atOffset(ZoneOffset.UTC));
    }

    private static SupplierPriceResponse toResponse(PriceRow row) {
        return new SupplierPriceResponse(
                row.id(), row.supplierId(), row.productId(), row.productName(), row.sku(), row.unitPrice(),
                row.effectiveDate(), row.note(), row.recordedByName(), row.recordedAt().atOffset(ZoneOffset.UTC));
    }
}
