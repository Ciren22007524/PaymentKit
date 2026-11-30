# PaymentKit

PaymentKit 提供台灣 TWD 整數金額的門市收款與網路結帳。Java 17 LINE Pay library 搭配 Spring Boot 收款台，預設只啟用門市模擬收款。

門市可使用 LINE Pay Offline v4，網路可按需開啟綠界信用卡、ATM 和超商代碼。兩個渠道可獨立配置。詳見 [網路結帳與收款配置](docs/online-checkout.md)。

已接上 LINE Pay Offline v4 Sandbox 的付款、查詢及退款。本機自動化測試以 HTTP stub 驗證官方文件的請求及回應格式，商家 Sandbox 與正式付款留待驗收。啟用方式見 [Sandbox 設定與驗收](docs/sandbox.md)。

## 建置及啟動

需要完整 JDK 17 與 Maven 3.9+（只有 JRE 不足以編譯）。

```sh
mvn -B -ntp clean install
mvn -B -ntp -f examples/library-consumer/pom.xml verify
python3 scripts/smoke.py  # 可選：啟動、HTTP 收退款與整個程序重啟測試
```

在根目錄啟動；先透過安全的環境設定提供兩組不同、至少 12 字元的密碼：

- `DEMO_CASHIER_PASSWORD`：帳號 `cashier`，可收款及查詢。
- `DEMO_ADMIN_PASSWORD`：帳號 `admin`，另可全額退款。

```sh
java -jar payment-demo/target/payment-demo-0.1.0-SNAPSHOT.jar
```

預設綁定 `127.0.0.1:8080`，瀏覽器登入後開啟收款台。從根目錄啟動時，資料持久化在忽略版控的 `data/paymentkit.mv.db`；停止及重啟須沿用同一個工作目錄或設定固定 `DEMO_DB_URL`。請備份資料檔；不要刪除資料庫來重試結果不明的付款。`DEMO_DB_PASSWORD` 可設定資料庫密碼。

手機連線須部署於可信任的 HTTPS 入口，搭配 `SERVER_ADDRESS` 設定及安全網路；啟用 `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`。不要直接把 HTTP Basic／登入密碼暴露在公開 HTTP。此版本以兩組後端帳號示範操作授權，不含多店／多租戶隔離。

## 模擬驗證

輸入 **85** → 建立交易 → 在付款碼欄位輸入：

| 測試碼 | 預期結果 |
| --- | --- |
| `mock-approved` | 已付款；可由 admin 全額退款 |
| `mock-declined` | 付款失敗 |
| `mock-timeout` | 付款確認中；查詢維持未知，不再次送單 |
| `mock-mismatch` | 金額異常；保留平台 ID，禁止一般退款 |

**模擬模式請勿輸入真實付款碼。** 鏡頭、手動欄位與外接掃描器均呼叫同一付款 API。付款碼只暫存於輸入與請求記憶體，不寫資料庫或日誌；頁面送出後清空。不要啟用請求本文／金流回應的除錯日誌。

## 交易安全及恢復

- 後端驗證金額並產生唯一商家訂單。付款端點只接受交易 ID 與付款碼，不接受客戶端覆寫金額。
- 資料庫先以條件更新將 CREATED 改為 PAYMENT_PENDING，提交後才呼叫金流。同一筆交易最多送出一次；送單後當機也不自動重送。
- 未知結果保持確認中；可按「查詢原交易」，亦會每 30 秒查詢待確認資料。重啟後以原訂單查詢。查詢無結果不代表可安全重送。
- 僅在成功結果具備平台 ID、相符的金額與幣別時標記 PAID；金額異常保留資料供人工處理。
- 退款需 ADMIN、CSRF token、原付款關聯與原子送單；未知退款結果只查詢、不重送。保存退款 ID、操作人及最後更新時間。MVP 每筆付款最多送出一次退款；明確退款拒絕後保留結果並交由人工處理，避免舊查詢回應與再次退款互相干擾。這是交易狀態紀錄，尚非完整不可變稽核帳本。
- 畫面明顯標示 MOCK／SANDBOX，交易記錄其模式；切換模式不能對舊模式交易送單或查詢。

H2 檔案資料庫適合單一 Demo 實例，請勿以多個 JVM 同時開啟同一資料檔。未提供正式商家營運所需的帳戶管理、備援與監控。

## 模組與另一個 Java 專案引用

`payment-linepay` 只有 Java HTTP/HMAC 與 Jackson，不依賴 Spring、Demo Controller、資料表或 UI。`LinePayOffline` 提供付款／付款查詢／退款／退款查詢介面；`LinePayClient` 提供 UTF-8 HMAC-SHA256 簽章與無自動重送的 HTTP 傳輸。

先在本專案 `mvn install`，另一個專案加入：

```xml
<dependency>
  <groupId>io.paymentkit</groupId>
  <artifactId>payment-linepay</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

[examples/library-consumer](examples/library-consumer) 是獨立 Maven 專案，沒有 Demo／Spring／資料庫依賴，使用本地 HTTP stub 驗證引用與付款解析。其測試資料由本機 stub 提供。目前尚不發佈遠端套件。

## 手機版瀏覽器驗證（可選）

需要 Node.js 18+ 與 Chromium。瀏覽器測試依賴安裝於 checkout 外，不影響 Java runtime：

```sh
npm install --prefix /tmp/paymentkit-browser --no-audit --no-fund playwright-core@1.56.1
PLAYWRIGHT_CORE_PATH=/tmp/paymentkit-browser/node_modules/playwright-core/index.mjs \
  CHROMIUM_EXECUTABLE=/usr/bin/chromium node scripts/browser-smoke.mjs
```

測試以臨時資料庫、隨機帳密及手機 viewport 啟動 Demo，驗證登入、付款、逾時查詢、退款介面，以及合成鏡頭的輸入路徑與過期掃碼結果不會套到新訂單。可用 `SCREENSHOT_PATH` 輸出截圖。**合成鏡頭不能取代手機 HTTPS 實機驗收。**

## API

所有 API 需登入。`GET /api/session` 取得 CSRF header 名稱與 token，變更請求須帶該 header 並保留同一 session。

| 方法 | 路徑 | 用途 |
| --- | --- | --- |
| POST | `/api/transactions` | `{ "amount": 85 }` 建立訂單 |
| GET | `/api/transactions` | 最新 100 筆 |
| GET | `/api/transactions/{id}` | 查詢持久化狀態 |
| POST | `/api/transactions/{id}/pay` | `{ "oneTimeKey": "…" }` 送單 |
| POST | `/api/transactions/{id}/reconcile` | 查詢金流原交易 |
| POST | `/api/transactions/{id}/refund` | ADMIN 全額退款 |

CI 使用 Java 17，執行雙模組測試及獨立 consumer 驗證。實機 Sandbox、官方測試碼與手機 HTTPS 鏡頭驗收屬待完成的外部驗證，不能由本機 stub 取代。
