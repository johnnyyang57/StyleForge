# ChristmasSuit 0.0.2-beta-fix4

## 本次修改
- 完整套裝集齊通知新增可設定顏色、粗體與前綴；顏色支援 Minecraft 命名顏色及 `#RRGGBB`。
- 升級既有設定時，自動補入通知顏色、粗體與前綴設定，不覆蓋管理員既有設定。
- 抽獎預覽中的獎品名稱統一使用金色粗體，包含 GUI 新增的實體物品及原有配件。
- 抽獎預覽清除物品資料內殘留的「類型：」及「抽獎動畫」Lore，並避免重複顯示中獎機率。
- 公開指令收斂為 `/xmas`、`/xmas shop`、`/xmas admin`、`/xmas help`。
- 玩家配件、穿戴狀態、抽獎箱、歷年禮包、公告及重新載入統一從 `/xmas admin` 管理面板進入；移除重複的指令入口及 Tab 補全。
- 修正 messages.yml 含句點文字鍵被 Bukkit 拆成巢狀路徑後，錯誤顯示 MemorySection[...] 的問題。
- 更新 README、套裝建立文件、PowerShell 新套裝工具提示、指令用法與版本資訊。

## 驗證界線
- 需完成 YAML 重複鍵檢查、套裝資料驗證、Java 原始碼結構檢查及命令引用檢查。
- 本環境只有 OpenJDK 21，沒有 Gradle 9.9.3／Gradle Wrapper，故不能在此執行 JDK 25 的實際 Gradle 編譯，也未進行 Paper 26.3 實機驗收。
