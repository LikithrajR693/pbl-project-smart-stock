package com.smartstock.forecasting;

import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

@RestController
@RequestMapping("/api/stores/{storeId}/products")
public class ForecastController {

    private final JdbcClient jdbc;
    private final StoreAccessService access;
    private final RestClient restClient;
    private final String apiKey;
    private final String serviceUrl;

    public ForecastController(
            JdbcClient jdbc,
            StoreAccessService access,
            RestClient.Builder restClientBuilder,
            @Value("${smartstock.ai.base-url:}") String serviceUrl,
            @Value("${smartstock.ai.api-key:}") String apiKey) {
        this.jdbc = jdbc;
        this.access = access;
        this.serviceUrl = serviceUrl == null ? "" : serviceUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.restClient = restClientBuilder.build();
    }

    @GetMapping("/{productId}/forecast")
    public JsonNode forecast(
            @PathVariable long storeId,
            @PathVariable long productId,
            @RequestParam(name = "horizonDays", defaultValue = "30") int horizonDays) {
        access.require(storeId, StoreRole.MANAGER);
        if (horizonDays != 7 && horizonDays != 14 && horizonDays != 30) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Forecast horizon must be 7, 14, or 30 days");
        }
        if (serviceUrl.isBlank() || apiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Forecasting is not configured. Set AI_SERVICE_URL and AI_SERVICE_API_KEY on the backend.");
        }

        String timezone = jdbc.sql("""
                        SELECT s.timezone
                        FROM stores s
                        JOIN products p ON p.store_id = s.id
                        WHERE s.id = :storeId AND s.is_active = 1
                          AND p.id = :productId AND p.is_active = 1
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Active product not found in this store"));

        ZoneId zone;
        try {
            zone = ZoneId.of(timezone);
        } catch (RuntimeException error) {
            throw new IllegalStateException("Store has an invalid time zone configuration", error);
        }
        LocalDate today = LocalDate.now(zone);
        LocalDate from = today.minusDays(364);
        LocalDateTime fromUtc = from.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime untilUtc = today.plusDays(1).atStartOfDay(zone)
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        List<SalesDay> sales = jdbc.sql("""
                        SELECT si.invoice_date, SUM(sii.quantity) AS units_sold
                        FROM sales_invoices si
                        JOIN sales_invoice_items sii
                          ON sii.sales_invoice_id = si.id AND sii.store_id = si.store_id
                        WHERE si.store_id = :storeId
                          AND sii.product_id = :productId
                          AND si.status = 'CONFIRMED'
                          AND si.invoice_date >= :fromUtc
                          AND si.invoice_date < :untilUtc
                        GROUP BY si.invoice_date
                        ORDER BY si.invoice_date
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .param("fromUtc", fromUtc)
                .param("untilUtc", untilUtc)
                .query((rs, row) -> new SalesDay(
                        rs.getObject("invoice_date", LocalDateTime.class),
                        rs.getBigDecimal("units_sold")))
                .list();

        TreeMap<LocalDate, BigDecimal> byLocalDay = new TreeMap<>();
        for (SalesDay sale : sales) {
            LocalDate localDay = sale.invoiceDate().atZone(ZoneOffset.UTC)
                    .withZoneSameInstant(zone)
                    .toLocalDate();
            if (!localDay.isBefore(from) && !localDay.isAfter(today)) {
                byLocalDay.merge(localDay, sale.quantity(), BigDecimal::add);
            }
        }
        if (byLocalDay.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "No confirmed sales history is available for this product in the last 365 days");
        }

        List<ForecastSalesPoint> history = new ArrayList<>(byLocalDay.size());
        byLocalDay.forEach((day, quantity) -> history.add(new ForecastSalesPoint(day, quantity.doubleValue())));
        if (!byLocalDay.containsKey(today)) {
            history.add(new ForecastSalesPoint(today, 0));
        }
        ForecastRequest body = new ForecastRequest(Long.toString(storeId), Long.toString(productId), horizonDays, history);
        try {
            JsonNode response = restClient.post()
                    .uri(serviceUrl + "/api/v1/forecasting/predict")
                    .header("X-API-Key", apiKey)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null || !response.isObject()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Forecasting service returned an invalid response");
            }
            return response;
        } catch (ResourceAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Forecasting service is unreachable", error);
        } catch (RestClientResponseException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Forecasting service could not produce a result", error);
        }
    }

    private record SalesDay(LocalDateTime invoiceDate, BigDecimal quantity) {
    }

    private record ForecastSalesPoint(LocalDate date, double quantity) {
    }

    private record ForecastRequest(
            @JsonProperty("tenant_id") String tenantId,
            @JsonProperty("product_id") String productId,
            @JsonProperty("horizon_days") int horizonDays,
            List<ForecastSalesPoint> history) {
    }
}
