package com.smartstock.product;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.product.ProductDtos.ProductPage;
import com.smartstock.product.ProductDtos.ProductRequest;
import com.smartstock.product.ProductDtos.ProductResponse;
import com.smartstock.product.ProductDtos.ProductSearch;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/products")
public class ProductController {

    private final ProductService products;
    private final StoreAccessService access;

    public ProductController(ProductService products, StoreAccessService access) {
        this.products = products;
        this.access = access;
    }

    @GetMapping
    public ProductPage search(
            @PathVariable long storeId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "name") String sort,
            @RequestParam(defaultValue = "true") boolean ascending,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return products.search(storeId,
                new ProductSearch(q, categoryId, supplierId, active, sort, ascending, page, size),
                caller.canViewCosts());
    }

    @GetMapping("/{productId}")
    public ProductResponse get(@PathVariable long storeId, @PathVariable long productId) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return products.get(storeId, productId, caller.canViewCosts());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse create(
            @PathVariable long storeId,
            @Valid @RequestBody ProductRequest request) {
        access.require(storeId, StoreRole.MANAGER);
        return products.create(storeId, request);
    }

    @PutMapping("/{productId}")
    public ProductResponse update(
            @PathVariable long storeId,
            @PathVariable long productId,
            @Valid @RequestBody ProductRequest request) {
        access.require(storeId, StoreRole.MANAGER);
        return products.update(storeId, productId, request);
    }

    @PostMapping("/{productId}/deactivate")
    public ProductResponse deactivate(@PathVariable long storeId, @PathVariable long productId) {
        access.require(storeId, StoreRole.MANAGER);
        return products.deactivate(storeId, productId);
    }

    @PostMapping("/{productId}/activate")
    public ProductResponse activate(@PathVariable long storeId, @PathVariable long productId) {
        access.require(storeId, StoreRole.MANAGER);
        return products.activate(storeId, productId);
    }
}
