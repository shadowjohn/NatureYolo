# 物種辨識

Capacitor + Vue 3 的 Phase A 行動版即時物件辨識。Android 使用 CameraX / Kotlin，iOS 使用 AVFoundation / Swift，兩端皆以 ONNX Runtime 執行 YOLO11n。

## Android 實機

需要 Node.js、Android SDK Platform Tools、Java 21+，並在 Android 10+ 手機開啟 USB 偵錯及同意電腦授權。

在 Windows 專案根目錄執行：

```bat
run.bat
```

腳本會建置 Web、同步 Capacitor、安裝 debug APK，並啟動 `tw.gis.natureapp`。若 `adb` 不在 `PATH`，會依序檢查 `ANDROID_SDK_ROOT`、`ANDROID_HOME`、使用者預設 SDK 目錄與 `D:\Android\sdk`；Java 會優先沿用可用的 `JAVA_HOME`，否則找 Android Studio JBR 或常見安裝目錄中的 JDK 21+。

## iOS（macOS）

需要 Xcode、CocoaPods 與 iOS 15+ 實機。在 macOS 執行：

```sh
npm install
npm run build
npx cap sync ios
cd ios/App
pod install
xcodebuild -workspace App.xcworkspace -scheme App -sdk iphonesimulator CODE_SIGNING_ALLOWED=NO build
open App.xcworkspace
cd ../..
```

在 Xcode 選擇簽章 Team 與實機後執行。可另跑純 Swift 後處理自我檢查：

```sh
swiftc ios/Checks/YoloPostprocessorCheck.swift ios/App/App/Detector/Detection.swift ios/App/App/Detector/YoloPostprocessor.swift -o /tmp/yolo-check
/tmp/yolo-check
```

## Phase 範圍

Phase A 僅包含直式相機、固定 YOLO11n 模型下載、即時紅色框與可調信心度。GPS / Easymap 留在 Phase B，拍照與 EXIF / GPS 留在 Phase C。

Phase B TODO：串接免登入的 `mobile_model_catalog` 取得模型型錄，透過 `mobile_model_download&id={train_id}` 下載 ONNX + `meta.json` ZIP，提供模型選擇並可切回內建 YOLO11n。
