# ChristmasSuit 0.0.2-beta-fix2

## 抽獎箱與獎品
- 抽獎輪播的獎品圖示不再顯示「抽獎動畫」Lore。
- 一般玩家的獎品預覽不再顯示內部獎品類型，只保留獎品名稱及機率。
- 抽獎箱名稱可在 `shop/<suit-id>.yml` 的 `crate.display-name` 設定繁體中文，也可從管理 GUI 點擊名稱設定按鈕後輸入。
- 新增 GUI 背包選取器：管理員可從開啟的 GUI 下方玩家背包點選物品加入獎池，保留原物品，不會消耗玩家背包物品；完整 ItemStack Meta 與數量會序列化。

## 玩家配件管理
- `/xmas player add <玩家> <套裝ID> <配件ID>`：強制增加玩家配件。
- `/xmas player remove <玩家> <套裝ID> <配件ID>`：移除玩家配件並同步清除對應穿戴狀態。
- `/xmas player list <玩家>`：列出玩家已擁有配件。
- `/xmas grant`、`/xmas revoke`、`/xmas owned` 可直接管理離線玩家資料。

## 設定檔與通知
- 新增 `messages.yml`，GUI 標題、按鈕、Lore、指令回應等文字均可覆寫。
- DiscordSRV 通知改為 Discord Webhook；URL、啟用開關及內容放在 `config.yml` 的 `announcements.full-set.webhook`。
- 公告管理 GUI 可切換 Webhook、設定 URL 及公告內容。
- 既有設定檔會補入 Webhook 預設值；舊 DiscordSRV 公告文字會保留成 Webhook 訊息範本，但不會自動啟用 Webhook。

## Skin 同步
- SkinsRestorer `SkinApplyEvent` 後延遲重建 Display Entity，避免在 Skin applier 尚未完成玩家 Profile 更新時過早重建。
- 重建後在多個延遲節點強制重送虛擬 Passenger 關係，不重複 respawn Display，降低換 Skin 後飾品脫離及閃爍。
- 重建時清除舊 Player Entity ID 對應，避免 Entity 映射殘留。

## 相容性
- 保留 Paper 原生 BlockDisplay／ItemDisplay、PacketEvents 虛擬 Passenger、Vault、SkinsRestorer API。
- 不使用資源包，不要求玩家安裝客戶端模組。
