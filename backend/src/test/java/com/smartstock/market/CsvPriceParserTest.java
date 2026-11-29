package com.smartstock.market;

import com.smartstock.market.CsvPriceParser.ParseResult;
import com.smartstock.market.MarketPriceRecord.PriceUnit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** All commodity and market names here are fake on purpose: no real price data is used in tests. */
class CsvPriceParserTest {

    private static final String HEADER =
            "State,District,Market,Commodity,Variety,Grade,Arrival_Date,Min_Price,Max_Price,Modal_Price";

    private static ParseResult parse(String... dataRows) {
        String csv = HEADER + "\n" + String.join("\n", dataRows);
        return CsvPriceParser.parse(csv, PriceUnit.QUINTAL);
    }

    private static String reason(ParseResult result, int index) {
        return result.rejectedSample().get(index).reason();
    }

    @Test
    void acceptsAValidRowAndKeepsExactValues() {
        ParseResult result = parse("Fakeland,Nowhere,Test Mandi,Fake Onion,Local,FAQ,28/11/2026,1800,2200,2000");

        assertFalse(result.refused());
        assertEquals(1, result.rowsRead());
        assertEquals(0, result.rejectedCount());
        MarketPriceRecord record = result.records().get(0);
        assertEquals("Fake Onion", record.commodity());
        assertEquals(LocalDate.of(2026, 11, 28), record.observationDate());
        assertEquals(new BigDecimal("2000.00"), record.modalPrice());
        assertEquals(PriceUnit.QUINTAL, record.unit());
    }

    @Test
    void acceptsIsoDatesAndQuotedCommas() {
        ParseResult result = parse("Fakeland,Nowhere,\"Test, Mandi\",Fake Salt,Local,FAQ,2026-11-27,10,20,15");

        assertEquals(1, result.records().size());
        assertEquals("Test, Mandi", result.records().get(0).market());
        assertEquals(LocalDate.of(2026, 11, 27), result.records().get(0).observationDate());
    }

    @Test
    void rejectsInconsistentPricesInsteadOfRepairingThem() {
        ParseResult result = parse(
                "Fakeland,Nowhere,Test Mandi,Fake Potato,Local,FAQ,28/11/2026,3000,2000,2500",
                "Fakeland,Nowhere,Test Mandi,Fake Rice,Local,FAQ,28/11/2026,100,200,900",
                "Fakeland,Nowhere,Test Mandi,Fake Atta,Local,FAQ,28/11/2026,-5,200,150");

        assertTrue(result.records().isEmpty());
        assertEquals(3, result.rejectedCount());
        assertEquals("The minimum price is higher than the maximum price", reason(result, 0));
        assertEquals("The modal price is outside the minimum-maximum range", reason(result, 1));
        assertEquals("The minimum price is not a valid number", reason(result, 2));
    }

    @Test
    void rejectsFutureAndImpossibleDates() {
        ParseResult result = parse(
                "Fakeland,Nowhere,Test Mandi,Fake Dal,Local,FAQ,28/11/2099,100,200,150",
                "Fakeland,Nowhere,Test Mandi,Fake Dal,Local,FAQ,29/02/2026,100,200,150");

        assertTrue(result.records().isEmpty());
        assertEquals("The date is in the future", reason(result, 0));
        assertEquals("The date is not a real calendar date", reason(result, 1));
    }

    @Test
    void rejectsDuplicateRowsInsideOneFileAndKeepsTheFirst() {
        String row = "Fakeland,Nowhere,Test Mandi,Fake Onion,Local,FAQ,28/11/2026,1800,2200,2000";
        ParseResult result = parse(row, row);

        assertEquals(2, result.rowsRead());
        assertEquals(1, result.records().size());
        assertEquals(1, result.rejectedCount());
        assertEquals("Duplicate of an earlier row in this file", reason(result, 0));
        assertEquals(3, result.rejectedSample().get(0).line()); // header is line 1
    }

    @Test
    void aBadRowDoesNotStopGoodRowsAroundIt() {
        ParseResult result = parse(
                "Fakeland,Nowhere,Test Mandi,Fake Onion,Local,FAQ,27/11/2026,1800,2200,2000",
                "Fakeland,Nowhere,Test Mandi,Fake Onion,Local,FAQ,28/11/2026,9,1,5",
                "Fakeland,Nowhere,Test Mandi,Fake Onion,Local,FAQ,29/11/2026,1900,2300,2100");

        assertEquals(2, result.records().size());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void refusesAFileWithoutRequiredColumns() {
        ParseResult result = CsvPriceParser.parse("Market,Commodity\nTest Mandi,Fake Onion", PriceUnit.QUINTAL);

        assertTrue(result.refused());
        assertTrue(result.records().isEmpty());
        assertFalse(result.fileErrors().isEmpty());
    }
}
