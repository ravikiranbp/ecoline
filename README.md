# EuroLine

Phase 1 includes staff account management. Phase 2 includes category navigation, channel-specific catalog and ADMIN product/category management; real S3 verification and production-like load testing remain on hold. Phase 3 adds inventory adjustments, a retail cart and corporate inquiries. Phase 4 adds retail payment-link requests and manual order handling; WhatsApp delivery (Phase 5) is built but switched off until the client's WhatsApp Business account is ready. See **Project status and roadmap** below for what is done and what is left. No third-party product data or images are included.

## Client confirmations and work on hold

- **Phase 1 / deployment:** confirm hosting, HTTPS, trusted reverse-proxy settings, edge and staff-login rate limits, database roles, backups and monitoring.
- **Phase 2 / media and scale:** provide a dedicated S3-compatible test bucket and restricted access outside chat; verify uploads and deletion against the real provider. Review older orphaned objects before any deletion. Approve production-like load testing, including cold caches, inventory contention and checkout. Catalog caching is implemented; production validation remains open.
- **Phase 3 / corporate and carts:** decide corporate product-combination inventory rules and inquiry retention/privacy. Provide an accessible alternative contact method for the visual inquiry challenge. Guest cart database cleanup remains open.
- **Phase 4 / orders and privacy:** guest orders and their details are to be retained without automatic deletion; confirm privacy, legal, accounting, audit and backup obligations before deployment. Confirm final cancellation times and operational handling of payments received after reservation expiry; external payment links must expire in time. Automatic external payment verification, returns and refunds are not implemented.
- **Customer accounts:** select OTP delivery providers and authentication setup. SMS provider is undecided; WhatsApp Business Cloud API and email through an Outlook-compatible provider are on hold. Public signup, contact verification and password recovery remain unavailable until secure verification is implemented. Sign-in requires an existing verified account; no customer provisioning flow is provided. The requested account-data retention is indefinite, subject to the final privacy policy. Previously placed guest orders are never linked to an account.
- **Phase 5 / WhatsApp notifications:** the outbox worker, Cloud API provider, development mock, retries and dead-letter handling are implemented but disabled by default. Obtain a WhatsApp Business Cloud API account, phone number ID, access token and two approved templates, then validate against the real API before enabling `CLOUD_API`.
- **Phase 6 / Manager.io:** the API2 client, outbox processor, reconciler and admin screens are implemented but disabled by default and not verified against a real Manager instance. Provide API access to a test Manager business, the retail customer UUID and item keys; confirm the sales-invoice body fields and that `PUT` to a new key creates an invoice. Stock ownership: with `MANAGER_STOCK_MASTER=true` Manager.io is the stock master (see **Manager.io synchronization**); confirm the client uses Manager Cloud or Server. Syncing every few minutes narrows but cannot fully remove overselling between channels; staff confirm stock before payment and per-product online buffers cover the gap.
- **Open decisions: restock, stock corrections and price source (to revisit with the client and their accountant).**
  1. **Restock entered on the website:** what should be created in Manager.io? Options:
     - a goods receipt (quantity only; the accountant adds the supplier bill later)
     - a purchase invoice (staff enter the supplier and cost price)
     - nothing (staff restock in Manager.io only)
  2. **Stock reductions entered on the website** (damage, loss, count corrections): an inventory write-off in Manager.io, or a website-only change with staff fixing Manager.io manually?
  3. **Base price (MRP) source:** staff edit it on the website (current behaviour), or take Manager.io's selling price for each item?

  Until these are decided:
  - While Manager.io is the stock master, stock for **products linked to Manager.io** can only be changed in Manager.io. The website blocks local adjustments for them, because the sync would otherwise revert them.
  - Unlinked products and stores without stock-master mode keep using website adjustments.
  - Prices and discounts are maintained on the website.

## Project status and roadmap

### Phase completion

| Phase | Status | What is left |
|---|---|---|
| **1. Staff accounts and security** | ✅ Built | Deployment decisions: hosting, HTTPS, reverse proxy, database roles, backups and monitoring. |
| **2. Catalog** (categories, products, images, caching) | ✅ Built | Verification with a real S3 image bucket and production-like load testing (no bucket or approval yet). |
| **3. Inventory, retail cart, corporate inquiries** | ✅ Built | Guest cart cleanup (can be built now); corporate product-combination stock rules and inquiry retention (client decisions). |
| **4. Checkout and manual order handling** (Pay via Link) | ✅ Built | Automatic payment verification, returns and refunds (blocked: payment gateway). |
| **Customer accounts** | 🟡 Partly built | Sign-in, account carts and order history work. Sign-up, contact verification and password recovery wait for an SMS, WhatsApp or email code provider. |
| **5. WhatsApp notifications** | 🟡 Built, switched off | Needs a WhatsApp Business Cloud API account, phone number ID, access token and two approved templates. |
| **6. Manager.io sync and stock master** | 🟡 Built, switched off | Needs testing against a real Manager account and the three open decisions above (restock document, stock reductions, price source). |
| **Additions after the phases** | ✅ Built | Arabic interface (RTL), phone and tablet layouts, product pages with verified reviews and recommendations, search/filters/sort/popularity, themed dropdowns and dialogs, discounts, product editor (images, pricing, stock), case-insensitive emails, shopper-friendly checkout (phone formats, Kuwait address, autofill), Arabic-aware search, staff inventory/orders tools and dashboard alerts, temporary demo-link guide. |

### Backlog: can be built without client details

These come from comparing EuroLine with large marketplaces (Amazon.in) and from the open items above. Each one can be built with the information we already have.

**Quick wins**

| # | Feature | What it does | How it would be built |
|---|---|---|---|
| 1 | **Buy Now** | Skips the cart and goes straight to checkout for one product. | Product-page button that creates a single-item checkout through the existing cart and idempotent checkout API. |
| 2 | **Recently viewed and Share** | A "Recently viewed" row on product and home pages; a Share button. | Recently viewed stored on the device (no backend). Share uses the phone's native share sheet, with copy-link as the fallback. |
| 3 | **Floating WhatsApp help button** | One tap to message the store from any page. | Uses the existing `STORE_WHATSAPP_NUMBER` setting (hidden while empty); opens a `wa.me` link with the product or order number filled in. |
| 4 | **Guest cart cleanup** | Old abandoned guest carts are deleted instead of kept forever. | Scheduled job in the cart module removing guest carts unchanged for a set period (for example 30 days); carts never hold stock, so nothing is released. |
| 5 | **Staff login rate limiting** | Slows password-guessing on the staff login. | Per-address and per-account attempt limits stored in PostgreSQL, like the existing checkout and inquiry limits, with `ProblemDetail` 429 responses. Still configure limits at the hosting edge too. |

**Shopping features**

