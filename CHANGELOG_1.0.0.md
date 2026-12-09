# StyleForge 1.0.0（造型工坊）

## 正式品牌命名
- 正式英文名稱：StyleForge。
- 正式中文名稱：造型工坊。
- `plugin.yml` 顯示名稱、作者、描述及 GUI 品牌已更新。
- JAR 檔名更新為 `StyleForge-1.0.0.jar`。
- 正式指令為 `/styleforge`；舊指令 `/xmas` 保留為 alias。

## 權限遷移與相容性
- 新權限：`styleforge.use`、`styleforge.admin`。
- 舊權限：`christmassuit.use`、`christmassuit.admin` 保留相容；程式會同時檢查新舊權限。

## 舊版資料夾遷移
- 首次啟動會從 `plugins/ChristmasSuit/` 複製尚未存在於 `plugins/StyleForge/` 的檔案。
- 不覆蓋任何已存在的 StyleForge 檔案。
- 原 `plugins/ChristmasSuit/` 保留不刪除，供使用者備份及回復。

## 保留功能
- 保留 0.0.2-beta-fix4 所有玩家收藏、配件穿戴、抽獎箱 GUI、玩家配件管理、Webhook、Skin 整合及公告功能。
- `/styleforge reload` 重新載入插件自身資料，不呼叫整服 reload。
- `/styleforge restart` 與 `/styleforge restart confirm` 保留二次確認及 restart-script 檢查。

## 驗證狀態
- 已更新 `plugin.yml`、Gradle/JAR 命名、PowerShell 建置腳本、指令說明、權限及品牌文字。
- 已加入舊資料夾安全複製遷移；舊資料不刪除，現有新資料不覆蓋。
- 實際 JDK 25／Gradle 9.9.3 編譯及 Paper 26.3 伺服器實機測試仍需在目標環境完成。
