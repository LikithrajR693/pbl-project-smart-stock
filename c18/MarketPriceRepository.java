package com.smartstock.market;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;

@Repository
public class MarketPriceRepository {

    private final JdbcTemplate jdbc;

    public MarketPriceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long createImport(long storeId, long userId, String source, String fileName,
                             String resourceId, String errorSummary) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO market_price_imports
                    (store_id, source, status, file_name, resource_id, error_summary, triggered_by_user_id)
                    VALUES (?, ?, 'RUNNING', ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, storeId);
            ps.setString(2, source);
            ps.setString(3, fileName);
            ps.setString(4, resourceId);
            ps.setString(5, errorSummary);
            ps.setLong(6, userId);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("Market price import did not receive an id");
        }
        return key.longValue();
    }

    public void finishImport(long importId, String status, int read, int inserted,
                             int duplicate, int rejected, String errorSummary) {
        jdbc.update("""
                UPDATE market_price_imports
                SET status = ?, finished_at = CURRENT_TIMESTAMP,
                    rows_read = ?, rows_inserted = ?, rows_duplicate = ?,
                    rows_rejected = ?, error_summary = ?
                WHERE id = ?
                """, status, read, inserted, duplicate, rejected, errorSummary, importId);
    }

    public boolean insertPrice(long storeId, long importId, MarketPriceRecord record,
                               String source, String sourceDetail) {
        try {
            jdbc.update("""
                    INSERT INTO market_prices
                    (store_id, commodity, variety, grade, state, district, market,
                     observation_date, min_price, max_price, modal_price, unit, currency,
                     source, source_detail, import_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'INR', ?, ?, ?)
                    """,
                    storeId, record.commodity(), record.variety(), record.grade(),
                    record.state(), record.district(), record.market(), record.observationDate(),
                    record.minPrice(), record.maxPrice(), record.modalPrice(), record.unit().name(),
                    source, sourceDetail, importId);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public long searchCount(long storeId, String commodity, String state, String market,
                            LocalDate from, LocalDate to) {
        SearchSql sql = buildSearch(storeId, commodity, state, market, from, to);
        return jdbc.queryForObject("SELECT COUNT(*) FROM (" + sql.select + ") market_price_matches",
                sql.params.toArray(), Long.class);
    }

    public List<MarketPriceDtos.MarketPriceResponse> search(long storeId, String commodity,
            String state, String market, LocalDate from, LocalDate to, int page, int size) {
        SearchSql sql = buildSearch(storeId, commodity, state, market, from, to);
        sql.params.add(size);
        sql.params.add(page * size);
        return jdbc.query(sql.select + " ORDER BY observation_date DESC, commodity, market LIMIT ? OFFSET ?",
                sql.params.toArray(),
                (rs, rowNum) -> new MarketPriceDtos.MarketPriceResponse(
                        rs.getLong("id"),
                        rs.getString("commodity"),
                        rs.getString("variety"),
                        rs.getString("grade"),
                        rs.getString("state"),
                        rs.getString("district"),
                        rs.getString("market"),
                        rs.getObject("observation_date", LocalDate.class),
                        rs.getBigDecimal("min_price"),
                        rs.getBigDecimal("max_price"),
                        rs.getBigDecimal("modal_price"),
                        rs.getString("unit"),
                        rs.getString("currency"),
                        rs.getString("source"),
                        rs.getString("source_detail"),
                        rs.getObject("retrieved_at", java.time.LocalDateTime.class).toLocalDate()));
    }

    private SearchSql buildSearch(long storeId, String commodity, String state, String market,
                                  LocalDate from, LocalDate to) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, commodity, variety, grade, state, district, market, observation_date,
                       min_price, max_price, modal_price, unit, currency, source, source_detail, retrieved_at
                FROM market_prices
                WHERE (store_id IS NULL OR store_id = ?)
                """);
        java.util.ArrayList<Object> params = new java.util.ArrayList<>();
        params.add(storeId);
        if (commodity != null && !commodity.isBlank()) {
            sql.append(" AND LOWER(commodity) LIKE LOWER(?)");
            params.add("%" + commodity.trim() + "%");
        }
        if (state != null && !state.isBlank()) {
            sql.append(" AND LOWER(state) LIKE LOWER(?)");
            params.add("%" + state.trim() + "%");
        }
        if (market != null && !market.isBlank()) {
            sql.append(" AND LOWER(market) LIKE LOWER(?)");
            params.add("%" + market.trim() + "%");
        }
        if (from != null) {
            sql.append(" AND observation_date >= ?");
            params.add(from);
        }
        if (to != null) {
            sql.append(" AND observation_date <= ?");
            params.add(to);
        }
        return new SearchSql(sql.toString(), params);
    }

    private record SearchSql(String select, java.util.List<Object> params) {
    }
}
