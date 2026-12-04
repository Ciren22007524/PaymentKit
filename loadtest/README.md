# 效能測試（k6）

對**本機、模擬模式**的收款台做負載測試。**不要對 LINE Pay、綠界的 Sandbox 或正式環境執行**，會違反金流商的使用規範。

## 執行

1. 安裝 [k6](https://grafana.com/docs/k6/latest/set-up/install-k6/)。
2. 建置並以模擬模式啟動收款台，資料庫放在暫存位置，避免影響平常使用的資料：

```sh
mvn -B -ntp -DskipTests package
DEMO_CASHIER_PASSWORD=cashier-load-test-pw DEMO_ADMIN_PASSWORD=admin-load-test-pw \
  DEMO_DB_URL="jdbc:h2:file:/tmp/paymentkit-load/db;DB_CLOSE_ON_EXIT=FALSE" \
  java -jar payment-demo/target/payment-demo-0.1.0-SNAPSHOT.jar
```

3. 另開一個終端機執行：

```sh
CASHIER_PASSWORD=cashier-load-test-pw k6 run loadtest/checkout.js
```

可用 `BASE_URL` 指定其他位址（預設 `http://127.0.0.1:8080`）。

## 情境

| 情境 | 內容 | 量測 |
| --- | --- | --- |
| `checkout` | 0 → 50 個虛擬使用者（10 秒爬升、維持 30 秒、5 秒下降），每次建立一筆 85 元交易並以 `mock-approved` 送單 | 吞吐量、`create_duration`、`pay_duration` |
| `duplicate_pay` | 10 個虛擬使用者各 20 次：建立一筆交易後同時送出 20 個付款請求 | 所有回應都是 `PAYMENT_PENDING` 或 `PAID`，交易最後是 `PAID` |

門檻：失敗請求 < 1%、檢查通過率 > 99%、`checkout` 的付款 p95 < 500 ms。任一門檻未達時 k6 會以非零狀態結束。

結果請記錄到 [docs/benchmark.md](../docs/benchmark.md)，並寫上執行的機器規格。
