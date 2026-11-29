# Prompt 18 handoff: market price data integration

## Added
- `006_market_prices.sql`: import audit table and store-scoped market observations.
- `MarketPriceRecord.java`: strict record validation and natural duplicate key.
- `CsvPriceParser.java`: RFC 4180-style CSV parsing, aliases, row rejection and duplicate detection.
- `MarketPriceDtos.java`: manual-entry, search, import and response DTOs.
- `MarketPriceRepository.java`: JDBC import and store-scoped market-price queries.
- `MarketPriceService.java`: transactional CSV/manual imports and paginated searches.
- `MarketPriceController.java`: owner/manager import endpoints and store-scoped read endpoint.
- `market-data-sources.md`: source inspection and live-integration limitations.

## API
- `POST /api/stores/{storeId}/market-prices/import` (multipart: `file`, optional `sourceDetail`, optional `defaultUnit`)
- `POST /api/stores/{storeId}/market-prices/manual`
- `GET /api/stores/{storeId}/market-prices?commodity=&state=&market=&from=&to=&page=&size=`

## Security
CSV and manual entry: OWNER or MANAGER. Reads: OWNER, MANAGER or CASHIER.
The controller depends on the Prompt 7 `StoreAccessService` contract.

## Scope and provenance
Public official observations use `store_id = NULL`. CSV and manual observations use the active store id.
Every private row and import requires provenance in `source_detail` or `file_name`.

## Apply
Run migrations `001` through `006` from the database directory. Set normal database environment variables.
The live data.gov.in integration remains intentionally disabled until a real API key and verified response exist.

## Not verified
The Java classes have not been compiled in the complete backend archive and no live database test was possible.
