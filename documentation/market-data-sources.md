# Market price data sources: what was inspected (Prompt 18)

Inspection date: 28 November 2026. Method: web search and page fetches only. **No API call was made**
(no API key exists yet and the build sandbox cannot reach data.gov.in), so nothing below describes a response
that we received ourselves. Each item is marked VERIFIED (read on the named page), THIRD-PARTY (reported by
someone else) or NOT VERIFIED.

## 1. Candidate sources

### 1.1 data.gov.in (Open Government Data Platform India), AGMARKNET price data
- VERIFIED (data.gov.in page "Current Daily Price of Various Commodities from Various Markets (Mandi)",
  https://data.gov.in/resource/current-daily-price-various-commodities-various-markets-mandi):
  daily granularity; "wholesale maximum price, minimum price and modal price on daily basis"; "generated through
  the AGMARKNET Portal (http://agmarknet.gov.in)". The page text also says **"The API for this resource does not
  exist"** and names the sourced web service as "Variety-wise Daily Market Price". The dates shown on the page
  are 23/05/2013 and 23/04/2025.
- VERIFIED (page "Variety-wise Daily Market Prices Data of Commodity",
  https://www.data.gov.in/resource/variety-wise-daily-market-prices-data-commodity): same description, same origin.
- THIRD-PARTY (open-source code, an MCP server listing, a data.gov.in client package): the price API is reached as
  `https://api.data.gov.in/resource/<resource-id>?api-key=<key>&format=json&offset=0&limit=<n>` with optional
  `filters[<field>]=<value>`; the commonly cited resource id for this dataset is
  `9ef84268-d588-465a-a308-a864a43d0070`; record fields are `state, district, market, commodity, variety, grade,
  arrival_date, min_price, max_price, modal_price`.
- THIRD-PARTY (NIC Informatics article; the `datagovindia` package documentation): API access needs a registered
  data.gov.in user who generates a key (My Account page). A shared sample key circulates in third-party material
  and is reported to return only 10 records per request and to be rate limited (HTTP 429). **We do not use it.**
- NOT VERIFIED: the official help page "How to use datasets and APIs" (https://data.gov.in/help/how-use-datasets-apis)
  could not be opened from here, so the **official rate limits, terms of use, licence wording and the exact JSON
  response format (date format, whether prices are strings) are not confirmed.** Also not verified: that the
  resource id above is still active after the AGMARKNET portal upgrade.

### 1.2 AGMARKNET portal (agmarknet.gov.in), Directorate of Marketing and Inspection / NIC
- THIRD-PARTY: the portal was "technologically upgraded as Agmarknet Portal 2.0 in November, 2025"
  (global-agriculture.com summary); markets report arrivals and min/max/modal prices.
- THIRD-PARTY: AGMARKNET units are Rupees per Quintal for prices (AGMARKNET user manual copy; the CEDA Ashoka University
  Agmarknet tool README lists min/max/modal as "Rs. per Quintal"). 1 quintal = 100 kg.
- NOT VERIFIED: whether AGMARKNET offers an official programmatic API, and its terms of use. The public site provides
  report pages. **Scraping these pages is NOT done**: no permission for automated collection was found.

### 1.3 Other
- CEDA, Ashoka University publishes a monthly-updated, downloadable copy of Agmarknet data (academic project, not an
  official source; licence not checked). Possible source of historical data for experiments, to be checked first.
- e-NAM and the Department of Agriculture weekly price series were not inspected for this prompt.

## 2. What this means for the design
1. The official route is the data.gov.in API **with the team's own registered key**, kept in an environment variable
   (never in code, never a key found in third-party material). Whether it works for the mandi dataset today must be
   confirmed with one real call (section 4).
2. Because the API's availability is uncertain, **CSV upload and manual entry are first-class**: they work today and
   need no external service. They are stored privately per store, with a mandatory statement of where the data came from.
3. Public (official) rows and private (store) rows live in one table and are separated by `store_id` (NULL = public).
4. Prices are stored in the source's unit (QUINTAL for official data) with the unit recorded; no silent conversion.
5. Nothing is invented. Rows are only created by an import. Rows that are incomplete or inconsistent are rejected and
   counted, never repaired. Test data in the code base is clearly fake (fake commodity and place names).
6. Rejection rules: price not a positive number; minimum above maximum; modal outside minimum..maximum; date missing,
   unreal, before 2000 or in the future; unknown unit; wrong column count; duplicate inside the file.
   Rejecting modal-outside-range rows is OUR choice. If real data turns out to contain many such rows, review this rule.

## 3. Known limitations (state them in the paper)
- AGMARKNET records are wholesale prices from reporting mandis. They are not the shop's purchase prices of branded goods,
  and coverage differs by market and day. Not every mandi reports every day.
- A later correction of an already stored observation is not applied: the first stored value for the same market,
  commodity, variety, grade and date is kept and the repeat is counted as a duplicate.
- Mapping the shop's products to commodity names (for example "Onion") is a separate step planned with price trends.

## 4. What the team must do to finish the live integration
1. Register on data.gov.in, generate an API key (keep it secret), and read the official API help page.
2. Make ONE real call with `limit=1` and save the exact response (without the key) in this folder. Confirm: the field
   names, the date format, whether prices are text or numbers, and the HTTP status codes for a bad key and for rate limiting.
3. Write down the official rate limits and the licence/terms of use here, with the page URL and the date read.
4. Only then enable the scheduled import (`DATA_GOV_IN_API_KEY` set). Until then use CSV upload.