| # | Feature | What it does | How it would be built |
|---|---|---|---|
| 6 | **Wishlist** | Customers save products for later. | Stored on the device for guests; a `wishlist_items` table for signed-in customers, merged on sign-in. Heart icon on cards and product pages. |
| 7 | **Frequently bought together** | "Add all to cart" bundle on the product page. | Built from the existing "customers also bought" order data, adding all items to the cart in one call. |
| 8 | **Review extras** | "Helpful" votes, report a review, filter reviews by star rating. | Vote and report tables in the reviews module (one vote per account or device); reported reviews return to the staff moderation queue. |
| 9 | **Warranty, returns and "What's in the box"** | Clear icons and lists on the product page. | Structured product fields edited in the product editor and shown on the product page. |
| 10 | **Save for later and cart recommendations** | Move cart items to a "saved" list; suggestions in the cart. | A saved-items flag in the cart module; recommendations reuse the also-bought endpoint. |
| 11 | **Order tracking** | Confirmed → Shipped → Out for delivery → Delivered, visible to staff and customers. | New fulfilment statuses after "Confirmed", audited, with a timeline on the order and account pages. WhatsApp updates follow once Phase 5 is live. |
| 12 | **Coupon codes** | Codes such as `EID10` at checkout. | A promotions table (amount or percent, start/end, usage limits, minimum order) validated at checkout alongside the existing discounts. |
| 13 | **Home page merchandising** | Banners staff can edit; "Today's deals", "New arrivals" and "Best sellers" rows. | Staff-managed banners with images and links; rows built from discounts, product dates and the popularity data. |
| 14 | **Search engines and link previews** | Products appear well in Google and in WhatsApp link previews. | Readable product web addresses, product data for search engines (price, availability, rating), page titles and descriptions, a sitemap; pre-rendered product pages later. |
| 15 | **Product variants** | One product page with colour or storage options, each with its own price and stock. | A product-family model in the catalog with variant options; cart, checkout, inventory and Manager.io item mapping per variant. This is the largest item. |
| 16 | **Policy pages** | Returns, warranty, privacy and terms pages linked from the footer. | Pages built now with placeholder text; the client provides the final wording (see below). |

### Blocked until the client provides details

| Item | What is needed |
|---|---|
| **Online payment** (KNET, cards) and **buy now, pay later** (Tabby, Tamara) | A payment-gateway merchant account (for example MyFatoorah or Tap) and test credentials. |
| **Customer sign-up and password recovery** | A provider for one-time codes by SMS, WhatsApp or email. |
| **Automatic WhatsApp messages and back-in-stock/price-drop alerts** | WhatsApp Business Cloud API account and approved message templates (Phase 5). |
| **Manager.io going live** | API access to a test business, the retail customer and item keys, the client's Manager edition, and the three open decisions above. |
| **Delivery fees, delivery areas and a free-delivery progress bar** | The client's delivery rules: areas served, fees, free-delivery threshold and cut-off times. |
| **Image storage, hosting, backups and monitoring** | A chosen hosting and S3-compatible storage provider with access arranged outside chat. |
| **Policy wording and data retention** | Returns, warranty, privacy and terms text; retention rules for orders, inquiries and accounts. |
| **Corporate product-combination stock rules** | How bundled corporate requests should reserve stock. |
| **Quick reviews** | The Kuwait area list used at checkout (`frontend/src/app/shared/kuwait-areas.ts`) and the Arabic search word list (`SearchText.java`). |

Do not share API keys, passwords, phone numbers or other credentials in chat.

## Prerequisites

- Java 25 and Maven
- Node.js supported by Angular 22
- PostgreSQL 19 (or Docker Compose for local development)
- Internet access to the public registries. The project uses only public registries, regardless of machine-level configuration:
  - npm uses `registry.npmjs.org`, set in `frontend/.npmrc`.
  - Maven uses Maven Central only, through `backend/.mvn/settings.xml`, which `backend/.mvn/maven.config` loads automatically.
  - Run Maven from `backend/` so these settings are picked up.

## Local development

Supply `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PASSWORD` through your environment or an uncommitted `.env`, then run `docker compose up -d` to start PostgreSQL 19. Optional services use Compose profiles: `docker compose --profile dev up -d` adds MailHog (SMTP `127.0.0.1:1025`, UI `http://127.0.0.1:8025`) for development email capture, and `--profile redis` adds Redis 8, which requires `REDIS_PASSWORD`. The application does not use Redis or send email yet. Compose uses a new `postgres19_data` volume; data in an older PostgreSQL 17 volume is not migrated automatically and requires `pg_dump`/restore or `pg_upgrade`.

Set `DATABASE_URL` to a PostgreSQL JDBC URL, and set `DATABASE_USER` and `DATABASE_PASSWORD`. Run `mvn test` and `mvn spring-boot:run` from `backend`. Flyway runs the identity, customer, audit, event registry, shared-session, catalog, inventory, cart, corporate, ordering and Manager.io mapping migrations. Set `SESSION_COOKIE_SECURE=false` only for local HTTP development; production must use HTTPS and the secure default.

From `frontend`, run `npm ci`, `npm test -- --watch=false`, and `npm start`.

**Temporary demo link for the client:** see [docs/demo-tunnel.md](docs/demo-tunnel.md) for a step-by-step guide to sharing the app running on your computer through a Cloudflare quick tunnel (`ALLOWED_HOSTS=.trycloudflare.com` with `start.cmd`).

**VS Code:** `.vscode/launch.json` has two backend run configurations for a PostgreSQL server on the same machine (`localhost:5432`, database `euroline_db`, user `euroline_admin`). Use **"EuroLine backend (remote DB, first run: create admin)"** once on an empty database; it also prompts for the first administrator's email, name and password. After that, use **"EuroLine backend (remote DB)"**. Passwords are prompted at launch (hidden) and never stored in the file. Change `DATABASE_URL` or `DATABASE_USER` there if your database differs; `euroline_admin` must own the database and its `public` schema (`ALTER DATABASE euroline_db OWNER TO euroline_admin; ALTER SCHEMA public OWNER TO euroline_admin;`, run once as `postgres`).

### Running on a laptop with PostgreSQL

**One command:** from the project folder, run `start.cmd` on Windows (PowerShell, Command Prompt, the VS Code terminal or double-click; it runs the script with Git Bash) or `./start.sh` in Git Bash, Linux or macOS. Running `./start.sh` directly in PowerShell only opens the file. It checks the prerequisites; starts PostgreSQL if it is not running (Windows service, `systemctl`, Homebrew, or `pg_ctl` when `PGDATA` is set); creates `euroline_db` if missing; asks for the database password; on a fresh database asks for the first administrator; builds and starts the backend, installs and starts the frontend, waits until both respond and opens http://localhost:4200. Press **Ctrl+C** to stop everything it started. Logs are in `.run/`. Settings such as `DB_USER`, `DB_PORT`, `DB_PASSWORD` or `PG_BIN` can be set as environment variables or in a git-ignored `.env.local` file; run `./start.sh --help` for the list.

