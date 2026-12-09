# 新增套裝指南（StyleForge 1.0.0）

StyleForge 會掃描 `model/` 下的每個子資料夾。每個資料夾代表一個套裝；不需要新增 Java 類別。

## 1. 建立資料夾

可使用專案附帶的 `tools/New-Suit.ps1` 自動建立三個檔案（執行時指定伺服器的 `plugins/StyleForge` 資料夾）：

```powershell
.\tools\New-Suit.ps1 -SuitId halloween -DisplayName "萬聖節套裝" -PluginDataFolder "D:\MinecraftServer\plugins\StyleForge"
```

插件首次啟動也會把 `templates/` 範本複製到資料資料夾，方便直接複製修改。

```text
plugins/StyleForge/
├── model/
│   ├── christmas/
│   └── halloween/                 # 新套裝 ID
│       ├── model.yml
│       └── particles.yml
└── shop/
    └── halloween.yml              # 同一個套裝的抽獎箱
```

套裝 ID 使用小寫英數、底線或連字號，長度最多 32 字元。`model/<id>/` 資料夾名稱是唯一權威 ID。

## 2. 建立模型資料

1. 複製 `templates/model.yml` 到 `model/<id>/model.yml`。
2. 修改 `suit.id`、`suit.display-name`、`suit.description`。
3. 在 `accessories` 定義可收藏配件。每項需設定 `part`（`HAT`、`SHOULDER` 或 `BACK`）、`icon` 及 `model-key`。
4. 在 `models.<model-key>.nodes` 使用原版 `BLOCK` 或 `ITEM` Display 節點組成模型。
5. 使用 `adjustment.position / rotation / scale` 調整整組配件；節點 `x/y/z` 調整單一模型零件。

每個 `model-key` 必須有至少一個有效 `nodes` 項目。所有 `accessories` 的 ID 只需在該套裝內唯一，玩家收藏 ID 會保存為 `<suit-id>:<accessory-id>`。

## 3. 建立粒子資料

複製 `templates/particles.yml` 到 `model/<id>/particles.yml`。`activation` 是完整套裝穿戴時的一次性效果；`continuous` 是完整套裝維持穿戴時循環播放的效果。

## 4. 建立抽獎箱

複製 `templates/shop.yml` 到 `shop/<id>.yml`，並將 `crate.suit-id` 設成同一個 ID。獎池中的 `ACCESSORY` 獎品必須引用 `model.yml` 中已存在的 accessory ID。所有 `probability` 相加必須剛好為 100，並且至少有一個 `NOTHING` 獎品。

獎品、退款、機率、價格、動畫、音效、限時日期及歷年禮包管理都可以透過 `/styleforge admin` 管理中心的 GUI 修改；一般玩家只能看見目前開放中的抽獎箱。

## 5. 載入新套裝

將檔案放好後，管理員在遊戲內開啟 `/styleforge admin`，點擊「重新載入設定」。重新載入後，仍從同一個管理中心管理套裝及抽獎箱。

## 6. 歷年禮包

抽獎箱啟用 `schedule.enabled` 並設定 `start-at` 和 `end-at` 後，系統只會在該區間販售。結束時間到達後，檔案會自動移到 `shop/history/`；不會再出現在一般商城。管理員可在 `/styleforge admin` 的「歷年禮包」入口檢視，並透過 GUI 建立新的販售副本。
