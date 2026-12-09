# StyleForge 1.0.0（造型工坊）

StyleForge 是模組化 Paper 套裝與配件平台，提供模型套裝、玩家收藏、穿戴、粒子、Vault 抽獎箱、限時禮包、歷年紀錄與選用整合。正式插件名稱為 **StyleForge**，中文名稱為 **造型工坊**。

## 主要功能

- 自動掃描 `model/<suit-id>/model.yml` 和 `particles.yml`，可擴充多套裝。
- 玩家收藏資料永久保存；玩家使用 `/styleforge`（舊指令 `/xmas`）開啟收藏衣櫃並自行選擇配件穿戴。
- 每個套裝一個獨立抽獎箱，獎品可為配件、原版物品、金錢或銘謝惠顧。
- 原版物品獎品若沒有自訂名稱，預覽會使用 Minecraft 客戶端語系翻譯名稱；繁體中文客戶端會顯示繁體中文。需要固定自訂名稱時，可在抽獎箱獎品設定使用 `display-name`。
- Vault 扣款、重複配件退款、機率 GUI、獎品編輯、價格 GUI、動畫與音效 GUI。
- 管理員可從抽獎箱 GUI 打開背包選取器，直接點選玩家背包物品新增獎品，不需要逐件輸入指令，也不會消耗背包中的原物品。
- 抽獎箱名稱支援繁體中文，並可透過管理 GUI 修改。
- 管理中心提供玩家配件管理 GUI，可將穿戴狀態與持有配件分開管理，支援離線玩家。
- 穿戴狀態管理可分別設定各部位；只改變穿戴狀態，不會刪除收藏。
- 持有配件管理可透過 GUI 強制增加配件或永久刪除收藏；刪除後玩家必須重新抽獎取得。
- 內建 GUI 標題、按鈕、Lore 及玩家訊息可透過 `messages.yml` 覆寫。
- 限時販售、到期歸檔、歷年禮包檢視及重新開放。
- SkinsRestorer 官方 API 選用整合：換皮事件後延遲重建 Display，並重送虛擬 Passenger 關係。
- 集齊套裝可發布 Minecraft 全服廣播，亦可選用 Discord Webhook。

## 伺服器依賴

必要：
- Paper 26.3（與專案設定的 Paper API 相符）
- PacketEvents 2.14.0 或更新、且支援目前 Paper 版本
- Vault 與一個 Vault Economy Provider

選用整合：
- SkinsRestorer 15.x：使用官方 API；API 以 compileOnly 引入。
- Discord Webhook：不需要安裝 DiscordSRV，將 URL 設定在 `config.yml` 即可。

玩家客戶端不需要模組或資源包。

## 指令

- `/styleforge`：玩家配件收藏與穿戴面板。
- `/styleforge shop`：套裝商城。
- `/styleforge admin`：完整管理中心。
- `/styleforge help`：指令說明。
- `/styleforge reload`：重新載入插件設定、訊息、模型、粒子及商城資料。
- `/styleforge restart`：顯示整服重啟確認提示。
- `/styleforge restart confirm`：檢查 `spigot.yml` 的 `settings.restart-script` 後，呼叫 Spigot 內建重啟機制。

舊指令 `/xmas` 及其子指令保留為相容別名。管理指令需要 `styleforge.admin`；舊權限 `christmassuit.admin` 仍可使用。一般使用權限為 `styleforge.use`，舊權限 `christmassuit.use` 亦保留相容。

### 伺服器重啟設定

請在伺服器根目錄的 `spigot.yml` 指定可用的啟動腳本：

Windows：

```yaml
settings:
  restart-script: ./start.bat
```

Linux：

```yaml
settings:
  restart-script: ./start.sh
```

啟動腳本必須存在且可正常啟動伺服器。請先在維護時段手動測試腳本。

## 安裝與升級

1. 停止伺服器並備份 `plugins/ChristmasSuit/`。
2. 從 `plugins/` 移除舊的 `ChristmasSuit-*.jar`，不要同時載入舊版與 StyleForge，避免兩個插件競爭舊的 `/xmas` 指令。
3. 將 `StyleForge-1.0.0.jar` 放入 `plugins/`，再啟動伺服器。
4. 首次啟動會執行下方資料複製遷移；確認資料完整後再封存舊資料夾。

## 舊版資料遷移

首次以 StyleForge 1.0.0 啟動時，插件會把 `plugins/ChristmasSuit/` 中尚未存在於 `plugins/StyleForge/` 的檔案複製過去。既有 StyleForge 檔案不會被覆蓋；原本的 `plugins/ChristmasSuit/` 會保留作為備份。

請先備份整個 `plugins/ChristmasSuit/` 資料夾。確認 StyleForge 正常載入及玩家資料完整後，再自行決定是否封存舊資料夾。

## 設定檔

- `config.yml`：渲染、儲存、商城、公告、Webhook 與整合開關。
- `messages.yml`：內建玩家可見文字覆寫。
- `model/<suit-id>/model.yml`：套裝、配件、顯示名稱及模型節點。
- `shop/<suit-id>.yml`：抽獎箱名稱、獎品、機率、價格及排程。
- `playerdata/<uuid>.yml`：玩家收藏與穿戴紀錄。

## 編譯

使用 JDK 25 與 Gradle 9.9.3：

```powershell
Set-Location "D:\StyleForge-1.0.0"
Set-ExecutionPolicy -Scope Process Bypass -Force
.\build.ps1
```

輸出：`dist\StyleForge-1.0.0.jar`