The manual steps below do the same with VS Code.

1. **Install:** JDK 25, Maven, Node.js 22 or newer, Git, and VS Code with the **Extension Pack for Java**.
2. **Clone and install the frontend:**
   ```powershell
   git clone https://github.com/ravikiranbp/ecoline.git
   cd ecoline\frontend
   npm ci
   ```
3. **Make sure the database exists and is empty** (skip if already created):
   ```powershell
   psql -h localhost -U postgres -c "CREATE DATABASE euroline_db;"
   ```
4. **Start the backend:** open the `ecoline` folder in VS Code, go to **Run and Debug**, and choose **"EuroLine backend (remote DB, first run: create admin)"**. Enter the database password and the admin email, name and password (at least 12 characters). On startup Flyway creates all tables, the admin account is created and the 60 demo products are seeded.
5. **From then on**, use **"EuroLine backend (remote DB)"**. The first-run configuration fails once an administrator exists.
6. **Start the frontend:** run `npm start` in `ecoline\frontend`, open http://localhost:4200 and sign in at `/admin`.
7. **Demo data:** stock starts at 0; add it on the **Inventory** page. Products show "No image" until you upload WebP images on the **Catalog** page; they are stored in an `euroline-images` folder in your home directory (development only).

If the laptop is not on a corporate network, Maven and npm download dependencies from the public registries.
The development server proxies `/api` to the backend on port 8080. Open `/admin` to sign in and manage staff. In production, serve the frontend and API on the same origin or configure an equivalent reverse proxy.

## Staff security

The backend uses database-backed staff credentials, BCrypt, role-based method security and CSRF-protected sessions. For one-time initial provisioning on an empty database, set `STORE_BOOTSTRAP_ENABLED=true`, `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_DISPLAY_NAME`, and `BOOTSTRAP_ADMIN_PASSWORD` in the process environment and start one instance. The password must contain at least 12 characters and at most 72 UTF-8 bytes. The bootstrap operation is audited and fails if any staff account exists. Remove the bootstrap variables and restart normally after provisioning; never commit them.

Obtain a token from `GET /api/session/csrf`, submit it in the returned header with form fields `username` and `password` to `POST /api/admin/session`, and obtain a fresh token after login. `DELETE /api/admin/session` requires a CSRF token. ADMIN-only `GET /api/admin/users` accepts `after` and `limit` for cursor pagination; `POST /api/admin/users` creates an account; and `PUT /api/admin/users/{id}` replaces `displayName`, `enabled`, and `roles`, with an optional new `password`. Email is immutable. Updates are audited, cannot remove the last enabled administrator, and revoke the user's sessions.

**Emails are case-insensitive.** Staff and customer emails are stored trimmed and lower-case by database triggers (migrations V34 and V35), so an SQL insert or import with capitals still works. Logins ignore letter case and surrounding spaces, order and inquiry emails are saved in lower case, and every email box in the app converts letters to lower case as you type.

Sessions are persisted in PostgreSQL for use across application instances. Security-sensitive requests recheck the account's version, so an already-loaded session cannot retain an old role after an account update. Provision a separate migration owner and a restricted application database role in production: database administrators can alter audit protections. Review session serialization compatibility before rolling upgrades, and configure login rate limiting and TLS at the deployment boundary.

## PostgreSQL integration test

