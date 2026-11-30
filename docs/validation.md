# MVP 驗證狀態

可執行模擬收款與 LINE Pay Offline v4 Sandbox。自動化使用本機金流 stub，商家 Sandbox 與正式收款留待外部驗收。

| 規劃項目 | 狀態與證據 |
| --- | --- |
| Java 17 Maven 雙模組 | `mvn install` 通過；library 不依賴 Demo／Spring |
| 手機版輸入 85 元及收款 | Chromium 手機 viewport 完成模擬付款，畫面顯示已付款；HTTP 測試核對持久化狀態 |
| 同筆交易併發最多送單一次 | 使用兩個執行緒及金流 latch 的整合測試通過；DB 條件更新先提交再呼叫金流 |
| 付款逾時、重啟與查詢原單 | 單元／整合測試、關閉重開 H2、整個 JVM 停止重啟的 HTTP smoke 通過；不重送付款 |
| 拒絕、金額不符、退款結果 | 以可控制金流的測試驗證；未知結果不誤報成功，退款需管理員及 CSRF，最多一次送單 |
| 待確認交易背景查詢 | 已測試跨批次公平查詢，最早 100 筆未知交易不會永遠阻擋後續訂單 |
| 付款碼不留存 | DB 無付款碼欄位；測試確認輸入不出現在 DB、錯誤回應與日誌；頁面送出後清空 |
| 鏡頭輸入路徑 | Chromium 合成鏡頭測試通過；切換訂單後丟棄過期辨識結果 |
| 真實手機 HTTPS 鏡頭 | 未執行；仍須手機、HTTPS 與瀏覽器實機驗收 |
| 另一個 Java 專案引用 | 獨立 `examples/library-consumer` 測試通過，僅引用安裝至 Maven 本地庫的 library |
| 台灣 Sandbox 85 元付款 | 待商家驗收；此環境代理對 Sandbox API 回傳 CONNECT 403 |
| Offline v4 合約測試 | 本機 HTTP 測試涵蓋簽章、商品明細、19 位數交易 ID、逾時查詢原單、拒絕與退款明細關聯；Spring 測試確認 Sandbox 設定與缺少憑證的啟動行為 |
| GitHub Actions | 已加入 Java 17 建置、獨立 consumer 與 HTTP smoke；遠端執行結果尚未確認 |

本次 Java 17 本機測試為 library 16、Demo 28、獨立 consumer 1，合計 **45 個測試，0 失敗、0 錯誤、0 跳過**。另執行 HTTP smoke；表中的 Chromium 結果來自原 MVP 驗證。

執行命令、設定方式見 README。Sandbox 設定與待驗收項目見 [sandbox.md](sandbox.md)。
