# PaymentKit

[![CI](https://github.com/Ciren22007524/PaymentKit/actions/workflows/ci.yml/badge.svg)](https://github.com/Ciren22007524/PaymentKit/actions/workflows/ci.yml)

台灣小店的**收款工具包**：門市用 LINE Pay 掃碼收款，網路訂單用綠界（信用卡、ATM、超商代碼）結帳。以新台幣整數金額為單位。

包含兩個部分：

- **`payment-linepay`**：可以給其他 Java 專案引用的 LINE Pay Offline v4 library，只依賴 Java 標準 HTTP 與 Jackson
- **`payment-demo`**：Spring Boot 收款台，示範怎麼安全地使用這個 library，並串接綠界網路結帳

<img src="docs/screenshots/cashier-mobile.png" width="300" alt="手機版收款台：模擬模式收款 85 元，交易已付款" />

> **狀態**：LINE Pay Offline v4 Sandbox 的付款、查詢、退款已串接，本機測試以 HTTP stub 依官方文件驗證請求與回應格式；商家 Sandbox 實測與正式付款尚未驗收。預設只啟用**模擬收款**。

## 金流最難的地方：結果不明

呼叫金流時最常見的問題不是「失敗」，而是「**不知道有沒有成功**」：送單後逾時、程式當機、網路斷線。這時候如果直接重送，客人可能被扣兩次錢。

PaymentKit 的設計都圍繞這件事：

| 原則 | 做法 |
| --- | --- |
| **同一筆交易最多送出一次** | 送單前先用資料庫條件更新把狀態從 `CREATED` 改成 `PAYMENT_PENDING`，提交成功才呼叫金流；兩個請求同時送單時只有一個會成功。送單後當機也不自動重送 |
| **結果不明就查，不重送** | 逾時或重啟後維持「確認中」，用**原訂單編號**向金流查詢；查詢沒有結果也不代表可以安全重送 |
| **成功要驗證，不只看回應碼** | 只有在回應帶有平台交易 ID，且金額與幣別都相符時才標記 `PAID`；金額不符標記 `AMOUNT_MISMATCH`，保留資料供人工處理，並禁止一般退款 |
| **金額由後端決定** | 付款端點只接受交易 ID 與付款碼，客戶端不能覆寫金額；後端產生唯一的商家訂單編號 |
| **退款同樣只送一次** | 需要 ADMIN 權限與 CSRF token；未知的退款結果只查詢、不重送 |
| **通知可以重複送達** | 綠界付款通知先驗證檢查碼（CheckMacValue，常數時間比較）、商店、原訂單、金額與付款方式，相同通知重送也不會重複入帳 |
| **敏感資料不落地** | 付款碼只存在請求記憶體，不寫入資料庫或日誌，送出後畫面立即清空 |

## 交易狀態

```mermaid
stateDiagram-v2
  [*] --> CREATED: 建立訂單（後端決定金額）
  CREATED --> PAYMENT_PENDING: 條件更新成功才送單
  PAYMENT_PENDING --> PAID: 成功且金額、幣別相符
  PAYMENT_PENDING --> AMOUNT_MISMATCH: 成功但金額不符（人工處理）
  PAYMENT_PENDING --> DECLINED: 明確拒絕
  PAYMENT_PENDING --> PAYMENT_PENDING: 結果不明 → 每 30 秒查詢原訂單
  PAID --> REFUND_PENDING: ADMIN 全額退款（只送一次）
  REFUND_PENDING --> REFUNDED: 成功且金額相符
  REFUND_PENDING --> REFUND_MISMATCH: 金額不符（人工處理）
  REFUND_PENDING --> REFUND_DECLINED: 明確拒絕（人工處理）
```

每個轉移都是資料庫的條件更新（「目前狀態必須是 X 才能改成 Y」），所以重複的回應、晚到的查詢結果都不會把狀態改錯。

## 架構

| 模組 | 內容 | 依賴 |
| --- | --- | --- |
| `payment-linepay` | `LinePayOffline`：付款、付款查詢、退款、退款查詢；`LinePayClient`：UTF-8 HMAC-SHA256 簽章，HTTP 傳輸**不自動重送** | Java HTTP、Jackson（不依賴 Spring） |
| `payment-demo` | 收款台畫面、交易狀態機（`CheckoutService`）、持久化（`TransactionStore`，H2）、綠界網路結帳（`EcpayGateway`）、Spring Security 登入與角色 | Spring Boot 3.5、`payment-linepay` |
| `examples/library-consumer` | 獨立 Maven 專案，證明 library 可以在沒有 Spring／資料庫的專案裡使用 | `payment-linepay` |

收款渠道可以獨立開關：門市（`LINEPAY_MODE=mock｜sandbox｜disabled`）與網路（`ECPAY_ENABLED`、`ECPAY_METHODS=Credit,ATM,CVS`）。設定方式見[網路結帳與收款配置](docs/online-checkout.md)。

**技術棧**：Java 17 ・ Spring Boot 3.5 ・ Spring Security ・ H2 ・ Maven 多模組 ・ JUnit 5 ・ Playwright（瀏覽器測試）・ GitHub Actions

## 快速開始

只需要 [Docker](https://docs.docker.com/get-docker/)，不用裝 JDK、Maven。

```sh
git clone https://github.com/Ciren22007524/PaymentKit.git
cd PaymentKit
docker compose up -d --build
docker compose logs app | grep -A3 自動產生   # 查看自動產生的登入密碼
```

開 `http://localhost:8080` 登入收款台。預設是**模擬模式**，不會連到真的 LINE Pay／綠界。

| 帳號 | 權限 |
| --- | --- |
| `cashier` | 收款、查詢 |
| `admin` | 另可全額退款 |

密碼第一次啟動時隨機產生並保存在資料 volume，重啟後不變；想用自己的密碼，`cp .env.example .env` 後填 `DEMO_CASHIER_PASSWORD`／`DEMO_ADMIN_PASSWORD`（兩組不同、至少 12 個字元）。

驗證整個流程：`python3 scripts/docker_smoke.py`（登入 → 收款 → 權限檢查 → 退款）。

### 不用 Docker（開發時）

需要完整 JDK 17 與 Maven 3.9 以上：

```sh
mvn -B -ntp clean install
DEMO_CASHIER_PASSWORD=... DEMO_ADMIN_PASSWORD=... java -jar payment-demo/target/payment-demo-0.1.0-SNAPSHOT.jar
```

### 試一筆模擬收款

輸入金額 **85** → 建立交易 → 在付款碼欄位輸入：

| 測試碼 | 預期結果 |
| --- | --- |
| `mock-approved` | 已付款；可由 admin 全額退款 |
| `mock-declined` | 付款失敗 |
| `mock-timeout` | 付款確認中；查詢維持未知，不會再次送單 |
| `mock-mismatch` | 金額異常；保留平台 ID，禁止一般退款 |

**模擬模式請勿輸入真實付款碼。** 鏡頭、手動輸入與外接掃描器都呼叫同一個付款 API。

## 測試

```sh
mvn -B -ntp clean install                                  # 兩個模組的單元與整合測試
mvn -B -ntp -f examples/library-consumer/pom.xml verify    # 獨立專案引用 library
python3 scripts/smoke.py                                   # 啟動服務，用 HTTP 收款、退款，再整個程序重啟驗證持久化
```

共 53 個測試案例，涵蓋：

- LINE Pay：HMAC 簽章、依官方文件格式的請求與回應解析、逾時不重送
- 交易狀態機：同時送單只成功一次、結果不明時查詢、金額不符、退款只送一次、重啟後恢復
- 綠界：官方 SHA-256 檢查碼範例、通知驗證與重放、查單、商店隔離
- 權限：未登入、角色、CSRF

### 並發壓力測試

| 情境 | 結果 |
| --- | --- |
| 同一筆交易同時 1,000 個付款請求 | 金流只被呼叫 **1 次** |
| 500 筆不同交易同時付款 | 每筆恰好送出 **1 次** |
| 同一筆付款同時 200 個退款請求 | 退款只送出 **1 次** |

每次 CI 都會跑。k6 效能測試的腳本與結果見 [docs/benchmark.md](docs/benchmark.md)。

### 手機版瀏覽器測試（可選）

以臨時資料庫、隨機帳密與手機 viewport 啟動收款台，驗證登入、付款、逾時查詢、退款介面，以及合成鏡頭的輸入路徑與過期的掃碼結果不會套用到新訂單。需要 Node.js 18 以上與 Chromium；測試依賴裝在 checkout 外，不影響 Java 執行環境：

```sh
npm install --prefix /tmp/paymentkit-browser --no-audit --no-fund playwright-core@1.56.1
PLAYWRIGHT_CORE_PATH=/tmp/paymentkit-browser/node_modules/playwright-core/index.mjs \
  CHROMIUM_EXECUTABLE=/usr/bin/chromium node scripts/browser-smoke.mjs
```

可用 `SCREENSHOT_PATH` 輸出截圖。**合成鏡頭不能取代手機 HTTPS 實機驗收。** 各項驗證的狀態與證據見 [validation.md](docs/validation.md)。

## 在其他 Java 專案使用 library

先在本專案執行 `mvn install`，再加入：

```xml
<dependency>
  <groupId>io.paymentkit</groupId>
  <artifactId>payment-linepay</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

範例見 [examples/library-consumer](examples/library-consumer)。目前尚未發布到遠端套件庫。

## API

所有 API 都需要登入。`GET /api/session` 取得 CSRF header 名稱與 token，變更請求要帶這個 header 並沿用同一個 session。

| 方法 | 路徑 | 用途 |
| --- | --- | --- |
| POST | `/api/transactions` | `{ "amount": 85 }` 建立訂單 |
| GET | `/api/transactions` | 最新 100 筆 |
| GET | `/api/transactions/{id}` | 查詢持久化狀態 |
| POST | `/api/transactions/{id}/pay` | `{ "oneTimeKey": "…" }` 送單 |
| POST | `/api/transactions/{id}/reconcile` | 向金流查詢原交易 |
| POST | `/api/transactions/{id}/refund` | ADMIN 全額退款 |
| POST | `/payments/ecpay/notify` | 綠界付款通知（驗證檢查碼後處理） |

## 部署到網路上

同一個 Docker 映像檔，選一個平台即可。公開展示請維持 `LINEPAY_MODE=mock`，並自己設定登入密碼（可以只公開 `cashier` 的密碼給訪客）。

| 平台 | 費用 | 怎麼做 |
| --- | --- | --- |
| **Render** | 免費（閒置會休眠） | Dashboard → New → Blueprint，選這個 repo，依提示填兩組密碼（設定在 `render.yaml`） |
| **Fly.io** | 依用量，閒置自動停機 | `fly launch --no-deploy --copy-config` → `fly secrets set DEMO_CASHIER_PASSWORD=... DEMO_ADMIN_PASSWORD=...` → `fly deploy`（設定在 `fly.toml`） |
| **Cloudflare Containers** | Workers 付費方案 | `cd cloudflare && npm ci && npx wrangler login`，`npx wrangler secret put` 兩組密碼後 `npx wrangler deploy` |
| **自己的主機 + Cloudflare Tunnel** | 主機費用 | `cp .env.example .env` 填 `CLOUDFLARE_TUNNEL_TOKEN` → `./deploy/deploy.sh tunnel`；Public Hostname 的 Service 填 `http://app:8080` |
| **自己的主機 + 網域** | 主機費用 | `.env` 填 `DOMAIN`，DNS 指到主機、開 80／443 → `./deploy/deploy.sh caddy`（自動 HTTPS） |

新主機可先執行 `./deploy/install-docker.sh` 安裝 Docker（Ubuntu／Debian）。部署後可用 `python3 scripts/docker_smoke.py https://你的網址 cashier密碼 admin密碼` 驗證。

Render、Fly.io、Cloudflare 的磁碟不保留，休眠或重新部署後交易紀錄會清空，適合展示；自己的主機會保留在 Docker volume。HTTPS 平台都已設定 `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`，並信任反向代理的 `X-Forwarded-*`，登入導向會維持 HTTPS。

## 部署與使用限制

- **資料**：從根目錄啟動時存在 `data/paymentkit.mv.db`（不進版控）；重啟要沿用同一個工作目錄，或設定固定的 `DEMO_DB_URL`，`DEMO_DB_PASSWORD` 可設定資料庫密碼。請備份資料檔，**不要刪除資料庫來重試結果不明的付款**。H2 檔案資料庫只適合單一實例，不要讓多個 JVM 同時開同一個檔案。
- **連線**：直接執行 jar 時預設只綁定 `127.0.0.1`（Docker 映像檔內綁 `0.0.0.0`，由 compose 只對主機的 `127.0.0.1` 開放）。手機連線要部署在可信任的 HTTPS 入口，設定 `SERVER_ADDRESS` 並啟用 `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`；不要把登入密碼暴露在公開 HTTP。
- **日誌**：不要開啟請求本文或金流回應的除錯日誌。
- **模式**：畫面明顯標示 MOCK／SANDBOX，交易會記錄建立時的模式；切換模式後，不能對舊模式的交易送單或查詢。
- **範圍**：以兩組後端帳號示範權限，不含多店／多租戶隔離、帳戶管理、備援與監控。每筆付款最多退款一次，明確拒絕後交由人工處理。交易紀錄是狀態紀錄，不是完整的不可變稽核帳本。綠界的信用卡退款由商家後台處理。

## 文件

| 文件 | 內容 |
| --- | --- |
| [online-checkout.md](docs/online-checkout.md) | 綠界網路結帳、收款渠道設定、商家驗收步驟 |
| [sandbox.md](docs/sandbox.md) | LINE Pay Sandbox 設定與驗收 |
| [validation.md](docs/validation.md) | 自動化與手機瀏覽器驗證 |
| [benchmark.md](docs/benchmark.md) | 並發壓力測試結果與 k6 效能量測 |

## License

[MIT](LICENSE)