Use a **dedicated empty disposable database**, not a development or production database. Set `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, and `EUROLINE_PG_TEST=true`, then run `mvn "-Dtest=PostgresIntegrationTests,ImageDeletionIntegrationTests" test` from `backend`. This runs Flyway and writes test accounts, audit records, sessions and deletion jobs; it does not delete them. It includes eight buyers concurrently checking out the last unit of a product (exactly one succeeds, stock is never oversold), the order SSE stream, and the notification worker with a stub provider. These tests are skipped unless explicitly enabled.

With Docker available, `mvn -Ptestcontainers "-Dtest=MigrationContainerTests" test` starts a throwaway PostgreSQL 19 container and verifies that all module migrations apply. The profile is opt-in because the Testcontainers artifacts must be available from your Maven repository; without the profile, the test is not compiled. `ModularityTests` runs `ApplicationModules.verify()` in the default build.

## Sample catalog (development only)

Set `SAMPLE_DATA_ENABLED=true` to insert 60 generic, unbranded electronics products in six categories (Laptops, Smartphones, Monitors, Audio, Networking, Accessories) on startup, from `backend/src/main/resources/sample-data/catalog.json`. The descriptions and specifications are original demo content. Items cover Retail-only, Corporate-only and both channels, with KWD prices at three decimals and some Retail quantity tiers. The seeder is idempotent by category slug and `SAMPLE-` SKU and never overwrites existing rows. It does not add stock or images: adjust quantities through the audited inventory screen. Never enable it in production.

For local demos without S3, set `IMAGE_STORAGE_LOCAL_DIR` to a folder (with `IMAGE_STORAGE_ENABLED=false`) to store product images on disk. It only accepts the application's generated keys, cannot be combined with S3, and is for development only. Demo images are generated illustrations uploaded through the normal admin image endpoint; no third-party product images or text are used.

## Categories

`GET /api/categories` returns active categories whose ancestors are also active. `GET`, `POST`, and `PUT /api/admin/categories[/{id}]` require an administrator; writes accept `parentId`, `slug`, `name`, `sortOrder`, and `active`. The parent is optional, slugs use lowercase letters, digits and hyphens, and updates reject cycles. Results are a flat list with parent IDs so clients can construct the tree.

## Catalog and images

The storefront is at `/`; administrators manage products and categories at `/admin/catalog`. Public product listing and detail endpoints are `/api/products` and `/api/products/{id}`. The listing accepts `channel` (`RETAIL` or `CORPORATE`), `categoryId`, `search`, `after`, and `limit`. Administrators use `/api/admin/products` and `/api/admin/products/{id}`. Prices are decimal strings with exactly three fractional digits; enabled channels require a quantity-one tier. Product updates require the current `version`.

Product listing loads prices and image metadata in batches rather than issuing separate queries for every product.

**Product editor (Catalog → Edit).** Besides name, SKU, brand, category, channel, description, specifications and list-price tiers, the editor shows:
- **Images:** upload several pictures per product. The first image is the main picture on cards and the product page. Use ↑/↓ or **Make main** to reorder (`PUT /api/admin/products/{id}/images/order` with the full list of image IDs; a stale list returns 409).
- **Discounts and price after discount:** the list price (MRP) and what customers pay now for each tier, this product's discounts, and a form to add one with a live preview.
- **Stock (staff only):** on hand, reserved, available and sellable online. Restock (+) or correct (−) with a reason, and set the online buffer. Products whose stock comes from Manager.io show a note instead of the adjustment form. Stock quantities are never shown to customers; they only see "In stock" or "Out of stock".

## Discounts

List prices in `product_prices` are the MRP and are never changed by discounts. Discount rules live in `price_discounts` (migration V33), and every change is audited (`PRICE_DISCOUNT` entries):
- **Scope:** one product (added in the product editor) or a category including all its subcategories (added at `/admin/discounts`).
- **Channel:** retail, corporate or both. Corporate prices are not public; they show in the editor for staff quoting.
- **Kind:** a percentage (up to 100) or a fixed KWD amount off per unit, applied to every quantity tier. The result is rounded to the fil and never goes below zero.
- **Schedule:** optional start and end times; rules can also be paused and resumed. A scheduler refreshes the catalog cache within about a minute of a start or end time.
- **Best price wins:** when several rules apply, the lowest resulting price is used. The PostgreSQL functions `best_price_discount` and `discounted_unit_price` calculate it, so listings, price filters, price sorting, product pages, the cart and checkout all use the same price.

The storefront shows the discounted price with the MRP struck through and "−N%" on cards, product pages and recommendation tiles, plus the discount label on the product page. Order lines record the price actually charged. Administrator endpoints: `GET/POST /api/admin/discounts` (`?appliesTo={productId}` lists the rules that can apply to one product), `PUT/DELETE /api/admin/discounts/{id}` (updates require `version`), and `GET /api/admin/products/{id}/pricing`. Taking the base price from Manager.io instead is an open decision (see the top of this file).

Images are disabled by default. To enable S3-compatible storage, set `IMAGE_STORAGE_ENABLED=true`, `IMAGE_STORAGE_ENDPOINT` (HTTPS), `IMAGE_STORAGE_REGION`, `IMAGE_STORAGE_BUCKET`, `IMAGE_STORAGE_ACCESS_KEY`, and `IMAGE_STORAGE_SECRET_KEY`. Use a private bucket and restricted credentials. Uploads accept WebP images up to 5 MB with bounded dimensions; the API serves images through backend routes. No real S3 provider has been tested.

Administrators can hide an image and later show it again. Hidden images remain available through authenticated admin routes but are excluded from public responses. Permanent deletion requires confirmation: the API removes the image from the catalog and queues object deletion in the same database transaction. A background worker retries failures, then marks the job `DEAD` after ten failures. Monitor `image_deletion_jobs` and `event=image_deletion_failed` logs; investigate and requeue dead jobs only after correcting the cause.

Permanent deletion requires a bucket that has never been versioned, with versioning kept disabled by bucket policy. The storage credentials must allow reading bucket versioning and deleting objects. The worker refuses deletion when the provider reports versioning enabled or suspended; backups and replicas need separate retention policies. A successful request means deletion is queued, not that storage has already confirmed it.

New uploads reserve a unique object key in PostgreSQL before uploading. An expired reservation is queued for deletion; a database row lock prevents cleanup from racing an in-progress upload. Successful uploads remove the reservation atomically with the image record. Monitor expired reservations and dead deletion jobs. This mechanism does not discover objects orphaned before migration V10 or objects written outside this application; identify those separately before removing anything. Real-provider testing remains outstanding.

### Catalog cache and performance

Public categories, product pages and details use bounded, five-minute Caffeine caches. A transactional PostgreSQL revision changes with category, product, price, image or inventory mutations, so instances reading the same primary database use a new cache key after a commit. Admin reads are not cached. Product-list responses support weak ETags and require revalidation; server gzip compression is enabled.

For a bounded local baseline, use a **dedicated disposable database**, set `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, and `EUROLINE_LOAD_TEST=true`, and run `mvn "-Dtest=CatalogLoadTests" test` from `backend`. The test generates 600 products and sends 900 warm-cache product-list requests at 30 requests/second, requiring zero errors, at least 27.8 completed requests/second, and p95 at most 500 ms. The latest local run measured 30.02 requests/second, zero errors, p95 5 ms and p99 7 ms. This assumes roughly 10 catalog requests per visit at 10,000 visits/hour; actual traffic, cold caches, concurrent updates, images, checkout and deployment infrastructure require separate production-like testing.

### Setting up an Amazon S3 test bucket

