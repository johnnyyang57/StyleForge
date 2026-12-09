# 0.0.2-beta-fix1

## 修正
- 修正 ShopManager 使用不存在的 `isCrateAvailable` 方法參考；改用 `CrateDefinition.isAvailableAt(now)`。
- 修正公告設定 GUI 未納入 InventoryClickEvent holder 判斷，令按鈕點擊可正常處理。

## 操作簡化
- `/xmas` 直接開啟玩家收藏衣櫃。
- 管理員在衣櫃底部可點擊「管理中心」。
- `/xmas admin` 直接開啟管理中心。
- `/xmas crateadmin` 不需要套裝 ID，也會開啟管理中心；附帶 ID 時可直達該套裝。
- 管理中心提供套裝選擇、歷年禮包、公告設定、玩家商城預覽及重新載入。
- 歷年禮包及公告設定的返回按鈕回到管理中心，導覽保持一致。

## 驗證
- 套裝／獎池 YAML 驗證通過。
- Java 原始碼括號結構及目標功能靜態檢查通過。
- 尚未在 JDK 25／Gradle 9.9.3 環境實際編譯。
