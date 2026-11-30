# LINE Pay Sandbox

Demo 預設使用模擬金流。Sandbox 模式只連線到 `https://sandbox-api-pay.line.me`，使用台灣 TWD Offline API v4 與自動請款。商家需有適用的 Offline v4 Sandbox channel。請先確認商家方案使用自動請款，再進行驗收。

透過執行環境設定 `LINEPAY_MODE=sandbox`、`LINEPAY_CHANNEL_ID`、`LINEPAY_CHANNEL_SECRET`，並沿用 README 的 Demo 帳號設定。使用獨立的 Sandbox 資料庫路徑，保留原資料庫以供逾時或重啟後對帳。啟動時缺少金流憑證會直接失敗。請將金鑰及 My Code 留在執行環境與收款流程中。

## 自動化驗證範圍

- 付款以商家訂單 ID 和商品明細送單。成功回應及原單狀態查詢範例省略幣別時，使用該筆 TWD 訂單的幣別。應收金額與 `payInfo[].amount` 合計不符時，保留平台 ID 並標記金額異常，交由人工退款處理。
- 付款結果不明時用原訂單查詢，缺少交易紀錄、重複訂單碼和未知回傳碼會維持待確認。已確認失敗或取消可結束待確認狀態。
- 全額退款 POST 以商家訂單 ID 送單。若 LINE Pay 已回傳退款 ID、明細尚未出現，會保存該 ID，重啟後仍用同一 ID 比對明細。送單回應遺失時，依原訂單 ID、原付款交易 ID 與唯一一筆等額退款明細核對，並以明細幣別驗證。結果不明時只能查詢。
- 本機 HTTP stub 按官方文件的欄位結構驗證請求、簽章和 19 位數交易 ID。Spring 測試驗證模式與憑證設定；既有服務與 HTTP 測試驗證持久化、單次送單及重啟。

## 待驗收

在台灣 Sandbox 商家環境產生 [測試 My Code](https://sandbox-web-pay.line.me/web/sandbox/payment/oneTimeKey?countryCode=TW)，用 85 元測試訂單對照收款畫面、資料庫和商家後台。再核對拒絕、逾時後重啟查詢與全額退款。手機鏡頭需經 HTTPS 實機驗收；不支援 BarcodeDetector 時可用手動輸入或外接掃描器。正式付款驗收另行進行。

官方文件

- [Offline API v4 與回傳碼](https://developers-pay.line.me/offline-api-v4)
- [簽章及商家憑證](https://developers-pay.line.me/offline/prerequisites)
- [付款請求與自動請款](https://developers-pay.line.me/offline-api-v4/request-payment)
- [付款狀態](https://developers-pay.line.me/offline-api-v4/check-payment-status)
- [付款及退款明細](https://developers-pay.line.me/offline-api-v4/retrieve-payment-details)
- [退款請求](https://developers-pay.line.me/offline-api-v4/refund)
