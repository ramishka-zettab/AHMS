# Medicine catalogue API (AHMS-80)

Every call needs a full `catalogue.manage` grant; a limited grant is refused. The catalogue holds no stock
quantities: stock changes only through the ledger.

| Call | What it does |
|---|---|
| `GET /api/v1/pharmacy/items?form=&page=&size=` | medicines (items with a form), by name |
| `GET /api/v1/pharmacy/items/{id}` | one medicine; `formLocked` once stock or a transfer refers to it |
| `POST /api/v1/pharmacy/items` | add; the code comes from the `MEDICINE_CODE` number sequence |
| `PUT /api/v1/pharmacy/items/{id}` | change, with `lockVersion`; `active: false` withdraws it (nothing is deleted) |
| `POST /api/v1/pharmacy/items/import/check` | multipart `file`; reports what an import would do and writes nothing |
| `POST /api/v1/pharmacy/items/import` | multipart `file`; checks again and adds the good rows |

`409` means someone else changed the medicine or took its name. Rule failures are `400` field errors.

## Rules

- Name (English) unique among medicines, ignoring case and extra spaces. Put the strength in the name.
- Four safety flags, each answered; none has a default.
- `boughtFactor`: base units in one bought unit, from 1 to the setting `limits.medicine_conversion_max`, at most
  three decimals. The base unit's factor is 1 and cannot be changed to another unit later.
- Cost above zero and selling price not below it, both LKR per dispensing unit. Reorder level zero or more, in base
  units, for the pharmacy counter.
- Forms and units are codes of the reference lists `medicine_form` and `stock_unit`. `medicine_form` starts empty:
  someone with `settings.edit` adds the hospital's forms before the first medicine.

## Import file

CSV (comma separated, UTF-8) or XLSX with one visible sheet. Row 1 holds these headers, in any order:

`name_en, form, rx_only, contains_metal, visha, external_only, bought_unit, bought_factor, base_unit,
dispensed_unit, cost_price, sale_price, reorder_level`, and optionally `name_si, name_ta, name_sanskrit,
dispensed_factor`.

- Flags are `YES` or `NO`. Numbers are plain decimals (no thousands separator).
- Any other column (a quantity, batch or expiry, say) means nothing is imported, and the column is named. Stock has
  its own file, below.
- A row with cells past the last heading is rejected (quote a value that contains a comma).
- Rows are added, never changed: a row whose name exists is rejected. Two rows with the same name are both rejected.
- Cells holding an error such as `#N/A`, formula cells, and names starting with `=`, `+`, `-` or `@`, are rejected.
- Limits: 2 MB, 2,000 rows and 20 MB unpacked (`ahms.catalogue.import`), 30 columns,
  500 characters in a cell, cells in column order, XML nested
  no deeper than a spreadsheet program writes it. The file is read in memory and never stored.
- Excel can turn Sinhala and Tamil into `?` when saving as CSV; use XLSX for those.

A reverse proxy in front of the app must allow a 21 MB request body, the server's upload ceiling (`spring.servlet.multipart`; nginx defaults to 1 MB; AHMS-45).

## Opening stock (AHMS-265)

For the stock already on the pharmacy counter's shelves. It needs a full `inventory.receive` grant; the counter has
no store-scope level ([stock](../modules/M05-stock.md)).

| Call | What it does |
|---|---|
| `POST /api/v1/pharmacy/opening-stock/check` | multipart `file`; reports what an import would do and writes nothing |
| `POST /api/v1/pharmacy/opening-stock/import` | multipart `file`; checks again and posts the good rows together |

Columns, all required: `name_en, batch_no, expiry_date, quantity, unit`. The same file rules and limits as above apply.

- `name_en` is an active medicine already in the catalogue. `unit` is one of its own units (`BOTTLE`, `ML`).
- `expiry_date` is `yyyy-mm-dd` or, in XLSX, a date cell whose format shows the day and the year (a cell showing
  `Dec-27` or `28-Jun` is rejected: the spreadsheet filled in the missing part by itself). A date that has passed is rejected.
- In both files, a cell the spreadsheet shows as a date or time is rejected in every column but `expiry_date`: typing
  `MAR27` as a batch, or `1/2` as a quantity, makes the spreadsheet store a day count instead.
- In both files a hidden or filtered-out row is rejected, and so is a name or `batch_no` held as a number that may be
  shown differently (a number format other than General or Text, or more than 11 digits): use a text cell.
- `quantity` is above zero and comes to at most three decimals in the base unit.
- A batch the counter already has is rejected, so importing a file again adds nothing. So are two rows with the same
  medicine and batch: add them up into one.
- Each batch is a `RECEIPT` with reference type `OPENING_STOCK` and the file's SHA-256, available at once, at the
  medicine's cost price per base unit. A mistake is corrected through the stock ledger, never edited.
