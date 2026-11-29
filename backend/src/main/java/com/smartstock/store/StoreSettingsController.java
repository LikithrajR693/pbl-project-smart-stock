package com.smartstock.store;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Currency;

@RestController
@RequestMapping("/api/stores/{storeId}/settings")
public class StoreSettingsController {

    private final JdbcClient jdbc;
    private final StoreAccessService access;

    public StoreSettingsController(JdbcClient jdbc, StoreAccessService access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping
    public StoreSettings get(@PathVariable long storeId) {
        access.require(storeId, StoreRole.OWNER);
        return jdbc.sql("""
                        SELECT id, name, address_line, city, district, state, postal_code, country,
                               latitude, longitude, timezone, currency_code, tax_rate_percent
                        FROM stores WHERE id = :storeId AND is_active = 1
                        """)
                .param("storeId", storeId)
                .query((rs, row) -> new StoreSettings(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("address_line"),
                        rs.getString("city"),
                        rs.getString("district"),
                        rs.getString("state"),
                        rs.getString("postal_code"),
                        rs.getString("country"),
                        rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"),
                        rs.getString("timezone"),
                        rs.getString("currency_code"),
                        rs.getBigDecimal("tax_rate_percent")))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
    }

    @PutMapping
    public StoreSettings update(@PathVariable long storeId, @Valid @RequestBody StoreSettingsRequest request) {
        access.require(storeId, StoreRole.OWNER);
        String timezone;
        try {
            timezone = ZoneId.of(request.timezone().trim()).getId();
        } catch (DateTimeException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid IANA timezone");
        }
        String currency;
        try {
            currency = Currency.getInstance(request.currency().trim().toUpperCase()).getCurrencyCode();
        } catch (IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a valid ISO 4217 currency code");
        }
        if ((request.latitude() == null) != (request.longitude() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Latitude and longitude must both be provided or both be empty");
        }

        jdbc.sql("""
                        UPDATE stores SET name = :name, address_line = :addressLine, city = :city,
                            district = :district, state = :state, postal_code = :postalCode,
                            country = :country, latitude = :latitude, longitude = :longitude,
                            timezone = :timezone, currency_code = :currency,
                            tax_rate_percent = :taxRate
                        WHERE id = :storeId AND is_active = 1
                        """)
                .param("storeId", storeId)
                .param("name", request.name().trim())
                .param("addressLine", clean(request.addressLine()))
                .param("city", clean(request.city()))
                .param("district", clean(request.district()))
                .param("state", clean(request.state()))
                .param("postalCode", clean(request.postalCode()))
                .param("country", request.country().trim())
                .param("latitude", request.latitude())
                .param("longitude", request.longitude())
                .param("timezone", timezone)
                .param("currency", currency)
                .param("taxRate", request.taxRatePercent())
                .update();
        return get(storeId);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record StoreSettings(
            long id,
            String name,
            String addressLine,
            String city,
            String district,
            String state,
            String postalCode,
            String country,
            BigDecimal latitude,
            BigDecimal longitude,
            String timezone,
            String currency,
            BigDecimal taxRatePercent) {
    }

    public record StoreSettingsRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 255) String addressLine,
            @Size(max = 100) String city,
            @Size(max = 100) String district,
            @Size(max = 100) String state,
            @Size(max = 12) String postalCode,
            @NotBlank @Size(max = 60) String country,
            @DecimalMin("-90.000000") @DecimalMax("90.000000") @Digits(integer = 3, fraction = 6) BigDecimal latitude,
            @DecimalMin("-180.000000") @DecimalMax("180.000000") @Digits(integer = 3, fraction = 6) BigDecimal longitude,
            @NotBlank @Size(max = 50) String timezone,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @NotNull @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2) BigDecimal taxRatePercent) {
    }
}
