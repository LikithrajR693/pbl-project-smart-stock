package com.smartstock.market;

import com.fasterxml.jackson.annotation.JsonProperty;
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
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Price trend for one commodity, calculated by the AI service from the market prices
 * this store can see (its own imported/manual rows plus public rows). Nothing is stored
 * and no prices are invented: with too little data the AI service says so.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/market-prices")
public class MarketTrendController {

    private static final int HISTORY_DAYS = 365;
    private static final int MAX_OBSERVATIONS = 5000;

    private final JdbcClient jdbc;
    private final StoreAccessService access;
    private final RestClient restClient;
    private final String apiKey;
    private final String serviceUrl;

    public MarketTrendController(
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

    @GetMapping("/trends")
    public JsonNode trend(
            @PathVariable long storeId,
            @RequestParam String commodity,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) String unit,
            @RequestParam(name = "horizonDays", defaultValue = "7") int horizonDays) {
        access.require(storeId, StoreRole.MANAGER);
        String commodityName = commodity == null ? "" : commodity.trim();
        if (commodityName.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "commodity is required");
        }
        if (horizonDays < 1 || horizonDays > 14) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Horizon must be between 1 and 14 days");
        }
        if (serviceUrl.isBlank() || apiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Price trends are not configured. Set AI_SERVICE_URL and AI_SERVICE_API_KEY on the backend.");
        }

        String timezone = jdbc.sql("SELECT timezone FROM stores WHERE id = :storeId AND is_active = 1")
                .param("storeId", storeId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
        ZoneId zone;
        try {
            zone = ZoneId.of(timezone);
        } catch (RuntimeException error) {
            throw new IllegalStateException("Store has an invalid time zone configuration", error);
        }
        LocalDate today = LocalDate.now(zone);

        // Own rows (store_id = this store) and public rows (store_id IS NULL) only; never another store's.
        List<PriceObservation> observations = jdbc.sql("""
                        SELECT commodity, market, district, observation_date,
                               min_price, max_price, modal_price, unit, source
                        FROM market_prices
                        WHERE (store_id = :storeId OR store_id IS NULL)
                          AND commodity = :commodity
                          AND observation_date >= :from
                          AND observation_date <= :today
                        ORDER BY observation_date DESC
                        LIMIT :limit
                        """)
                .param("storeId", storeId)
                .param("commodity", commodityName)
                .param("from", today.minusDays(HISTORY_DAYS))
                .param("today", today)
                .param("limit", MAX_OBSERVATIONS)
                .query((rs, row) -> new PriceObservation(
                        rs.getString("commodity"),
                        rs.getString("market"),
                        emptyToNull(rs.getString("district")),
                        rs.getObject("observation_date", LocalDate.class),
                        rs.getBigDecimal("min_price"),
                        rs.getBigDecimal("max_price"),
                        rs.getBigDecimal("modal_price"),
                        rs.getString("unit"),
                        rs.getString("source")))
                .list();
        if (observations.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "No recorded market prices for this commodity in the last " + HISTORY_DAYS + " days");
        }

        // The AI service never mixes markets or units. Say which choices exist instead of failing vaguely.
        String marketFilter = blankToNull(market);
        String unitFilter = blankToNull(unit);
        if (marketFilter == null) {
            Set<String> markets = new TreeSet<>();
            for (PriceObservation row : observations) {
                if (unitFilter == null || unitFilter.equalsIgnoreCase(row.unit())) {
                    markets.add(row.market());
                }
            }
            if (markets.size() > 1) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Prices for " + commodityName + " exist for several markets. Choose one market: "
                                + describe(markets));
            }
        }
        if (unitFilter == null) {
            Set<String> units = new TreeSet<>();
            for (PriceObservation row : observations) {
                if (marketFilter == null || marketFilter.equalsIgnoreCase(row.market())) {
                    units.add(row.unit());
                }
            }
            if (units.size() > 1) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Prices for " + commodityName + " are recorded in several units. Choose one unit: "
                                + describe(units));
            }
        }

        TrendRequest body = new TrendRequest(commodityName, marketFilter, unitFilter,
                today, horizonDays, observations);
        try {
            JsonNode response = restClient.post()
                    .uri(serviceUrl + "/api/v1/pricing/trends")
                    .header("X-API-Key", apiKey)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null || !response.isObject()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Price trend service returned an invalid response");
            }
            return response;
        } catch (ResourceAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Price trend service is unreachable", error);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 422) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "The recorded prices cannot be analysed for this selection (check market and unit)", error);
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Price trend service could not produce a result", error);
        }
    }

    /** At most ten names, so a long list cannot flood an error message. */
    private static String describe(Set<String> names) {
        List<String> shown = new ArrayList<>(names).subList(0, Math.min(names.size(), 10));
        String text = String.join(", ", shown);
        return names.size() > shown.size() ? text + " and " + (names.size() - shown.size()) + " more" : text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record PriceObservation(
            String commodity,
            String market,
            String location,
            @JsonProperty("observation_date") LocalDate observationDate,
            @JsonProperty("min_price") BigDecimal minPrice,
            @JsonProperty("max_price") BigDecimal maxPrice,
            @JsonProperty("modal_price") BigDecimal modalPrice,
            String unit,
            String source) {
    }

    private record TrendRequest(
            String commodity,
            String market,
            String unit,
            @JsonProperty("as_of") LocalDate asOf,
            @JsonProperty("horizon_days") int horizonDays,
            List<PriceObservation> observations) {
    }
}
