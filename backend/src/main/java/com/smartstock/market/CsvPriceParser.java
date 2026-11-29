package com.smartstock.market;

import com.smartstock.market.MarketPriceRecord.InvalidPriceRecordException;
import com.smartstock.market.MarketPriceRecord.PriceUnit;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads market price files (CSV) strictly, with no framework dependencies.
 *
 * Principles
 *  - Nothing is guessed or filled in: a row either has every required value in a valid form
 *    or it is rejected with a reason. Missing prices are never replaced by averages or zeros.
 *  - Rows are rejected one by one, so one bad row does not lose the rest of the file; the
 *    caller reports how many were rejected and why (the first few reasons are kept).
 *  - Reasons never repeat the file's values back (they may contain private data).
 *  - Dates are day-first (dd/MM/yyyy, dd-MM-yyyy) or ISO (yyyy-MM-dd). A month-first date is
 *    never assumed: 03/04/2026 means 3 April.
 *
 * Accepted header names (case and spacing do not matter; text in brackets is ignored):
 *   state, district (optional), market (or mandi), commodity, variety (optional), grade (optional),
 *   arrival_date / date / observation_date, min_price, max_price, modal_price
 *   (the "Min_x0020_Price" style of the official XML/CSV downloads also works),
 *   unit (optional; otherwise the caller's default unit is used).
 *
 * The caller must limit the size of the uploaded file before passing the text in.
 */
public final class CsvPriceParser {

    public static final int MAX_ROWS = 100_000;
    public static final int MAX_REJECTED_DETAILS = 50;

    private static final Map<String, String> HEADER_ALIASES = new HashMap<>();

    static {
        alias("state", "state");
        alias("district", "district");
        alias("market", "market", "mandi", "market_name");
        alias("commodity", "commodity");
        alias("variety", "variety");
        alias("grade", "grade");
        alias("date", "arrival_date", "date", "observation_date", "price_date", "reported_date");
        alias("min", "min_price", "minimum_price", "min_x0020_price", "min");
        alias("max", "max_price", "maximum_price", "max_x0020_price", "max");
        alias("modal", "modal_price", "modal_x0020_price", "modal");
        alias("unit", "unit", "price_unit");
    }

    private static final Set<String> REQUIRED = Set.of("state", "market", "commodity", "date", "min", "max", "modal");

    private CsvPriceParser() {
    }

    public record RejectedRow(int line, String reason) {
    }

    /**
     * Outcome of reading a file.
     * rowsRead counts data rows (not the header, not blank lines).
     * If fileErrors is not empty the file as a whole was refused and records is empty.
     */
    public record ParseResult(
            int rowsRead,
            List<MarketPriceRecord> records,
            int rejectedCount,
            List<RejectedRow> rejectedSample,
            List<String> fileErrors) {

        public boolean refused() {
            return !fileErrors.isEmpty();
        }
    }

    private record RawRow(int line, List<String> fields) {
    }

    // ------------------------------------------------------------------ public

    public static ParseResult parse(String text, PriceUnit defaultUnit) {
        if (defaultUnit == null) {
            throw new IllegalArgumentException("defaultUnit is required");
        }
        List<String> fileErrors = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return refuse("The file is empty");
        }

        List<RawRow> rows = tokenize(text, fileErrors);
        if (!fileErrors.isEmpty()) {
            return new ParseResult(0, List.of(), 0, List.of(), List.copyOf(fileErrors));
        }
        if (rows.isEmpty()) {
            return refuse("The file is empty");
        }

        Map<String, Integer> columns = mapHeader(rows.get(0).fields(), fileErrors);
        if (!fileErrors.isEmpty()) {
            return new ParseResult(0, List.of(), 0, List.of(), List.copyOf(fileErrors));
        }
        int headerWidth = rows.get(0).fields().size();

        List<MarketPriceRecord> records = new ArrayList<>();
        List<RejectedRow> sample = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int rejected = 0;
        int dataRows = rows.size() - 1;

        for (int r = 1; r < rows.size(); r++) {
            RawRow row = rows.get(r);
            String problem = null;
            MarketPriceRecord record = null;

            if (row.fields().size() != headerWidth) {
                problem = "Wrong number of columns (expected " + headerWidth + ", found " + row.fields().size() + ")";
            } else {
                try {
                    record = toRecord(row.fields(), columns, defaultUnit);
                    if (!seen.add(record.naturalKey())) {
                        problem = "Duplicate of an earlier row in this file";
                        record = null;
                    }
                } catch (InvalidPriceRecordException e) {
                    problem = e.getMessage();
                }
            }

            if (record != null) {
                records.add(record);
            } else {
                rejected++;
                if (sample.size() < MAX_REJECTED_DETAILS) {
                    sample.add(new RejectedRow(row.line(), problem));
                }
            }
        }
        return new ParseResult(dataRows, List.copyOf(records), rejected, List.copyOf(sample), List.of());
    }

    // ------------------------------------------------------------ row to record

    private static MarketPriceRecord toRecord(List<String> f, Map<String, Integer> col, PriceUnit defaultUnit) {
        PriceUnit unit = col.containsKey("unit") ? parseUnit(f.get(col.get("unit")), defaultUnit) : defaultUnit;
        return new MarketPriceRecord(
                value(f, col, "commodity"),
                value(f, col, "variety"),
                value(f, col, "grade"),
                value(f, col, "state"),
                value(f, col, "district"),
                value(f, col, "market"),
                parseDate(value(f, col, "date")),
                parsePrice(value(f, col, "min"), "minimum price"),
                parsePrice(value(f, col, "max"), "maximum price"),
                parsePrice(value(f, col, "modal"), "modal price"),
                unit);
    }

    private static String value(List<String> fields, Map<String, Integer> col, String name) {
        Integer index = col.get(name);
        return index == null ? "" : fields.get(index);
    }

    static LocalDate parseDate(String raw) {
        String s = raw == null ? "" : raw.strip();
        try {
            if (s.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) {
                String[] p = s.split("-");
                return LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            }
            if (s.matches("\\d{1,2}[/-]\\d{1,2}[/-]\\d{4}")) {
                String[] p = s.split("[/-]");
                return LocalDate.of(Integer.parseInt(p[2]), Integer.parseInt(p[1]), Integer.parseInt(p[0]));
            }
            if (s.matches("\\d{1,2}-[A-Za-z]{3}-\\d{4}")) {
                String[] p = s.split("-");
                int month = monthNumber(p[1]);
                if (month > 0) {
                    return LocalDate.of(Integer.parseInt(p[2]), month, Integer.parseInt(p[0]));
                }
            }
        } catch (DateTimeException | NumberFormatException e) {
            throw new InvalidPriceRecordException("The date is not a real calendar date");
        }
        throw new InvalidPriceRecordException(s.isEmpty()
                ? "The date is missing"
                : "The date format is not recognised (use dd/mm/yyyy or yyyy-mm-dd)");
    }

    private static int monthNumber(String abbreviation) {
        String[] months = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"};
        String a = abbreviation.toLowerCase(Locale.ROOT);
        for (int i = 0; i < months.length; i++) {
            if (months[i].equals(a)) {
                return i + 1;
            }
        }
        return -1;
    }

    static BigDecimal parsePrice(String raw, String field) {
        String s = raw == null ? "" : raw.strip();
        if (s.isEmpty()) {
            throw new InvalidPriceRecordException("The " + field + " is missing");
        }
        String cleaned = s.replaceFirst("(?i)^(rs\\.?|inr|₹)", "").replace(",", "").replace(" ", "");
        if (cleaned.length() > 20 || !cleaned.matches("\\d+(\\.\\d+)?")) {
            throw new InvalidPriceRecordException("The " + field + " is not a valid number");
        }
        return new BigDecimal(cleaned);
    }

    static PriceUnit parseUnit(String raw, PriceUnit defaultUnit) {
        String s = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return defaultUnit;
        }
        s = s.replaceAll("^(rs\\.?|inr|₹)\\s*/?\\s*", "").replaceAll("^per\\s+", "").replace(".", "").strip();
        return switch (s) {
            case "quintal", "qtl", "q" -> PriceUnit.QUINTAL;
            case "kg", "kilogram", "kilo" -> PriceUnit.KG;
            case "tonne", "ton", "mt" -> PriceUnit.TONNE;
            default -> throw new InvalidPriceRecordException("The unit is not supported (use quintal, kg or tonne)");
        };
    }

    // ----------------------------------------------------------------- header

    private static Map<String, Integer> mapHeader(List<String> header, List<String> fileErrors) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String canonical = HEADER_ALIASES.get(normalizeHeader(header.get(i)));
            if (canonical == null) {
                continue;   // unknown columns are ignored
            }
            if (columns.put(canonical, i) != null) {
                fileErrors.add("The file has two columns meaning '" + canonical + "'");
            }
        }
        List<String> missing = new ArrayList<>();
        for (String required : REQUIRED) {
            if (!columns.containsKey(required)) {
                missing.add(required);
            }
        }
        if (!missing.isEmpty()) {
            java.util.Collections.sort(missing);
            fileErrors.add("Required column(s) not found: " + String.join(", ", missing));
        }
        return columns;
    }

    static String normalizeHeader(String header) {
        String s = header == null ? "" : header.replace("\uFEFF", "");
        s = s.replaceAll("\\(.*?\\)", "").toLowerCase(Locale.ROOT);
        s = s.replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return s;
    }

    // -------------------------------------------------------------- tokenizer

    /** RFC 4180 style: quoted fields, doubled quotes, line breaks inside quotes, CRLF or LF. */
    private static List<RawRow> tokenize(String text, List<String> fileErrors) {
        List<RawRow> rows = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        List<String> current = new ArrayList<>();
        boolean inQuotes = false;
        boolean fieldWasQuoted = false;
        int line = 1;
        int rowStartLine = 1;
        int quoteStartLine = 0;
        int n = text.length();
        int i = text.startsWith("\uFEFF") ? 1 : 0;

        for (; i < n; i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    field.append(c);
                }
            } else if (c == '"' && field.length() == 0 && !fieldWasQuoted) {
                inQuotes = true;
                fieldWasQuoted = true;
                quoteStartLine = line;
            } else if (c == ',') {
                current.add(field.toString());
                field.setLength(0);
                fieldWasQuoted = false;
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                current.add(field.toString());
                field.setLength(0);
                fieldWasQuoted = false;
                addRow(rows, current, rowStartLine);
                current = new ArrayList<>();
                line++;
                rowStartLine = line;
                if (rows.size() > MAX_ROWS + 1) {
                    fileErrors.add("The file has too many rows (maximum " + MAX_ROWS + ")");
                    return rows;
                }
            } else {
                field.append(c);
            }
        }

        if (inQuotes) {
            fileErrors.add("A quoted value starting on line " + quoteStartLine + " is never closed");
            return rows;
        }
        if (field.length() > 0 || !current.isEmpty() || fieldWasQuoted) {
            current.add(field.toString());
            addRow(rows, current, rowStartLine);
        }
        if (rows.size() > MAX_ROWS + 1) {
            fileErrors.add("The file has too many rows (maximum " + MAX_ROWS + ")");
        }
        return rows;
    }

    /** Blank lines (every field empty) are skipped. */
    private static void addRow(List<RawRow> rows, List<String> fields, int line) {
        boolean blank = true;
        for (String f : fields) {
            if (!f.isBlank()) {
                blank = false;
                break;
            }
        }
        if (!blank) {
            rows.add(new RawRow(line, fields));
        }
    }

    // ----------------------------------------------------------------- helpers

    private static void alias(String canonical, String... names) {
        for (String name : names) {
            HEADER_ALIASES.put(name, canonical);
        }
    }

    private static ParseResult refuse(String message) {
        return new ParseResult(0, List.of(), 0, List.of(), List.of(message));
    }
}