1. [Create an AWS account](https://aws.amazon.com/) and enable MFA on its root user. Review pricing and configure a billing budget and alerts.
2. In the AWS console, open S3, choose **Create bucket**, and create a dedicated test bucket in the desired region (for example `me-south-1`, Bahrain). Enable the region first if your account requires it. Block all public access and leave versioning disabled. Do not use a production bucket for testing.
3. In IAM, create a dedicated test user, attach a policy restricted to this bucket with `s3:GetBucketVersioning` on the bucket and `s3:PutObject`, `s3:GetObject`, and `s3:DeleteObject` on its objects, then create an access key for the application. Do not use root credentials. Keep credentials outside the repository and chat.
4. Configure the `IMAGE_STORAGE_*` environment variables above in the backend process. For Bahrain, the endpoint is `https://s3.me-south-1.amazonaws.com`, and the region is `me-south-1`. The current implementation uses an access key and secret key; use a test-only identity and rotate its credentials.
5. Tell us when the bucket is ready without sharing credentials. Verification should upload, read, hide/show, and delete uniquely named test images, then check deletion jobs and remove only the test data.

## Reference navigation observations

The reference site uses a category drawer with expandable nested groups. Visible groups include accessories, desktops, drives, laptops, monitors, memory, networking, printers and servers; its laptop submenu groups products by type and manufacturer. Treat this as layout inspiration, not licensed product content.

## Inventory, retail cart and corporate inquiries

Retail product pages show stock availability. Staff can view `/admin/inventory` and apply positive or negative adjustments with a mandatory reason. ADMIN, MANAGER and ASSOCIATE can also use `GET /api/admin/inventory` and `POST /api/admin/inventory/{productId}/adjustments`. Adjustments lock the inventory row, cannot reduce on-hand stock below reservations, and append inventory-ledger and audit records in the same transaction. These records are protected from modification and deletion by database triggers.

**Finding stock quickly (Inventory page):**
- **Search** by product name, SKU or brand.
- **Category** picker with product counts; choosing a category includes its subcategories.
- **Filter chips with counts:** All, Out of stock, Low stock, In stock, Reserved for orders, Held back from website, Inactive products. Stock levels use what the website can sell (on hand − reserved − held back) and count active products only.
- **Sort:** category then name (default, with a heading per category), name, fewest or most units, recently changed.
- **Low-stock level:** store-wide default `INVENTORY_LOW_STOCK_THRESHOLD` (3 units); ADMIN and MANAGER can set a level per product (`PUT /api/admin/inventory/{id}/low-stock-threshold`, audited, migration V37).
- Search, category, filter and sort stay in the URL, so links such as `/admin/inventory?filter=LOW` work; the dashboard's **Stock alerts** panel links to them.
- API: `GET /api/admin/inventory?search=&categoryId=&filter=&sort=&after=` (50 per page, `total` included) and `GET /api/admin/inventory/summary?search=&categoryId=` for the counts.

**Orders page:** newest first, with customer name and phone in the list; search by order number, customer name, phone digits (Arabic digits accepted) or email; status chips with counts (including **Needs action** = awaiting link or payment); **Assigned to me**. Filters stay in the URL and the dashboard tiles open the matching filtered list.

Retail guests can add products, change quantities and remove them at `/cart`. Each browser receives a random HttpOnly cart cookie; the database stores only its hash. Cart endpoints require CSRF protection for writes. Quantities are checked against available stock on each addition or update, and prices are recalculated from retail tiers. A cart does **not** reserve stock or guarantee availability. Guest cart cookies are session cookies; guest cart database cleanup is not yet implemented.

## Retail checkout and orders

**Checkout form (shopper-friendly input):**
- **Phone numbers in any format:** the box starts with `+965 ` (editable). Spaces, dashes, brackets, `00965`/`965` prefixes and Arabic digits (٩٩٩٩١٢٣٤) are accepted; the server stores the number as `+96599991234` (`com.store.common.PhoneNumbers`, also used for corporate inquiries and customer login). Numbers outside Kuwait need their country code.
- **Kuwait address:** Area (type-to-search in English or Arabic from the list in `frontend/src/app/shared/kuwait-areas.ts`; other text is allowed), Block, Street, Avenue (optional), House/building, Floor and Flat (optional), extra directions, and an optional **Share my current location** button. The server builds the readable address text staff see (with a Google Maps link when a location was shared) and keeps the structured parts in `orders.delivery_address` (migration V36). The area list should be reviewed with the client.
- **Less typing:** browser autofill hints on every field, the number pad for phone and block fields, signed-in customers are pre-filled from their account, and guests can tick **Remember my details on this device** (name, phone, email and address only; stored in the browser, never notes or consent).
- **Clear errors:** each field is checked when the customer leaves it; on submit the page scrolls to the first problem and lists how many fields need fixing. What was typed is kept if checkout fails, and the button shows **Placing order…** and cannot be pressed twice.

The cart's **Pay via Link** form requires the customer's name, phone, delivery address and explicit consent to order-related WhatsApp messages; email and notes are optional. The API accepts either the structured `delivery` object or a free-text `address`. `POST /api/carts/{id}/checkout` requires the guest cart cookie or owning customer session, a CSRF token and a UUID `Idempotency-Key` header. Retrying the same authorized cart, key and details returns the existing order; reusing the key with different details returns a conflict. While a response is uncertain, the browser retains the cart ID and key in session storage, without customer details. On reload it attempts to recover the receipt with the same authorization and key.

Checkout revalidates the cart quote (`expectedQuote`) and displayed `expectedTotal`, snapshots retail tier prices, checks KWD totals, reserves inventory and creates the order, audit/ledger records, idempotency record and two notification-outbox entries in one transaction. If items or prices change, customers must refresh and review the cart before submitting again. Reservations expire after `AWAITING_LINK_RESERVATION` (default `30m`) and, once staff mark a link sent, `SENT_LINK_RESERVATION` (default `24h`). The duration starts when the respective status begins; changing configuration affects new deadlines, not existing ones. Existing open orders receive a one-time migration grace period of 30 minutes or 24 hours, respectively. A scheduled worker cancels expired orders and releases stock with audit and inventory ledger entries. Staff cannot confirm an expired reservation even if the worker has not run yet. Pending and retrying order-created notifications are cancelled. Confirmation is a staff attestation, not automatic bank verification; it deducts the order quantity from on-hand and reserved stock. Cancellation before confirmation releases the reservation. Returns, refunds and cancellation after confirmation are not implemented.

Staff use `/admin/orders` to view orders, record an externally created HTTPS payment link and copy a message for manual sharing. ADMIN and MANAGER can assign, confirm or cancel orders. ASSOCIATE can view assigned or unassigned open orders and mark the link sent; confirmation is disabled unless `ASSOCIATE_CAN_CONFIRM_PAYMENT=true`. The application does not create payment links. Each checkout queues a customer and a staff WhatsApp notification in `notification_outbox`; see **WhatsApp notifications** for delivery. The order detail offers an **Open WhatsApp chat** link (`https://wa.me/...` with the order or payment-link message prefilled); it opens WhatsApp on the staff member's device and sends nothing automatically.

The orders page receives live updates from `GET /api/admin/orders/stream` (Server-Sent Events, staff roles only). Events carry no order data: `ready` on connect and `orders-changed` when any order is created or updated on any instance; the page then re-reads orders through the role-checked API. Each instance polls a fingerprint of orders changed in the last two minutes every three seconds while staff are connected. Streams close after 30 minutes (the browser reconnects), when the account is disabled or its roles change, and are limited to 5 per user and 200 per instance. Reverse proxies must not buffer `text/event-stream` responses.

The staff dashboard (`/admin`) shows KPI tiles from `GET /api/admin/orders/stats` (staff roles; read-only): order counts by status and today's confirmed order count and revenue in KWD (3 decimals), with "today" measured in Asia/Kuwait time. ASSOCIATE counts use the same visibility as the order list. While the dashboard is open, new orders arriving on the live stream also show a brief in-app toast; this is not a browser push notification.

ADMIN and MANAGER can inspect queue status at `/admin/notifications`, filter by status and open the associated order. `GET /api/admin/notifications` supports `status` and an `after` cursor. It omits destinations, message contents and provider error details. A manager or administrator may cancel a pending, retrying or dead-letter notification with a mandatory reason; the change is audited and does not cancel the order or assert delivery. In-progress, uncertain and delivered notifications cannot be cancelled this way. An `UNCERTAIN` outcome must not be blindly retried until provider idempotency and reconciliation are established. The queue cannot send, retry or mark messages delivered.

The [Meta message API reference](https://developers.facebook.com/documentation/business-messaging/whatsapp/reference/whatsapp-business-phone-number/message-api) does not document an idempotency-key header. The outbox deduplication key prevents duplicate local queue entries but cannot by itself prevent duplicate messages after an ambiguous provider response.

Staff pages show in-app order reminders while open. New orders become due immediately; after a link is marked sent, a reminder becomes due one hour later and stays visible, with its reminder time updated hourly, until the order is resolved or the reservation expires. The display refreshes every minute, includes the reservation deadline and links to the order; it is not a browser push notification. ADMIN and MANAGER see all reminders, while ASSOCIATE sees only assigned or unassigned open orders. Staff may follow up with the customer while an unpaid order stays open; ADMIN and MANAGER can cancel it when appropriate. Automatic expiry is separately recorded and does not mean payment was checked. Existing sent-link orders are treated as due for their first reminder when the reminder migration is applied.

If staff verify payment after an order was cancelled, authorized staff can confirm it again. The application atomically checks and deducts **unreserved** stock, then records the confirmation and inventory change. If stock is no longer available, confirmation fails without changing the order or stock; staff must resolve the payment with the customer. No payment is verified or link created automatically, and cancellation of earlier queued notifications is not reversed.

Guest orders retain their personal details without automatic deletion, as requested. Guests have no order-history page; a temporary cart-cookie and idempotency-key receipt recovery can show the order number, status and reservation deadline, but not customer or item details. Confirm this retention policy against applicable privacy and accounting obligations before deployment.

Checkout attempts with a valid CSRF token are limited to 10 per client IP in a rolling five-minute window, including invalid requests and retries; excess attempts receive HTTP 429 and `Retry-After`. The PostgreSQL-backed limit is shared across instances, and inactive IP rows are removed after ten minutes. Configure trusted proxy forwarding as described below, and deploy edge rate limits for cart, CSRF and checkout traffic: application limits alone cannot prevent a distributed attack.

**Before public checkout:** staff must create payment links that expire no later than the reservation deadline and verify late payments manually; the application cannot expire external links or verify payment. The current 30-minute and 24-hour reservation defaults remain in effect until the client specifies other durations. The initial customer receipt shows the initial deadline; staff must communicate the updated deadline when a link is sent. The future notification worker must prevent stale or in-flight order-created messages from being delivered after cancellation. Confirm privacy, inquiry, cart, notification and backup policies and legal holds. Test concurrency and stock-cache revision contention under production-like load. The current inventory cache revision is a shared database lock during stock mutations. External Manager.io sales still need a shared allocation process; eventual sync alone cannot prevent overselling across systems.

## Phone, tablet and desktop layouts

The frontend adapts its layout to the type of device. `DeviceService` (`frontend/src/app/core/device.ts`) sorts each device into one of three classes:
- **Phone:** a touch screen whose shorter side is under 600 px.
- **Tablet:** a touch screen whose shorter side is 600–1100 px.
- **Desktop:** everything else.

It checks touch versus mouse input and the physical screen size, not the user-agent string. Phones stay phones in landscape, iPads are recognised, and a narrow desktop browser window stays desktop. The class is written to `<html data-device="phone|tablet|desktop">`. No cookie is set.

- **Desktop** keeps the existing layout unchanged.
- **Phone** (storefront and staff pages):
  - a compact top bar with a menu button
  - a bottom tab bar on storefront pages: Home, Cart, and Account (signed-in customers) or Search (guests)
  - scrolling category chips and a two-column product grid
  - a swipeable product gallery with a sticky "Add to cart" bar
  - the cart and search open as bottom sheets
  - staff tables become cards, and the order detail opens as a full-screen sheet
- **Tablet:** the desktop layout with 44 px tap targets, a collapsible category drawer, and no hover-only features.
- **Desktop site switch:** phones and tablets can switch to the desktop layout from the menu or the footer, and back with "Switch to mobile site". The choice is stored in `localStorage` (`euroline.view`).

Device-specific styles live in `*.device.scss` files next to each component and in `src/styles/_device.scss`. They apply only under `[data-device='phone' | 'tablet']`.
## Search, filters, sorting and popularity

**Forgiving search text** (`SearchText`): Arabic digits become 0–9, accents and Arabic diacritics are ignored, Arabic letter variants are treated alike (أ/إ/آ, ة/ه, ى/ي), and common Arabic shopping words and brand names are translated to the English words used in product names (for example لابتوب → laptop, سماعات → headphone, شاشة ٢٧ → monitor 27, ايفون → iphone). Add more terms to the map in `SearchText.java` as needed.

Storefront search and listing use `GET /api/products` with these parameters:
- Search and category: `search`, `categoryId`
- Sorting: `sort` = `FEATURED` | `RELEVANCE` | `PRICE_ASC` | `PRICE_DESC` | `RATING` | `NEWEST` | `BEST_SELLING`
- Filters: `minPrice` and `maxPrice` (KWD, retail only), `brand` (repeatable), `minRating` (1–5), `inStock`, and `attr=Name:Value` (repeatable)
- Paging: `after` is an opaque cursor (the next offset, up to 5,000)

Other endpoints:
- `GET /api/products/facets` returns filter options with counts for the current channel, category and search.
- `GET /api/products/suggestions?q=` returns search suggestions from category, brand and product names.

The storefront keeps search, filters and sort in the URL, so Back from a product page restores them.

**Typo tolerance:**
- Migration `V30` enables the PostgreSQL `pg_trgm` extension. It is a trusted extension, so the **database owner** can create it. On a server, run migrations as the database owner, for example `euroline_admin` on the PostgreSQL laptop.
- Words of four or more letters match by whole-word trigram similarity (threshold 0.4). "labtop" finds laptops and "moniter" finds monitors, while "cable" does not match "portable".
- Every word in a query must match the name, SKU or brand, either exactly or closely.

**Brands and features:**
- Products have an optional `brand`, set in the admin product form.
- Feature filters come from "Key: value" specification lines, stored in `product_attributes` and kept in sync on every product save.
- A feature is offered as a filter when it has 2–12 values and those values are few (up to 4) or shared by several products.

**Ratings and popularity:**
- These use only real data, stored in the catalog-owned `product_metrics` table.
- The reviews module publishes the approved-review average after each moderation and on startup.
- The ordering module publishes distinct confirmed orders from the last 30 days, every `POPULARITY_REFRESH` (default 15 minutes).
- Product cards show the average rating only, without the review count.
- "Best seller" marks the top `BEST_SELLER_PER_CATEGORY` products per category (default 3) that have at least `BEST_SELLER_MIN_ORDERS` orders (default 3).
- "N+ bought in past month" appears from `POPULAR_MIN_ORDERS` (default 10) and is rounded down to 10, 50, 100, 500…
## Product pages, reviews and recommendations

Each storefront product has its own page at `/products/{id}` (add `?channel=corporate` for the corporate view). The page shows an image gallery, the price and stock, add-to-cart (or a quote request for corporate), the overview, a specification table, ratings and reviews, "Customers also bought" and "Similar products". Admin catalog pages keep the in-place edit dialog.

**Reviews** live in the `reviews` module (`product_reviews` table, migration `V29`):
- Only signed-in customers with a **confirmed** order containing the product can review it, once per product. The ordering module provides this check through `PurchaseHistory`.
- Every review starts as `PENDING` and stays hidden until an ADMIN or MANAGER approves it at `/admin/reviews`. Approvals and rejections are written to `audit_logs`.
- Public reviews show only the first name and last initial.
- Endpoints:
  - `GET /api/products/{id}/reviews` returns approved reviews and the rating summary.
  - `GET /api/customer/reviews/eligibility?productId=` tells the page whether the shopper can review.
  - `POST /api/customer/reviews` submits a review (customer session and CSRF required).
  - `GET /api/admin/reviews?status=` lists reviews for staff.
  - `POST /api/admin/reviews/{id}/approve|reject` records the staff decision.
- No sample reviews are seeded.

**"Customers also bought"** (`GET /api/products/{id}/also-bought`) lists products that most often appear in the same confirmed orders. The section is hidden until order history exists. **"Similar products"** come from the same category.
## WhatsApp notifications

`WHATSAPP_PROVIDER` selects the `NotificationProvider`: `DISABLED` (default; nothing is sent and the worker is idle), `MOCK` (development; logs a masked summary and marks messages accepted without contacting WhatsApp) or `CLOUD_API` (WhatsApp Business Cloud API through a declarative `@HttpExchange` client). `CLOUD_API` refuses to start unless `WHATSAPP_API_VERSION` (e.g. `v23.0`), `WHATSAPP_PHONE_NUMBER_ID`, `WHATSAPP_ACCESS_TOKEN`, `WHATSAPP_TEMPLATE_LANGUAGE`, `WHATSAPP_CUSTOMER_ORDER_TEMPLATE`, `WHATSAPP_STAFF_ORDER_TEMPLATE` and `STAFF_WHATSAPP_NUMBER` are set. Supply them through the environment or a secret store; never commit them. `WHATSAPP_DEFAULT_COUNTRY_CODE` (default `965`) is added to 8-digit local numbers; numbers starting with `+` or `00` keep their own country code.

Templates must be approved in WhatsApp Manager with these body variables:

- Customer order template: `{{1}}` order number, `{{2}}` total (e.g. `KWD 123.450`).
- Staff order template: `{{1}}` order number, `{{2}}` customer name, `{{3}}` total.

A scheduler thread on each instance claims up to 10 due rows every 10 seconds with `FOR UPDATE SKIP LOCKED` and a two-minute lease, sends them outside any transaction and HTTP request, and records the result only if it still holds the lease. Notifications for cancelled orders are not claimed. Results:

- Accepted by WhatsApp → `DELIVERED` with the provider message ID. This means WhatsApp accepted the request, not that the handset received it.
- Rejected before processing (connection refused, DNS failure, connect timeout, HTTP 429) → `RETRY` after 1, 5, 15 and 60 minutes, then `DEAD_LETTER` after 5 attempts.
- Rejected permanently (other 4xx, invalid phone, missing configuration) → `DEAD_LETTER`.
- Outcome unknown (read timeout, HTTP 5xx, response without message ID, worker crash leaving an expired lease) → `UNCERTAIN`. The Cloud API has no documented idempotency key, so these are never retried automatically, preventing duplicate messages. Staff should check with the customer.

The outbox `deduplication_key` (one row per order, event and recipient) prevents duplicate queueing. A notification already in progress cannot be cancelled; if an order is cancelled at that moment, its order-received message may still be sent. ADMIN and MANAGER can review and cancel queued notifications at `/admin/notifications`. Manual requeueing of dead-letter or uncertain notifications is not implemented. Provider webhooks (read and delivery receipts) are not processed.

## Arabic (RTL)

The header has an **العربية / English** toggle on every page, including staff pages. English is the default, and the choice is saved in the browser. Switching reloads the page, sets `lang="ar" dir="rtl"`, uses Kuwaiti Arabic date formatting and applies Arabic system fonts. Layout mirrors automatically because styles use CSS logical properties.

- **Interface text** (buttons, labels, messages, statuses and server error messages) is translated from the dictionary in `frontend/src/app/core/i18n/ar.ts`, applied to the rendered page by `PageTranslator`. Add new English UI text there, or it stays in English. The Arabic was machine-assisted and should be reviewed by a native speaker before launch.
- **Product data** (names, descriptions, specifications, category names; elements marked `data-mt`) is translated on the device by Chrome's built-in Translator API (desktop Chrome and Edge 138+). Nothing is sent to a server. The first time, the shopper clicks a one-time button to download the model. In other browsers, including Safari, iPhone browsers and Firefox, product data stays in English.
- Prices, SKUs, phone numbers, values typed into forms and anything marked `translate="no"` are never changed.

## Customer account foundations

An existing enabled account with a verified email or phone and BCrypt password can sign in at `/account/login`. Customer sessions use a separate HttpOnly cookie and hashed database token, expire after 12 hours and do not replace staff sessions. Login and password changes have shared PostgreSQL-backed IP and identifier attempt limits. Signed-in customers can view only their own account orders and change their password; changing it revokes all customer sessions without signing out staff. An invalid customer session must be cleared through **Continue as a guest** or replaced by signing in.

Account carts are prepared by a CSRF-protected POST and expire after 60 days without modification. A guest cart is merged only if the combined items satisfy current availability and cart limits. If not, the account cart stays unchanged and the guest cart is preserved for review after signing out. Stock is not reserved by either cart; checkout rechecks it atomically. Orders placed from account carts belong to that customer; guest orders are never linked later.

Public registration, contact verification, verified-contact changes and password recovery are **not implemented**. No normal customer can create an account yet. OTP delivery is intended to support email, SMS or WhatsApp: SMS provider selection and WhatsApp Business Cloud API approval are on hold; Outlook is the preferred email direction, but its account type and sending API/authentication still need selection. Do not send credentials in chat. Account and order data are retained without automatic deletion as requested, subject to privacy, legal and backup-policy review. Production deployment also requires edge abuse protection and load testing.

## Manager.io synchronization

Administrators use `/admin/manager-sync` to map each website product to one Manager.io item UUID, review failed invoices and see stock differences. Mapping changes require a reason, are audited and reject stale updates.

**Configuration.** Sync is off unless `MANAGER_SYNC_ENABLED=true`. It then requires `MANAGER_API_URL` (ending in `/api2`; HTTPS, or HTTP only for localhost), `MANAGER_API_KEY` (sent as the `X-API-KEY` header) and `MANAGER_RETAIL_CUSTOMER_KEY` (the Manager customer UUID that online sales are invoiced to). `MANAGER_RECONCILE_INTERVAL` defaults to `PT5M`. Supply secrets through the environment; never commit them. Orders confirmed while sync is disabled are not sent later.

**Outbound (transactional outbox).** Confirming an order publishes `OrderConfirmed`, stored by the Spring Modulith event publication registry in the same transaction and redelivered after a restart. The `manager_sync` listener writes one `manager_sync_outbox` row per order; duplicate deliveries collapse onto its unique idempotency key. A scheduler (every 15 s, five rows, `FOR UPDATE SKIP LOCKED`, three-minute lease) sends `PUT /api2/sales-invoice-form/{key}` outside request threads. The key is a deterministic UUID derived from the order ID, and every attempt sends the same body, so retries after timeouts or server errors update the same invoice instead of creating duplicates. Every attempt is recorded in the append-only `manager_sync_attempts` ledger.

- 2xx → `SUCCEEDED`.
- Network errors, HTTP 408, 429 or 5xx, or an expired lease → `RETRY` with exponential backoff (30 s doubling, capped at one hour, ±20% jitter), then `DEAD_LETTER` after 10 attempts.
- Missing item mapping, other 4xx, or HTTP 404 (Manager does not accept creating at a client-chosen key) → `DEAD_LETTER`.

An administrator can requeue a dead-letter entry with a reason (audited). This is safe because it reuses the same key.

**Reconciler.** Every interval, one instance (PostgreSQL advisory lock) reads `GET /api2/inventory-items` page by page and compares Manager's `QtyOnHand` with this store's on-hand quantity for mapped products. By default it **reports only** and never changes local stock. To tolerate stale reads, it skips products with unsent invoices or invoices sent in the last ten minutes, and marks a mismatch `SUSPECTED` first, then `DRIFT` (or `MISSING_IN_MANAGER`) only when the next poll confirms it. A failed or unrecognised response leaves previous results unchanged.

**Manager.io as stock master (`MANAGER_STOCK_MASTER=true`, requires `MANAGER_SYNC_ENABLED=true`).** This is for businesses whose shop sales, purchases and write-offs are recorded in Manager.io.
- **What it applies:** a difference seen with the same Manager quantity in two consecutive polls. At the default 5-minute interval, shop changes reach the website within about 5–10 minutes.
- **How it applies it:** through `InventoryService.syncOnHand`, which sets on-hand to Manager's quantity, records an `EXTERNAL_SYNC` row in `inventory_ledger` and writes an `INVENTORY_EXTERNAL_SYNC` audit entry. Fractional quantities are rounded down and negative ones become 0.
- **No double-counting:** website sales are still invoiced to Manager.io. Products with unsent or just-sent invoices are skipped until Manager has caught up, so a sale is never subtracted twice.
- **Reservations are protected:** units reserved for unpaid website orders are never removed. If Manager.io has fewer units than are reserved, on-hand stays at the reserved amount and the product is listed as **Reserved exceeds Manager.io** for staff follow-up.
- **Missing items are not zeroed:** products missing in Manager.io are reported only.
- **Unmapped products:** products without a mapping keep being managed in this store.
- **Local adjustments are blocked for mapped products:** restocks and corrections on the website would be overwritten by the next sync, so `POST /api/admin/inventory/{id}/adjustments` returns 409 and staff record them in Manager.io instead. The Inventory page and the product editor show "Stock from Manager.io"; the online buffer stays editable. The inventory module defines a `StockAuthority` interface that `manager_sync` implements, so inventory does not depend on manager_sync.
- **Requirement:** the client's books must be reachable through the API, which needs Manager **Cloud** or **Server**. The Desktop edition cannot be integrated.

**Online buffer.** ADMIN and MANAGER can hold units back from website sale per product on the Inventory page (`PUT /api/admin/inventory/{id}/online-buffer`, audited). Website availability, the "In stock" labels, the "In stock only" filter and checkout reservations use on-hand − reserved − buffer. Physical stock and staff actions are unchanged. Use it for fast sellers to cover the gap before a shop sale reaches the website.
**Unverified against a real Manager instance.** Manager's published OpenAPI (manager.readme.io) documents the paths, the `X-API-KEY` header and the inventory field names, but not request bodies, response envelopes or whether `PUT` creates a resource at a new key. All body assumptions are in `SalesInvoiceMapper` (`IssueDate`, `Reference`, `Customer`, `Description`, `Lines[Item, LineDescription, Qty, SalesUnitPrice]`), and the inventory response is accepted as a top-level array or the single array property of an object. Before enabling sync, read an existing invoice and the inventory list through the client's API, adjust the mapper if needed, and confirm that `PUT` to a new key creates the invoice. Reconciliation does not prevent overselling across channels; a shared allocation process is still required.

**Tests.** `JdkStubManagerSyncTests` runs the scenarios against a stub on the JDK's built-in HTTP server: retries reusing one key and body with exponential backoff, duplicate event delivery, dead letters, stale and confirmed drift reads, and skipping products with unsent invoices. `WireMockManagerSyncTests` runs the same scenarios against WireMock with `mvn -Pwiremock`; WireMock must be available from the Maven repository. Both need the PostgreSQL test variables and use a throwaway schema.

## Corporate inquiries

Corporate products are browse-only and public API responses omit corporate prices. Customers can submit a product inquiry or open a WhatsApp link. Set `CORPORATE_WHATSAPP_NUMBER` to international digits without a leading plus sign to enable the link; when unset, the form remains available. ADMIN, MANAGER and ASSOCIATE can read inquiries at `/admin/inquiries`. The link opens WhatsApp in the customer's browser; the server does not send WhatsApp messages.

Inquiry submissions with a valid CSRF token are limited to 10 attempts per client IP in a rolling five-minute window, including invalid, duplicate, honeypot and blocked attempts. The next attempt receives HTTP 429 and a `Retry-After` header; repeated attempts can extend the wait. Requests rejected by the security filter before reaching the application limit are not counted. The limit is shared across application instances through PostgreSQL. People sharing an IP also share the limit, so monitor false positives and adjust the policy before launch if necessary.

The limiter uses the servlet container's client address, not an arbitrary `X-Forwarded-For` header. Behind a reverse proxy, configure trusted client-IP forwarding in the proxy and container, strip untrusted forwarding headers, and prevent direct access to the application. Otherwise users may share the proxy's limit or spoof addresses. Use deployment-edge rate limiting too; application-level limits cannot protect the network, CSRF endpoint or database from a large attack. Client addresses are stored temporarily; a scheduled task removes rate-limit rows after ten minutes of inactivity.

An identical inquiry, normalized for casing, whitespace and phone formatting, is rejected for two minutes. Its temporary SHA-256 fingerprint is deleted after expiry by the scheduled cleanup. The browser also submits an empty, visually hidden website field excluded from keyboard and screen-reader navigation; a filled field is rejected.

The sixth and subsequent attempts from an IP within two minutes require a five-character image challenge. The image expires after three minutes, is tied to the IP, and can be used once; a wrong answer produces a new image. A resubmission counts toward the 10-attempt limit. These safeguards cannot reliably distinguish humans from sophisticated bots or automated image recognition. The image is not accessible to all users: configure the WhatsApp contact link and provide another accessible contact channel before launch. Validate the complete deployment setup before production.

Before public deployment, add consent/privacy and inquiry-retention policies, staff workflow, cart expiry/cleanup and production monitoring. Corporate product-combination inventory remains undecided. Real S3 verification, review of older untracked image objects and production-like load testing remain on hold.
