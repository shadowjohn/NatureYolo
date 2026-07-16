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
- 已建立 Vue 3 + Capacitor 8 雙平台骨架；Android 最低 API 29、iOS 最低 15，兩者皆鎖定直式。
- TypeScript 7 與 `vue-tsc` 目前不相容，因此鎖定 TypeScript 5.9；Capacitor 8 Android 需要 Java 21+，本機預設 `JAVA_HOME` 仍是 JDK 8，改用既有 JDK 22 驗證建置。
- 已完成 Web/native 偵測器介面、COCO 80 類繁中標籤與相機透明 overlay；包含 2 秒品牌啟動畫面、模型下載/錯誤/權限狀態、下載進度及可保存的信心度滑桿。
- Web 啟動狀態改以 `start()` 的 `modelReady` 回傳值兜底；信心度設定會排除非有限值並限制在 `0.05` 至 `0.90`，原生 listener 在延遲註冊期間卸載也會正確釋放。
- `start()` 回傳結果不會覆蓋相機權限拒絕或錯誤狀態；若讀取偏好設定期間 App 已卸載，也不會再啟動原生偵測器。
- Android 已加入 CameraX 1.6.1 與 ONNX Runtime 1.27.0，完成固定 `[1,3,640,640]` / `[1,84,8400]` YOLO11n CPU 推論、NCHW 前處理、正規化框與 class-aware NMS；信心門檻預設 `0.25`。
- Android 已完成 `NatureDetector` 原生 bridge：僅請求相機權限，使用 CameraX 後鏡頭即時預覽與單一 in-flight 推論，原生紅框顯示繁中類別與信心度，背景自動 unbind、回前景重綁。
- project 11 模型固定驗證 `10788809` bytes，下載先寫 `.part`、用臨時 ONNX session 驗證，再以原子替換保存；失敗只移除暫存檔並保留既有模型。
- CameraX 內建 `ImageProxy.toBitmap()` 負責 YUV row/pixel stride，再套用已測試的 frame rotation；BBox 依 PreviewView 的 center-crop 對應來源畫面比例。
- 本機已通過 Web build/test、Capacitor Android sync、Android unit tests 與 debug APK 組建；此環境找不到 adb，實機權限、相機、下載與即時框選仍待 Android 10+ 裝置驗收。
- Android gate 修正：模型安裝以同步 generation state 取得最新信心門檻，較舊的非同步 start/download 不再覆蓋新設定；threshold 更新與 detector 安裝皆序列化在同一 inference executor。
- 推論轉檔、executor 或 ONNX 失敗時會清除舊框、只送出一次 `state:error` 並停止後續推論；重新 start 或安裝新 detector 才 reset，camera preview 繼續保留。
- CameraX Preview/Analysis 改由同一 `UseCaseGroup` 與 `PreviewView.viewPort` 綁定，Analysis 先套用 `ImageProxy.cropRect` 再旋轉；背景回前景也會重新檢查 CAMERA 權限。
- 模型檔名明確拒絕 `.` / `..`，原子保存失敗測試改為驗證實際例外；Android lint 的相機 feature 與 manifest 順序錯誤一併修正。
- Android 第三輪 gate：generation 驗證與 detector/threshold 實際寫入改為同一個同步 commit；舊 start/download 在排隊、安裝後等待主執行緒 callback，或 threshold 更新期間遇到新 generation，都只會回報已被取代，不再送出舊 `model-ready`。
- Detector replacement 與 threshold update 以內部 typed outcome 保證 stopped、executor rejection、commit/close 例外皆完成一次 callback；未取得 ownership 的新 detector 必定關閉，已安裝 detector 不會被錯誤關閉，download flag 則由 `finally` 在所有完成路徑重設。
- iOS 已加入官方 `onnxruntime-objc` 1.27.0、固定 YOLO11n shape/name 驗證、BGRA 到 NCHW 前處理及與 Android 一致的 class-aware NMS；Windows 無 Swift/Xcode，仍待 macOS 執行 `pod install`、Swift self-check 與 simulator build。
- iOS 推論輸入改為固定 `NSMutableData` backing、輸出在 `ORTValue` 明確存活範圍內複製，並以單鎖保護共用 buffer 與信心門檻，避免 bridge 滑桿和推論 data race。
- iOS NCHW backing 的 raw memory 在每次前處理時明確 `bindMemory` 為 `Float`，裸 pointer 僅存活於該次同步推論，不跨越 `NSMutableData` lifetime。
- Phase B TODO 已記錄新的免登入手機模型 API：`mobile_model_catalog` 取得最近 10 筆型錄，`mobile_model_download&id={train_id}` 下載 ONNX + `meta.json` ZIP；後續提供模型下載、選擇與切回內建 YOLO11n。
- iOS 已完成 `NatureDetector` 原生 bridge、後鏡頭 AVFoundation 預覽、BGRA 單序列推論與原生紅框；只在相機權限尚未決定時詢問，背景停止、回前景重新檢查權限。
- iOS 模型下載固定驗證 HTTPS、HTTP 200 與 `10788809` bytes，先以暫存 `YoloDetector` 驗證，再用 `replaceItemAt`／首次 `moveItem` 保存；失敗只刪 `.part` 並保留舊模型。
- iOS 靜態契約、plist、Xcode project parser 與 Web 21 項測試已通過；Windows 無 Swift/Xcode，仍待 macOS 跑 pure Swift self-check、`pod install`、`xcodebuild` 與 iOS 15+ 實機驗收。
- iOS review 修正：Debug xcconfig 以 optional include 串接 CocoaPods、Phase A 僅接受固定 project 11 HTTPS URL；所有非同步模型結果會在主執行緒以 generation lock 原子確認後才通知或完成 call。
- iOS ModelStore 先取得下載 ownership 才清 `.part`，完成後會 invalidate URLSession；cancel 會清理當次暫存並恰好完成一次 pending callback，避免 busy 下載互刪與 delegate cycle。
- iOS 第二輪 race 修正：threshold callback 也必須通過目前 generation 才能完成；模型檔案只會在 task ownership lock 內短暫重驗並 commit，cancel-first 的舊 delegate 不再能建立 `.part` 或替換 final。
- Phase A 已套用核准的 Splash 與 App icon；Web Splash 從元件建立起至少顯示 2 秒，listener 初始化耗時也計入總時間。
- 新增 Windows `run.bat`：自動尋找 adb 與 Java 21+、建置、同步、安裝並啟動已授權的 Android 實機。
- Android adaptive icon 也使用品牌圖，不再沿用 Capacitor 預設前景；資產產生限定 Android/iOS，未保留 PWA 或暫存 alias。
- `run.bat` 已在 V2302（Android 15）實機成功安裝並啟動 `tw.gis.natureapp`；App 程序存活且無近期 AndroidRuntime crash，首次相機權限提示保留給使用者操作。
- 實機框選縮在左上角的根因是 project 11 ONNX 已輸出 `0...1` 正規化 xywh，Android/iOS 後處理卻又除以 `640`；兩端已改為直接換算 corners 並限制在 `0...1`，以實際模型候選座標加入回歸檢查。
- Android adaptive icon 改用正確的 108dp 密度資產且移除重複 inset；`run.bat` 可搜尋常見廠牌的任意 JDK 21+，README 的 Swift 自我檢查也會先回到專案根目錄。
- Windows `for /d` 不會展開被雙引號包住的 wildcard；JDK 搜尋改用 `dir /b /ad` 列舉含空白路徑，並以模擬 JDK 17/21 的行為檢查避免回歸。
- V2302（Android 15）實機已確認 YOLO 紅框會正確包住畫面物件，並顯示繁中類別與信心度；驗收畫面辨識出電視、椅子、杯子與手機，門檻為 `0.25`，且無 AndroidRuntime crash。
- Android/iOS 相機前處理改為等比例置中的 YOLO letterbox（`114/255` padding），後處理會先移除 padding、還原來源畫面正規化座標並丟棄退化框，再執行 class-aware NMS；iOS 標籤同步顯示繁中名稱與四捨五入百分比，Android Phase A 僅接受固定 project 11 URL。
- letterbox 最終版已由 `run.bat` 重裝至 V2302（Android 15）並實機確認；畫面以紅框正確標示「書 27%」，信心門檻 `0.25`，程序存活且 logcat 無 AndroidRuntime crash。
