# LINE Pay Sandbox：待外部驗證項目

本次先實作可執行的模擬收款流程。**尚未完成 Sandbox 驗收，不能正式收款。**

官方文件 `developers-pay.line.me` 在目前環境被代理拒絕（CONNECT 403）。`LinePayOfflineV4` 是待核對的保守接線草稿，其 fixture 只證明程式解析行為，不能證明符合官方合約。即使設定 `LINEPAY_CONTRACT_VERIFIED=true`，Demo 仍會拒絕啟動 Sandbox；必須先完成以下程式與合約驗證，再修改 GatewayConfig 接線。

啟用 Sandbox 前必須完成：

1. 依下列官方文件核對台灣商家實體掃碼資格、API 版本、簽章、付款／訂單查詢／退款端點、請求及回應欄位。
2. 將官方文件與商家方案的範例回應加入合約測試；確認付款成功是否已 capture、金額／幣別的可信來源與交易 ID 的型別。
3. 核對明確拒絕的回傳碼。未核對的錯誤碼目前一律保留確認中，不據此重送。
4. **完成退款查詢及原付款關聯規則**。目前 `findRefund` 一律 UNKNOWN；退款 POST 即使回傳 0000 也不會宣告已退款。尚未實作退款查詢，請勿啟用目前的 Sandbox adapter。
5. 核對按原訂單查詢能否證明付款已完成、找不到交易時的最終性，以及重啟後的查詢時序。現在只接受唯一且欄位完整的 PAYMENT 紀錄，其語意仍需核對。
6. 核對金額不符時的退款處理。現在保留 AMOUNT_MISMATCH、平台交易 ID 並封鎖一般退款，交由人工依官方規格處理；不自動對錯誤金額退款。
7. 以台灣 Sandbox 付款碼執行 85 元付款，核對畫面、資料庫與官方後台。再測拒絕、逾時、退款與重啟查詢。
8. 手機用 HTTPS 實測鏡頭辨識；BarcodeDetector 支援依瀏覽器而異。不支援時使用手動輸入／外接掃描器。

所需環境設定（不得提交金鑰或付款碼）：

- `LINEPAY_CHANNEL_ID`、`LINEPAY_CHANNEL_SECRET`：商家 Sandbox 設定。
- `LINEPAY_MODE=sandbox`、`LINEPAY_CONTRACT_VERIFIED=true`：**只在上述程式與合約驗證完成、修改 GatewayConfig 接線後使用**。
- 允許 `developers-pay.line.me`、`sandbox-api-pay.line.me`；PR 需要 `api.github.com`。雲端代理需要 HTTPS_PROXY 與其 CA 信任庫。

官方來源：

- https://developers-pay.line.me/offline/implement-payment
- https://developers-pay.line.me/offline-api-v4/request-payment
- https://developers-pay.line.me/online-api-v3/confirm-payment （後續線上付款，與本次 Offline 不混用）

商家固定 QR 立牌由官方提供並依官方流程確認收款。本 MVP 不把靜態立牌當作已具備自動對單功能；通知與訂單識別能力需另核對商家方案。線上付款、電子發票、載具、庫存、多店不在本次範圍。
