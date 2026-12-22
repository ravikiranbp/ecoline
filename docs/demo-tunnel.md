# Temporary demo link (Cloudflare quick tunnel)

Use this to show EuroLine to the client from your own computer before it is hosted on the client's account. A tunnel gives you a public HTTPS link, such as `https://quiet-river-1234.trycloudflare.com`, that forwards to the app running on your machine.

**Good for:** a live walkthrough or a short review window.
**Not for:** leaving online for days. The link works only while your computer is awake, online and running the app. It changes every time you start the tunnel.

> Run this on your **personal machine**. Do not expose a work laptop or a work network to the internet. Company networks often block tunnels, and doing this may break company policy.

## What the client will see

- **Products:** the storefront with the 60 sample products. Sample data is on by default in `start.cmd`.
- **WhatsApp:** messages are **not** sent. `start.cmd` uses the mock provider, so orders are logged instead.
- **Manager.io:** sync is **off**, so nothing is written to the client's books.
- **Data:** everything is stored in your local `euroline_db` database. Anything the client creates (orders, reviews, customer accounts) stays on your machine.

## 1. One-time setup

1. **Install cloudflared**, Cloudflare's tunnel program. Quick tunnels don't need a Cloudflare account.
   - Windows (PowerShell or Command Prompt):

     ```
     winget install --id Cloudflare.cloudflared
     ```

     If `winget` is not available, download `cloudflared-windows-amd64.exe` from <https://github.com/cloudflare/cloudflared/releases/latest>, rename it to `cloudflared.exe` and put it in a folder on your `PATH`.
   - macOS: `brew install cloudflared`
   - Linux: see <https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/downloads/>
2. Close and reopen the terminal, then check: `cloudflared --version`
3. Make sure EuroLine already runs locally with `start.cmd` (see the main README). The first run installs packages and can take several minutes, so do it before the demo, not during it.

## 2. Prepare demo data (before the client opens the link)

1. Start EuroLine normally and sign in as administrator at `http://localhost:4200/admin`.
2. **Add stock:** sample products start at 0 stock. Open **Inventory** and add stock to the products you will show (for example +10 each), or use **Catalog → Edit → Stock**.
3. Optional:
   - add a discount on **Discounts** (for example 10% on Audio) to show sale prices;
   - upload a few real product pictures in **Catalog → Edit → Images**.
4. **Create a staff login for the client** if they should see the staff area. Open **Staff**, fill in the **Add staff account** form and tick only **Manager**. Managers can work with orders, inventory, inquiries, notifications and reviews, but cannot manage staff, the catalog or discounts. Never share your own administrator password.

## 3. Start the app for the tunnel

The Angular development server answers only requests addressed to `localhost`. The tunnel uses a different address, so you have to allow it with the `ALLOWED_HOSTS` setting, which `start.sh` passes on to Angular.

**Windows (Command Prompt):**

```
cd path\to\EuroLine
set ALLOWED_HOSTS=.trycloudflare.com
start.cmd
```

**Windows (PowerShell):**

```
cd path\to\EuroLine
$env:ALLOWED_HOSTS = ".trycloudflare.com"
.\start.cmd
```

**Git Bash / macOS / Linux:**

```
cd path/to/EuroLine
ALLOWED_HOSTS=.trycloudflare.com ./start.sh
```

You can also add the line `ALLOWED_HOSTS=.trycloudflare.com` to your git-ignored `.env.local` file so you don't have to set it each time. The leading dot allows every `*.trycloudflare.com` address. Requests addressed to any other hostname are still rejected.

Wait until the script prints `EuroLine is live: http://localhost:4200` and the store opens in your browser. Leave this window open.

## 4. Start the tunnel

Open a **second** terminal and run:

```
cloudflared tunnel --url http://localhost:4200
```

After a few seconds it prints a box like:

```
Your quick Tunnel has been created! Visit it at (it may take some time to be reachable):
https://quiet-river-1234.trycloudflare.com
```

Leave this window open too. Only port 4200 is exposed. The frontend passes `/api` calls to the backend on your machine, so the backend (port 8080) and PostgreSQL stay private.

## 5. Check the link yourself first

Open the `https://….trycloudflare.com` address, ideally on your phone using mobile data (not your Wi-Fi), and check:

- [ ] the home page loads with products and pictures;
- [ ] a product page opens and **Add to cart** works;
- [ ] checkout works (the order appears under **Staff → Orders**);
- [ ] the staff login works at `https://….trycloudflare.com/admin`;
- [ ] Arabic switch and phone layout look right.

The first load can take 10–20 seconds because the development build is large. After that, pages load quickly.

## 6. Send the link to the client

Example message:

> Here is a preview of the EuroLine store: https://quiet-river-1234.trycloudflare.com
> It is a demo with sample products; orders are not real and no payments or WhatsApp messages are sent.
> It will be available today from 4 pm to 6 pm (Kuwait time).
> Staff area: https://quiet-river-1234.trycloudflare.com/admin (login sent separately).

Send the staff password in a separate message.

## 7. During the demo

- Keep your computer plugged in and stop it from sleeping (Windows: **Settings → System → Power → Screen and sleep → Never** while plugged in).
- Do not close the two terminal windows.
- If the tunnel window shows connection errors or the link stops working, press `Ctrl+C` in that window and run the `cloudflared` command again. **The address changes**, so send the new link.
- If something fails, check the logs in the `.run` folder (`backend.log`, `frontend.log`).

## 8. After the demo

1. Press `Ctrl+C` in the tunnel window. The link stops working immediately.
2. Press `Ctrl+C` in the EuroLine window to stop the app.
3. Disable the client's staff account: **Staff → Edit**, untick **Account enabled**, then **Save account**.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| Page says **"Blocked request. This host … is not allowed"** | The app was started without `ALLOWED_HOSTS`. Stop it (`Ctrl+C`), set `ALLOWED_HOSTS=.trycloudflare.com` and start it again (step 3). Alternatively, leave the app running and restart the tunnel with `cloudflared tunnel --url http://localhost:4200 --http-host-header localhost:4200`. |
| Link shows a Cloudflare **error 1033 / 502** | The tunnel is running but can't reach the app. Check that `http://localhost:4200` opens on your computer. |
| `cloudflared` is not recognised | Reopen the terminal after installing, or use the full path to `cloudflared.exe`. |
| Tunnel cannot connect | Your network blocks it (common on office networks). Use a home connection or a mobile hotspot. |
| Products show **Out of stock** | Add stock on the Inventory page (step 2). |
| Staff login keeps returning to the login page | Clear the browser's cookies for the `trycloudflare.com` address and sign in again. |

## Limits of this approach

- Quick tunnels are meant for testing. Cloudflare doesn't guarantee they stay up, and the address is random and changes every run.
- Anyone who has the link can open the store, so share it only with the client. The staff area still requires a password.
- Speed depends on your computer and your internet upload speed.

For a link that stays online, host the app on a server or cloud service instead, for example a Docker container with a managed PostgreSQL database, or a small virtual server. The final hosting on the client's account is a separate step.
