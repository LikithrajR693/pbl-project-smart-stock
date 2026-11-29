package com.smartstock.market;

import com.smartstock.market.MarketPriceDtos.ImportResponse;
import com.smartstock.market.MarketPriceDtos.MarketPriceResponse;
import com.smartstock.market.MarketPriceDtos.ManualPriceRequest;
import com.smartstock.market.MarketPriceDtos.PriceSearchResponse;
import com.smartstock.market.MarketPriceDtos.RejectedRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@Service
public class MarketPriceService {

    private static final int MAX_PAGE_SIZE = 100;

    private final MarketPriceRepository prices;

    public MarketPriceService(MarketPriceRepository prices) {
        this.prices = prices;
    }

    @Transactional
    public ImportResponse importCsv(long storeId, long userId, String fileName,
                                    String sourceDetail, MarketPriceRecord.PriceUnit defaultUnit,
                                    byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The CSV file is empty");
        }
        if (fileBytes.length > 5 * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "The CSV file exceeds 5 MB");
        }
        String text = new String(fileBytes, StandardCharsets.UTF_8);
        String safeFileName = fileName == null || fileName.isBlank() ? "market-prices.csv" : fileName;
        String safeSourceDetail = sourceDetail == null || sourceDetail.isBlank()
                ? "CSV upload: " + safeFileName
                : sourceDetail.trim();

        long importId = prices.createImport(storeId, userId, "CSV_UPLOAD", safeFileName, null,
                null);
        CsvPriceParser.ParseResult parsed = CsvPriceParser.parse(text,
                defaultUnit == null ? MarketPriceRecord.PriceUnit.QUINTAL : defaultUnit);

        if (parsed.refused()) {
            String summary = String.join("; ", parsed.fileErrors());
            prices.finishImport(importId, "FAILED", parsed.rowsRead(), 0, 0,
                    parsed.rejectedCount(), summary);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, summary);
        }

        int inserted = 0;
        int duplicate = 0;
        for (MarketPriceRecord record : parsed.records()) {
            if (prices.insertPrice(storeId, importId, record, "CSV_UPLOAD", safeSourceDetail)) {
                inserted++;
            } else {
                duplicate++;
            }
        }
        String status = parsed.rejectedCount() == 0 && duplicate == 0 ? "SUCCEEDED" : "PARTIAL";
        prices.finishImport(importId, status, parsed.rowsRead(), inserted, duplicate,
                parsed.rejectedCount(), null);

        return new ImportResponse(importId, status, parsed.rowsRead(), inserted, duplicate,
                parsed.rejectedCount(),
                parsed.rejectedSample().stream()
                        .map(row -> new RejectedRow(row.line(), row.reason())).toList(),
                safeFileName);
    }

    @Transactional
    public ImportResponse addManual(long storeId, long userId, ManualPriceRequest request) {
        MarketPriceRecord record = new MarketPriceRecord(
                request.commodity(), request.variety(), request.grade(), request.state(),
                request.district(), request.market(), request.observationDate(),
                request.minPrice(), request.maxPrice(), request.modalPrice(), request.unit());
        long importId = prices.createImport(storeId, userId, "MANUAL", null, null, null);
        boolean inserted = prices.insertPrice(storeId, importId, record, "MANUAL",
                request.sourceDetail());
        prices.finishImport(importId, inserted ? "SUCCEEDED" : "PARTIAL",
                1, inserted ? 1 : 0, inserted ? 0 : 1, 0, null);
        return new ImportResponse(importId, inserted ? "SUCCEEDED" : "PARTIAL",
                1, inserted ? 1 : 0, inserted ? 0 : 1, 0, List.of(), null);
    }

    @Transactional(readOnly = true)
    public PriceSearchResponse search(long storeId, String commodity, String state, String market,
                                      LocalDate from, LocalDate to, int page, int size) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The start date must not be after the end date");
        }
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        long total = prices.searchCount(storeId, commodity, state, market, from, to);
        List<MarketPriceResponse> items = prices.search(storeId, commodity, state, market,
                from, to, safePage, safeSize);
        int totalPages = (int) Math.ceil(total / (double) safeSize);
        return new PriceSearchResponse(items, safePage, safeSize, total, totalPages);
    }
}
