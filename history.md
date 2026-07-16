# History

## 2026-07-16

- 決定新 App 使用 Capacitor + Vue 3，App 名稱為「物種辨識」，識別碼為 `tw.gis.natureapp`。
- Android 與 iOS 各維護小型原生相機/ONNX 推論模組；BBox 也在原生層繪製。
- Phase A 使用 project 11 YOLO11n ONNX，檔名對應內建 COCO 80 類繁中標籤。
- 信心度改為 `0.05` 至 `0.90` 可調滑桿，預設 `0.25` 並保存設定。
- 伺服器透過 Apache `ap_trust_cgilike_cl` 修正 CGI-like 回應的 `Content-Length`；project 11 實測為 `10788809` bytes。
- Phase A 僅做直式相機、模型下載與即時辨識；GPS/Easymap 延後至 Phase B，拍照/EXIF 延後至 Phase C。
- Phase A 啟動時檢查並請求相機權限；定位權限等 Phase B 的 GPS 功能實際需要時才詢問。
- 專案根目錄將提供 `run.bat`，讓 Windows 一個指令安裝並啟動連接的 Android 實機。
- 完整設計見 `docs/superpowers/specs/2026-07-16-nature-yolo-phase-a-design.md`。
- 已完成 Phase A 實作計畫；實測 project 11 ONNX 為 input `[1,3,640,640]`、output `[1,84,8400]`、opset 14 且無 metadata。

## 2026-07-16

- Phase A 實作採用 `.worktrees/` 隔離工作區，開發分支為 `codex/nature-yolo-phase-a`，避免直接在 `main` 修改。
