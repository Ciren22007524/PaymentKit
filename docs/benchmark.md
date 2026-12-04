# 正確性與效能

金流最重要的不是快，而是**同一筆交易不會被扣兩次款**。所以分成兩部分：正確性由自動化測試保證、每次 CI 都會跑；效能用 k6 在本機量測，數字隨機器不同而變。

## 正確性：並發壓力測試

`payment-demo/src/test/java/io/paymentkit/demo/ConcurrencyStressTest.java`，使用真的 `TransactionStore` 與 H2 資料庫。所有請求在同一個起跑點同時放行；模擬金流每次呼叫刻意等待 20 ms，讓後到的請求一定會和進行中的呼叫重疊。

| 情境 | 並發 | 結果 |
| --- | --- | --- |
| 同一筆交易，1,000 個付款請求 | 64 個執行緒 | 金流**只被呼叫 1 次**，交易最後為 `PAID`；其他請求得到 `PAYMENT_PENDING` 或 `PAID` |
| 500 筆不同交易同時付款 | 32 個執行緒 | 每筆**恰好送出 1 次**，沒有遺漏或重複，全部 `PAID` |
| 同一筆付款，200 個退款請求 | 32 個執行緒 | 退款**只送出 1 次**，其餘 199 個被拒絕，交易最後為 `REFUNDED` |

保證來自資料庫的條件更新：送單前把狀態從 `CREATED` 改成 `PAYMENT_PENDING`，只有更新成功的那個請求會呼叫金流（`TransactionStore.claimPayment`）；退款同理（`claimRefund`）。

驗證測試確實有效：把 `CheckoutService.pay` 的 `if (!store.claimPayment(id)) return ...` 改成不檢查結果時，「同一筆交易 1,000 個請求」的測試會失敗。

## 效能：k6

腳本與執行方式見 [loadtest/README.md](../loadtest/README.md)。

> 尚待執行：下表請在自己的機器上以 k6 跑完後填入，並保留機器規格。數字只代表「單一實例、H2 檔案資料庫、模擬金流、本機連線」的情況，不代表正式環境的容量。

| 項目 | 結果 |
| --- | --- |
| 測試日期 |  |
| 機器（CPU／記憶體／作業系統） |  |
| Java 版本 |  |
| `checkout` 吞吐量（交易／秒） |  |
| `create_duration` p50／p95 |  |
| `pay_duration` p50／p95 |  |
| `http_req_failed` |  |
| `duplicate_pay` 檢查 |  |

## 限制

- 模擬金流不會有真實網路延遲；實際付款時間主要取決於金流商回應。
- H2 檔案資料庫只適合單一實例，多實例需要改用可共用的資料庫並重新量測。
- k6 與服務跑在同一台機器上，會互相搶 CPU。
