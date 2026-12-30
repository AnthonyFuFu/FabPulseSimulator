# FabPulse 設備模擬器

FabPulse 是模擬智慧工廠的設備監控與事件處理平台。這個程式模擬 16 台虛構設備，定時用 MQTT 送出設備事件，並可手動觸發停機、失聯、重複訊息等情境。這是 MQTT 模擬，不是 SECS/GEM 或 OPC UA，也沒有連接真實設備。

| 專案 | 內容 |
|---|---|
| [FabPulseSimulator](https://github.com/AnthonyFuFu/FabPulseSimulator)（這裡） | 設備模擬器 |
| [FabPulse](https://github.com/AnthonyFuFu/FabPulse) | Spring Boot 後端 |
| [fab-pulse](https://github.com/AnthonyFuFu/fab-pulse) | React 前端 |
| [ApplicationDelivery](https://github.com/AnthonyFuFu/ApplicationDelivery) | 本機 Docker Compose，以及之後的 Kubernetes 部署設定 |

完整規格見 [FABPULSE_PROJECT_SPEC.md](https://github.com/AnthonyFuFu/FabPulse/blob/master/FABPULSE_PROJECT_SPEC.md)。

使用 Java 21、Spring Boot 4.2.1、HiveMQ MQTT Client 1.4。

## 啟動

1. 依 [FabPulse](https://github.com/AnthonyFuFu/FabPulse) 的說明啟動 MQTT Broker 與後端。後端要先啟動，否則第一次執行時，後端連線前的訊息不會被保留。
2. 啟動模擬器：
   - **STS**：`File → Import → Existing Maven Projects`，選這個資料夾，再對 `SimulatorApplication` 按右鍵選 `Run As → Spring Boot App`。
   - **指令**：`./mvnw spring-boot:run`，Windows 改用 `mvnw.cmd`。

模擬器會自動開始回報，每台設備每 5 秒一次。打開 http://localhost:8080/api/v1/equipment/ETCH-01/events 可以看到後端收到的事件。

## 觸發測試情境

模擬器啟動後，可以隨時觸發情境：

```bash
curl -X POST http://localhost:8090/api/v1/scenarios/equipment-down
curl -X POST "http://localhost:8090/api/v1/scenarios/equipment-down?equipmentId=CMP-01"
curl -X POST http://localhost:8090/api/v1/scenarios/normal-operation
```

| 情境 | 內容 |
|---|---|
| `normal-operation` | 全部設備恢復連線與正常運作 |
| `equipment-down` | 指定設備停機並送出警報，直到恢復正常 |
| `equipment-disconnected` | 指定設備停止回報，直到恢復正常 |
| `duplicate-event` | 同一個事件送出 3 次 |
| `delayed-event` | 送出一筆 10 分鐘前發生的事件 |
| `out-of-order-event` | 較新的 RUN 先送達，較舊的 IDLE 後送達 |
| `rapid-state-flapping` | 短時間內在 DOWN 與 RUN 之間切換 5 次 |
| `invalid-payload` | 送出 4 種無法處理的訊息 |
| `process-drift` | 指定設備的溫度逐漸升高，約 1 到 4 分鐘後超出管制界限，直到恢復正常 |
| `wrong-recipe` | 指定設備的下一個批次使用錯誤的配方，後端會扣留這個批次 |
| `queue-time-exceeded` | 下一個清洗完的批次不會進入爐管，約 10 到 15 分鐘後被扣留 |

沒有指定設備時使用 ETCH-01。也可以用環境變數 `SIMULATOR_SCENARIO` 指定一啟動就執行的情境。

網站的「模擬」頁也可以按按鈕觸發。觸發網址沒有登入保護，不要直接對外公開；正式站只允許區域網路使用。

## 觀看一批晶圓從投片到完成

最快的方法是在網站的「模擬」頁自己投一批，大約 20 分鐘完成；加工本身很快，時間主要花在等其他批次用完設備。

不投片時，模擬器也會自動投入。打開網站的「批次」頁，點進任何一批，就能看到它依序經過 16 個步驟，最後變成「已完成」。

照預設速度，一批最快約 50 分鐘完成。展示時把 `SIMULATOR_INTERVAL` 設成 `300ms`，約 3 分鐘就會完成一批。STS 的設定位置是 `Run Configurations → Environment`。

## 設定

| 環境變數 | 說明 | 預設值 |
|---|---|---|
| `MQTT_HOST`、`MQTT_PORT` | MQTT Broker 位址 | `localhost`、`1883` |
| `MQTT_USERNAME`、`MQTT_PASSWORD` | Broker 需要登入時填寫 | 空白 |
| `BACKEND_URL` | 後端位址，用來查詢投片、借用、扣留、重工與停用的原料 | `http://localhost:8080` |
| `SIMULATOR_PORT` | 觸發情境用的埠 | `8090` |
| `SIMULATOR_INTERVAL` | 每台設備回報的間隔 | `5s` |
| `SIMULATOR_SCENARIO` | 啟動後立刻執行的情境 | `normal-operation` |
| `SIMULATOR_TARGET` | 情境沒有指定設備時使用的設備 | `ETCH-01` |
| `SIMULATOR_EVENT_DELAY` | `delayed-event` 的延遲時間 | `10m` |

同時有 6 個批次依製程流程在設備之間移動，每一步約 3 分鐘，做完就補上新的一批。

模擬器同時扮演派工的角色，定時向後端查詢：

| 後端的紀錄 | 模擬器的反應 |
|---|---|
| 設備借出，或已經到借用時間 | 做完手上的批次就不再收到新的 |
| 批次被扣留 | 做完手上的步驟就離開產線，補上新的一批 |
| 人員在網頁投片 | 排在最前面加工，每步約 20 秒，比自動投入的批次快 |
| 批次判定重工 | 回到產線，從後端指定的曝光步驟重做 |
| 原料批號停用 | 下一次曝光換新的一批光阻 |

後端連不上時沿用上一次的結果，但不會加入投片與重工的批次，避免重複加工。

曝光步驟會回報光阻批號 `materialLotId`，每批用 12 次就換下一批。

設備清單與製程流程在 `src/main/resources/application.yml`，必須與後端 `fabpulse.sql` 一致，否則訊息會被拒收或批次被扣留。

## 測試

```bash
./mvnw verify
```

測試不需要 Docker。
