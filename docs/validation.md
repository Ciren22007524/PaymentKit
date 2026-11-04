# MVP 驗證狀態

本次交付是可執行的模擬收款 MVP 基礎。不能視為真實 Sandbox／正式收款已驗收。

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
| 台灣 Sandbox 85 元付款 | 未執行；缺少已核對的官方合約、商家設定與測試碼 |
| 真實金流拒絕及退款查詢 | 未完成；實驗性 v4 adapter 不將未知回應當成拒絕，退款查詢尚未實作；Demo 禁止啟用 Sandbox |
| GitHub Actions | 已加入 Java 17 建置、獨立 consumer 與 HTTP smoke；遠端執行結果尚未確認 |

本機測試：library 15、Demo 24、獨立 consumer 1，合計 **40 個測試，0 失敗、0 錯誤、0 跳過**。另有 HTTP smoke 與 mobile Chromium smoke；兩者不是 JUnit 計數的一部分。

執行命令、設定方式見 README。官方合約與 Sandbox 的具體待辦見 [sandbox.md](sandbox.md)。
