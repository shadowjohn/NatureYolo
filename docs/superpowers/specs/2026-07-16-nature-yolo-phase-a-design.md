# 物種辨識 App Phase A 設計

日期：2026-07-16
狀態：已核准

## 目標

建立一個以 Capacitor 為外殼、Android 與 iOS 均能執行的即時物件辨識 App。Phase A 聚焦在全螢幕相機、模型下載、ONNX 即時推論、紅色辨識框與可調信心門檻，並保留未來整合 Easymap JS 的空間。

## App 識別與平台

- App 名稱：`物種辨識`
- Bundle ID / Application ID：`tw.gis.natureapp`
- Android 最低版本：Android 10
- iOS 最低版本：iOS 15
- Phase A 僅支援直式畫面

## 技術選擇

- UI 外殼：Capacitor + Vue 3 + TypeScript
- Android 原生：Kotlin、CameraX、ONNX Runtime Mobile
- iOS 原生：Swift、AVFoundation、ONNX Runtime Mobile
- 即時相機、影像前處理、模型推論、NMS、BBox 繪製均留在原生層
- Web 層只處理下載按鈕、下載狀態、信心度控制與未來 Easymap 頁面

不採用 Cordova。也不把逐幀影像或逐幀框線經過 JavaScript bridge，以避免 WebView 轉換與橋接延遲。

## 啟動流程

1. 啟動 App，顯示品牌 SplashScreen 2 秒。
2. 進入全螢幕直式相機頁面，檢查並在需要時請求相機權限。
3. 沒有有效模型時，相機仍正常預覽，畫面中央顯示「下載辨識模型」。
4. 使用者按下按鈕後，原生層下載 project 11 ONNX 模型並回報百分比。
5. 下載完成後先驗證檔案大小，再用 ONNX Runtime 建立 Session。
6. 驗證成功後原子取代正式模型，隱藏下載按鈕並開始推論。
7. 後續啟動直接載入本機模型；不需網路即可辨識。

模型下載網址：

`https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11`

目前伺服器回傳 `Content-Length: 10788809`、`Content-Disposition: project_11_onnx.onnx`、`Accept-Ranges: none`。

## 模型儲存與標籤

- 下載時先寫入 `project_11_onnx.onnx.part`。
- Phase A 不做續傳；失敗或長度不符時刪除 `.part` 並允許重新下載。
- 新模型只有在檔案長度正確且 ONNX Session 可建立後才取代舊模型。
- 新模型失敗時保留可用的舊模型。
- `project_11_onnx.onnx` 固定視為標準 COCO 80 類模型，App 內建一份繁體中文 COCO 80 類標籤表。
- 若模型輸出類別數不是 80，停止推論並顯示模型不相容，不使用錯位標籤。
- 其他模型未來優先搭配 meta JSON；沒有 meta 時顯示 `類別 <index>`。

## 即時推論管線

每個平台各自實作相同流程：

1. 原生相機持續輸出流暢預覽。
2. 推論工作同一時間最多一個；忙碌時丟棄舊影格，只保留最新影格。
3. 依模型輸入 Tensor 尺寸做 letterbox、色彩與數值正規化。
4. 使用 ONNX Runtime 執行 YOLO11n 推論。
5. 原生端解析輸出、套用信心門檻及 NMS。
6. 將座標映射回相機預覽並繪製紅色 BBox。
7. 框上顯示繁中類別與信心度，例如 `鳥 78%`。

Phase A 不加入物件追蹤器或複雜框線插值。相機預覽不被推論阻塞，框線在每次新結果完成後更新並保留到下一次結果。

## 信心度控制

- 畫面底部顯示半透明浮動滑桿。
- 範圍：`0.05` 至 `0.90`
- 步進：`0.05`
- 預設值：`0.25`
- 拖拉時立即傳給原生推論管線並顯示百分比。
- 使用平台偏好儲存，App 重啟後沿用上次設定。

## 視覺資產

- SplashScreen 使用已核准的明亮版本：深色森林、四周植物、隱約動物輪廓與眼睛、中央品牌 Logo 及「物種AI辨識系統」。
- App Icon 使用已核准的深色底、青綠品牌符號版本，不含文字。
- 原始設計資產保存於：
  - `assets/branding/splash-source.png`
  - `assets/branding/app-icon-source.png`
- 實作時再由 Capacitor 資產工具產生 Android 與 iOS 各尺寸資源，不手工維護每個尺寸。

## 權限、生命週期與錯誤處理

- 相機權限拒絕：停止初始化相機，顯示原因與「前往設定」。
- Phase A 不宣告或請求定位權限；Phase B 加入 GPS 功能時，等使用者進入需要定位的功能再請求定位權限。
- 下載失敗：刪除 `.part`，顯示「重新下載」。
- 長度不符：視同下載失敗。
- ONNX Session 建立失敗或輸出格式不相容：不啟用新模型，保留舊模型並顯示錯誤。
- App 進入背景：停止相機分析與推論；回到前景後恢復。
- 沒有模型：只顯示相機預覽與下載按鈕，不視為崩潰或錯誤。

## 開發啟動指令

專案根目錄保留 `run.bat`，預設服務 USB 連接的 Android 實機：

1. 缺少前端套件時安裝套件。
2. 建置 Vue Web 資產。
3. 執行 Capacitor Android sync。
4. 檢查 `adb` 是否看得到已授權裝置。
5. 安裝 debug APK。
6. 啟動 `tw.gis.natureapp`。

找不到 Android SDK、`adb` 或裝置時，批次檔以非零代碼停止並顯示明確訊息。Windows 不負責建置 iOS；iOS 使用 macOS 與 Xcode 的標準流程。

## 驗收條件

- Android 10+ 與 iOS 15+ 實機可啟動。
- SplashScreen 顯示約 2 秒，畫面比例正確。
- 首次權限流程與拒絕後前往設定可用。
- 無模型時可預覽相機並顯示下載按鈕。
- project 11 可顯示下載百分比，完成後無需重啟即可推論。
- 重啟與離線狀態可載入已下載模型。
- project 11 的 80 類使用繁中名稱，其他無 meta 模型安全退回類別編號。
- 紅色框與類別文字座標正確。
- 信心度滑桿即時生效，重啟後保留。
- 相機預覽不因推論工作排隊而持續落後。
- App 背景與前景切換不崩潰且能恢復相機。
- Windows 上執行 `run.bat` 可將 App 安裝並啟動到已連接的 Android 實機。

## 延後範圍

Phase B：GPS、定位權限、Easymap JS 圖台、模型清單與切換、上層類群退回策略。定位權限在功能需要時詢問，不在 App 啟動時預先索取。

- 模型型錄：`GET https://nature.focusit.tw/NatureWeb/api/v1/api.php?mode=mobile_model_catalog`，使用最近 10 筆完成 ONNX 轉檔的 `train_id`、`train_name`、`class_count`、`onnx_size`、`zip_size`、`download_url`。
- 模型下載：`GET https://nature.focusit.tw/NatureWeb/api/v1/api.php?mode=mobile_model_download&id={train_id}`，下載 `mobile_model_{id}.zip`（ONNX + `meta.json`）。
- UI 支援下載、選擇已安裝模型，以及切回 Phase A 內建的 YOLO11n。
Phase C：拍照、相片保存、EXIF/GPS 寫入與觀察紀錄流程。
