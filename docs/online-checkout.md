# 網路結帳與收款配置

PaymentKit 支援 LINE Pay Offline v4 門市掃碼與綠界全方位金流 V5 網路結帳。可啟用其中一個渠道，或並行使用兩個渠道。

| 設定 | 用途 |
| --- | --- |
| `LINEPAY_MODE=mock` | 預設門市模擬收款 |
| `LINEPAY_MODE=sandbox` | 搭配 Sandbox 憑證啟用 LINE Pay 門市實測 |
| `LINEPAY_MODE=disabled` | 停用門市送單，適用於只開網路結帳 |
| `ECPAY_ENABLED=true` | 啟用綠界測試環境，預設為停用 |
| `ECPAY_METHODS=Credit,ATM,CVS` | 任選支援方式，預設僅 `Credit` |
| `ECPAY_MERCHANT_ID`、`ECPAY_HASH_KEY`、`ECPAY_HASH_IV` | 綠界測試商店資料，透過安全的執行環境注入 |
| `ECPAY_PUBLIC_ORIGIN` | 可供消費者及綠界連線的 HTTPS origin，例如 `https://checkout.example.com` |

店員登入後建立網路訂單，分享畫面提供的結帳連結。消費者無須店員帳號，可檢視金額並前往綠界付款。信用卡資料與 ATM／超商繳費資訊由綠界頁面處理。請透過 HTTPS 分享連結，只交給該筆訂單的付款人。

綠界透過 `POST /payments/ecpay/notify` 通知付款結果。PaymentKit 確認檢查碼、商店、原訂單、金額與付款方式後才會標記已付款。相同通知可安全重複送達。模擬付款通知只驗證通知通道，訂單仍顯示待確認。缺少通知時，可由店員按「查詢原訂單」。查詢回傳的已付款狀態也需通過同一組訂單檢查。

停用個別付款方式後，該方式的舊訂單仍可接收通知和查單。若停用整個綠界渠道，通知與查單也會停用，請先處理待確認訂單。綠界的信用卡請退款有獨立的授權、關帳及退款流程，這一階段的網路退款由商家後台處理。

## 自動化測試

Java 17 測試涵蓋官方 SHA-256 範例、付款方式配置、公開結帳連結、通知驗證與重放、查單及商店隔離。本機 Chromium 透過替身驗證 ATM 結帳表單與 HTTP 回呼。此環境的代理對綠界測試站回傳 CONNECT 403，商家端驗收需在可連線的環境進行。

## 商家驗收

1. 使用可對外的 HTTPS 部署與綠界測試商店資料，從 85 元信用卡訂單核對跳轉、付款通知、查單及資料庫。
2. 依所開通的方式分別驗證 ATM、超商取號及後續付款通知。取號本身不會讓訂單變成已付款。
3. 門市依 [LINE Pay Sandbox 指南](sandbox.md) 驗收。擴充街口或全支付的 POS 收款需要取得適用商家方案的付款、查單、退款規格及測試資格。

參考 [綠界 AIO V5](https://developers.ecpay.com.tw/2864/)、[檢查碼](https://developers.ecpay.com.tw/2902/)、[付款通知](https://developers.ecpay.com.tw/2878/)、[交易查詢](https://developers.ecpay.com.tw/2890/)、[信用卡請退款](https://developers.ecpay.com.tw/2883/)、[街口合作店家](https://www.jkopay.com/client.html) 與 [全支付 POS 合作介接](https://www.hitrustpay.com.tw/page_pxpay.html)。
