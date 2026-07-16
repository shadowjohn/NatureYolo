# NatureYolo Phase A Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立可在 Android 與 iOS 實機執行的「物種辨識」Capacitor App，支援原生相機、下載 YOLO11n ONNX、繁中 COCO 80 類紅色辨識框與可調信心度。

**Architecture:** Vue/TypeScript WebView 只負責 2 秒品牌畫面、下載按鈕、進度與信心度滑桿。透明 WebView 下方各放一個原生相機 View；Kotlin/Swift 原生端負責影像、ONNX Runtime、NMS 與 BBox，不傳影格或逐幀結果經過 JavaScript bridge。

**Tech Stack:** Capacitor 8、Vue 3、TypeScript、Vite、Vitest、Kotlin、CameraX 1.6.1、Swift、AVFoundation、ONNX Runtime Mobile 1.27.0、Android JUnit、Swift assert self-check。

## Global Constraints

- App 名稱固定為 `物種辨識`。
- Bundle ID / Application ID 固定為 `tw.gis.natureapp`。
- Android 最低版本為 Android 10；iOS 最低版本為 iOS 15。
- Phase A 鎖定直式畫面，只請求相機權限，不宣告或請求定位權限。
- 模型網址固定為 `https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11`。
- 模型檔名固定為 `project_11_onnx.onnx`，長度為 `10788809` bytes。
- 模型實測格式為 input `images [1,3,640,640]`、output `output0 [1,84,8400]`、opset 14、無 metadata。
- 信心度範圍 `0.05–0.90`、步進 `0.05`、預設 `0.25`。
- 不加入追蹤器、模型清單、GPS、Easymap、拍照或 EXIF。
- 每次重要完成或踩雷更新 `history.md`；不提交暫存、IDE 或環境檔。

---

## File Map

```text
package.json                         npm scripts and dependencies
capacitor.config.ts                 app identity, webDir, native splash settings
vite.config.ts                      Vue + Vitest configuration
src/App.vue                         splash, model state, download progress, slider UI
src/App.test.ts                     web state and interaction checks
src/main.ts                          Vue entry
src/style.css                        transparent WebView and overlay styling
src/detector.ts                      Capacitor plugin contract and event types
src/coco80.zh-TW.ts                 single COCO 80 Traditional Chinese source
src/coco80.zh-TW.test.ts            label count/order check

android/app/src/main/java/tw/gis/natureapp/MainActivity.kt
android/app/src/main/java/tw/gis/natureapp/detector/Detection.kt
android/app/src/main/java/tw/gis/natureapp/detector/YoloPostprocessor.kt
android/app/src/main/java/tw/gis/natureapp/detector/YoloDetector.kt
android/app/src/main/java/tw/gis/natureapp/detector/ModelStore.kt
android/app/src/main/java/tw/gis/natureapp/detector/DetectorCameraView.kt
android/app/src/main/java/tw/gis/natureapp/detector/DetectorOverlayView.kt
android/app/src/main/java/tw/gis/natureapp/detector/NatureDetectorPlugin.kt
android/app/src/test/java/tw/gis/natureapp/detector/YoloPostprocessorTest.kt
android/app/src/test/java/tw/gis/natureapp/detector/ModelStoreTest.kt

ios/App/App/Detector/Detection.swift
ios/App/App/Detector/YoloPostprocessor.swift
ios/App/App/Detector/YoloDetector.swift
ios/App/App/Detector/ModelStore.swift
ios/App/App/Detector/DetectorCameraView.swift
ios/App/App/Detector/DetectorOverlayView.swift
ios/App/App/Detector/NatureDetectorPlugin.swift
ios/Checks/YoloPostprocessorCheck.swift

run.bat                             one-command Android build/install/launch
README.md                           prerequisites, Android run and macOS iOS build
history.md                          milestone record
```

### Task 1: Scaffold the Capacitor/Vue project

**Files:**
- Create: `package.json`
- Create: `index.html`
- Create: `tsconfig.json`
- Create: `tsconfig.app.json`
- Create: `vite.config.ts`
- Create: `capacitor.config.ts`
- Create: `src/main.ts`
- Create: `src/App.vue`
- Create: `src/style.css`
- Create: `.gitignore`
- Generate: `android/`
- Generate: `ios/`

**Interfaces:**
- Produces: Vite `dist/`, Capacitor Android/iOS projects, `npm run build`, `npm test`.

- [ ] **Step 1: Create the minimal npm project**

Run:

```powershell
npm init -y
npm install vue @capacitor/core @capacitor/android @capacitor/ios @capacitor/splash-screen @capacitor/preferences
npm install -D typescript vue-tsc vite @vitejs/plugin-vue @capacitor/cli @capacitor/assets vitest @vue/test-utils jsdom
```

Set these scripts in `package.json`:

```json
{
  "scripts": {
    "dev": "vite",
    "build": "vue-tsc -b && vite build",
    "test": "vitest run",
    "android:sync": "npm run build && cap sync android"
  }
}
```

- [ ] **Step 2: Add the smallest buildable Vue entry**

`src/main.ts`:

```ts
import { createApp } from 'vue'
import App from './App.vue'
import './style.css'

createApp(App).mount('#app')
```

`src/App.vue`:

```vue
<template><main aria-label="物種辨識"></main></template>
```

`src/style.css`:

```css
html, body, #app { width: 100%; height: 100%; margin: 0; background: transparent; }
body { overflow: hidden; font-family: system-ui, sans-serif; }
```

`vite.config.ts`:

```ts
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  test: { environment: 'jsdom' },
})
```

- [ ] **Step 3: Configure Capacitor identity and 2-second native handoff**

`capacitor.config.ts`:

```ts
import type { CapacitorConfig } from '@capacitor/cli'

const config: CapacitorConfig = {
  appId: 'tw.gis.natureapp',
  appName: '物種辨識',
  webDir: 'dist',
  plugins: {
    SplashScreen: {
      launchAutoHide: true,
      launchShowDuration: 500,
      backgroundColor: '#02090aff',
      showSpinner: false,
    },
  },
}

export default config
```

The full branded image remains an in-app overlay for 2 seconds because Android 12+ native splash screens do not support arbitrary full-screen artwork.

- [ ] **Step 4: Generate native projects and set platform floors/orientation**

Run:

```powershell
npx cap add android
npx cap add ios
```

Set Android `minSdk = 29`, portrait activity orientation, and iOS deployment target `15.0` with portrait-only device orientations. On Windows, generate iOS files but defer CocoaPods/Xcode commands to macOS.

- [ ] **Step 5: Verify scaffold**

Run:

```powershell
npm run build
npx cap sync android
Push-Location android
.\gradlew.bat assembleDebug
Pop-Location
```

Expected: Vite build succeeds and `android/app/build/outputs/apk/debug/app-debug.apk` exists.

- [ ] **Step 6: Commit**

```powershell
git add package.json package-lock.json index.html tsconfig*.json vite.config.ts capacitor.config.ts src .gitignore android ios
git commit -m "chore: scaffold Capacitor mobile app"
```

### Task 2: Add the Web/native contract, labels, and overlay UI

**Files:**
- Create: `src/detector.ts`
- Create: `src/coco80.zh-TW.ts`
- Create: `src/coco80.zh-TW.test.ts`
- Modify: `src/App.vue`
- Create: `src/App.test.ts`
- Modify: `src/style.css`

**Interfaces:**
- Produces: `NatureDetector.start`, `downloadModel`, `setThreshold`, `openSettings` and native events `state`, `downloadProgress`.
- Consumes: `@capacitor/preferences` for the persisted threshold.

- [ ] **Step 1: Write the failing COCO label check**

`src/coco80.zh-TW.test.ts`:

```ts
import { describe, expect, it } from 'vitest'
import { COCO80_ZH_TW } from './coco80.zh-TW'

describe('COCO80_ZH_TW', () => {
  it('keeps the model class order', () => {
    expect(COCO80_ZH_TW).toHaveLength(80)
    expect(COCO80_ZH_TW[0]).toBe('人')
    expect(COCO80_ZH_TW[14]).toBe('鳥')
    expect(COCO80_ZH_TW[79]).toBe('牙刷')
  })
})
```

Run: `npm test -- src/coco80.zh-TW.test.ts`

Expected: FAIL because the module does not exist.

- [ ] **Step 2: Add the complete 80-label source**

`src/coco80.zh-TW.ts` exports one readonly array in official COCO order:

```ts
export const COCO80_ZH_TW = [
  '人', '自行車', '汽車', '機車', '飛機', '公車', '火車', '卡車', '船', '交通號誌',
  '消防栓', '停止標誌', '停車計時器', '長椅', '鳥', '貓', '狗', '馬', '羊', '牛',
  '大象', '熊', '斑馬', '長頸鹿', '背包', '雨傘', '手提包', '領帶', '行李箱', '飛盤',
  '滑雪板', '單板滑雪板', '運動球', '風箏', '棒球棒', '棒球手套', '滑板', '衝浪板', '網球拍', '瓶子',
  '酒杯', '杯子', '叉子', '刀子', '湯匙', '碗', '香蕉', '蘋果', '三明治', '柳橙',
  '青花菜', '胡蘿蔔', '熱狗', '披薩', '甜甜圈', '蛋糕', '椅子', '沙發', '盆栽', '床',
  '餐桌', '馬桶', '電視', '筆記型電腦', '滑鼠', '遙控器', '鍵盤', '手機', '微波爐', '烤箱',
  '烤麵包機', '水槽', '冰箱', '書', '時鐘', '花瓶', '剪刀', '泰迪熊', '吹風機', '牙刷',
] as const
```

Run: `npm test -- src/coco80.zh-TW.test.ts`

Expected: PASS.

- [ ] **Step 3: Define the exact Capacitor contract**

`src/detector.ts`:

```ts
import { registerPlugin, type PluginListenerHandle } from '@capacitor/core'

export type DetectorState = 'camera-ready' | 'permission-denied' | 'model-missing' | 'downloading' | 'model-ready' | 'error'
export type StateEvent = { state: DetectorState; message?: string }
export type ProgressEvent = { received: number; total: number; percent: number }

export interface NatureDetectorPlugin {
  start(options: { modelUrl: string; modelFilename: string; labels: string[]; threshold: number }): Promise<{ modelReady: boolean }>
  downloadModel(): Promise<void>
  setThreshold(options: { value: number }): Promise<void>
  openSettings(): Promise<void>
  addListener(event: 'state', listener: (event: StateEvent) => void): Promise<PluginListenerHandle>
  addListener(event: 'downloadProgress', listener: (event: ProgressEvent) => void): Promise<PluginListenerHandle>
}

export const NatureDetector = registerPlugin<NatureDetectorPlugin>('NatureDetector')
```

- [ ] **Step 4: Write failing App interaction checks**

`src/App.test.ts` starts with a complete hoisted native mock:

```ts
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App.vue'

const mocks = vi.hoisted(() => ({
  stateListener: (_event: { state: string; message?: string }) => {},
  progressListener: (_event: { received: number; total: number; percent: number }) => {},
  start: vi.fn(async () => ({ modelReady: false })),
  downloadModel: vi.fn(async () => {}),
  setThreshold: vi.fn(async () => {}),
  openSettings: vi.fn(async () => {}),
  preferencesGet: vi.fn(async () => ({ value: null as string | null })),
  preferencesSet: vi.fn(async () => {}),
}))

vi.mock('./detector', () => ({
  NatureDetector: {
    start: mocks.start,
    downloadModel: mocks.downloadModel,
    setThreshold: mocks.setThreshold,
    openSettings: mocks.openSettings,
    addListener: vi.fn(async (event: string, listener: (event: any) => void) => {
      if (event === 'state') mocks.stateListener = listener
      else mocks.progressListener = listener
      return { remove: vi.fn(async () => {}) }
    }),
  },
}))

vi.mock('@capacitor/preferences', () => ({
  Preferences: { get: mocks.preferencesGet, set: mocks.preferencesSet },
}))

beforeEach(() => {
  vi.useFakeTimers()
  vi.clearAllMocks()
})
```

Then add the interaction checks:

```ts
it('downloads when the model is missing', async () => {
  const wrapper = mount(App)
  await vi.advanceTimersByTimeAsync(2000)
  mocks.stateListener({ state: 'model-missing' })
  await flushPromises()
  await wrapper.get('button[data-test="download"]').trigger('click')
  expect(mocks.downloadModel).toHaveBeenCalledOnce()
})

it('clamps and persists threshold changes', async () => {
  const wrapper = mount(App)
  await vi.advanceTimersByTimeAsync(2000)
  await wrapper.get('input[data-test="threshold"]').setValue('0.05')
  expect(mocks.setThreshold).toHaveBeenCalledWith({ value: 0.05 })
  expect(mocks.preferencesSet).toHaveBeenCalledWith({ key: 'confidenceThreshold', value: '0.05' })
})
```

Run: `npm test -- src/App.test.ts`

Expected: FAIL because the controls do not exist.

- [ ] **Step 5: Implement the minimal overlay**

`src/App.vue` must:

- show `assets/branding/splash-source.png` for 2 seconds before calling `start`;
- pass the fixed URL, filename, 80 labels and stored threshold;
- show the centered download/retry button for `model-missing` or `error`;
- show percentage while downloading;
- show an accessible bottom range input with `min="0.05"`, `max="0.90"`, `step="0.05"`;
- show an `前往設定` button only for `permission-denied`;
- remove native event listeners on unmount.

Use this single initialization shape:

```ts
await NatureDetector.start({
  modelUrl: 'https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11',
  modelFilename: 'project_11_onnx.onnx',
  labels: [...COCO80_ZH_TW],
  threshold: Number(saved.value ?? '0.25'),
})
```

Run: `npm test && npm run build`

Expected: all Web checks pass and Vite builds.

- [ ] **Step 6: Commit**

```powershell
git add src
git commit -m "feat: add detector controls and COCO labels"
```

### Task 3: Implement and check the Android YOLO core

**Files:**
- Modify: `android/app/build.gradle`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/Detection.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/YoloPostprocessor.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/YoloDetector.kt`
- Create: `android/app/src/test/java/tw/gis/natureapp/detector/YoloPostprocessorTest.kt`

**Interfaces:**
- Produces: `YoloPostprocessor.parse(output, threshold, iouThreshold)` and `YoloDetector.detect(bitmap)`.
- Detection coordinates are normalized to the 640×640 letterboxed input.

- [ ] **Step 1: Add stable native dependencies**

```kotlin
val cameraxVersion = "1.6.1"
implementation("androidx.camera:camera-camera2:$cameraxVersion")
implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
implementation("androidx.camera:camera-view:$cameraxVersion")
implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
```

- [ ] **Step 2: Write the failing parser test**

Create a channel-major `[1, 6, 2]` output containing two overlapping class-0 boxes and assert that thresholding plus class-aware NMS returns one detection:

```kotlin
@Test fun keepsHighestOverlappingBox() {
    val output = arrayOf(
        floatArrayOf(.50f, .51f), floatArrayOf(.50f, .51f),
        floatArrayOf(.40f, .40f), floatArrayOf(.40f, .40f),
        floatArrayOf(.90f, .70f), floatArrayOf(.10f, .20f),
    )
    val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)
    assertEquals(1, result.size)
    assertEquals(.90f, result.single().confidence, .001f)
}
```

Run: `android\gradlew.bat -p android testDebugUnitTest --tests "*YoloPostprocessorTest"`

Expected: FAIL because the classes do not exist.

- [ ] **Step 3: Implement normalized boxes and class-aware NMS**

`Detection.kt`:

```kotlin
data class Detection(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val classIndex: Int, val confidence: Float,
)
```

`YoloPostprocessor.parse` must infer `classCount = output.size - 4`, scan each candidate, reject confidence below threshold or invalid coordinates, sort descending, and suppress only same-class boxes with IoU `>= 0.45`.

Add the required ceiling comment above the NMS loop:

```kotlin
// ponytail: O(n²) NMS is fine for YOLO11n candidates above threshold; replace only if profiling proves it hot.
```

Run the focused test again; expected PASS.

- [ ] **Step 4: Implement the fixed-shape ONNX session**

`YoloDetector` must validate exactly:

```kotlin
require(inputShape.contentEquals(longArrayOf(1, 3, 640, 640)))
require(outputShape.contentEquals(longArrayOf(1, 84, 8400)))
require(labels.size == 80)
```

Use one reusable direct `FloatBuffer`, `Bitmap.createScaledBitmap`, NCHW RGB normalization to `0...1`, and the default CPU execution provider. Do not add NNAPI until physical-device profiling shows CPU inference misses the target.

Add:

```kotlin
// ponytail: Bitmap preprocessing is the Phase A ceiling; use direct pixel-buffer conversion only if measured latency requires it.
```

Run: `android\gradlew.bat -p android testDebugUnitTest assembleDebug`

Expected: tests pass and APK builds.

- [ ] **Step 5: Commit**

```powershell
git add android
git commit -m "feat(android): add YOLO postprocessing core"
```

### Task 4: Add Android camera, model download, and native bridge

**Files:**
- Modify: `android/app/src/main/AndroidManifest.xml`
- Modify: `android/app/src/main/java/tw/gis/natureapp/MainActivity.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/ModelStore.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/DetectorOverlayView.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/DetectorCameraView.kt`
- Create: `android/app/src/main/java/tw/gis/natureapp/detector/NatureDetectorPlugin.kt`
- Create: `android/app/src/test/java/tw/gis/natureapp/detector/ModelStoreTest.kt`

**Interfaces:**
- Consumes: Task 2 `NatureDetectorPlugin` contract and Task 3 `YoloDetector`.
- Produces: Android implementation of `NatureDetector` and native camera/BBox UI.

- [ ] **Step 1: Write the failing length validation check**

```kotlin
@Test fun rejectsWrongLength() {
    assertFailsWith<IOException> { ModelStore.validateLength(10_788_809, 10_000_000) }
}
```

Run the focused test; expected FAIL.

- [ ] **Step 2: Implement atomic model storage with native APIs only**

`ModelStore` must use `HttpsURLConnection`, write to `<filename>.part`, require positive `Content-Length`, emit received/total progress, call `validateLength`, validate by opening and closing a temporary `YoloDetector`, then use `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`. On any failure, delete only `.part`; never delete the existing final model.

Run the focused test; expected PASS.

- [ ] **Step 3: Implement the overlay**

`DetectorOverlayView` stores the latest immutable detection list and draws:

```kotlin
paint.style = Paint.Style.STROKE
paint.color = Color.RED
paint.strokeWidth = 4f * resources.displayMetrics.density
```

Map normalized letterbox coordinates into the center-cropped preview bounds and draw `"${labels[d.classIndex]} ${(d.confidence * 100).roundToInt()}%"`. Retain the last result until the next result arrives.

- [ ] **Step 4: Implement CameraX with one in-flight inference**

`DetectorCameraView` contains `PreviewView` and `DetectorOverlayView`, binds rear-camera Preview + ImageAnalysis with `STRATEGY_KEEP_ONLY_LATEST`, converts the current frame to Bitmap, closes every `ImageProxy` in `finally`, and uses `AtomicBoolean` so no second inference starts while one is active. Stop/unbind on background and resume on foreground.

- [ ] **Step 5: Implement and register the Capacitor plugin**

Declare only `android.permission.CAMERA`. Register `NatureDetectorPlugin` in `MainActivity`. Insert `DetectorCameraView` directly below `bridge.webView`, make the WebView transparent, request camera permission from `start`, and implement the four methods/events from Task 2. All UI mutations run on the main thread; downloads and inference use executors.

- [ ] **Step 6: Verify on Android**

Run:

```powershell
npm run build
npx cap sync android
android\gradlew.bat -p android testDebugUnitTest assembleDebug
```

Then install on a physical Android 10+ device and verify: permission prompt, camera preview, missing-model event, download progress, model-ready event, red boxes, threshold change, background/resume.

- [ ] **Step 7: Update history and commit**

```powershell
git add android history.md
git commit -m "feat(android): add native live detection"
```

### Task 5: Implement and self-check the iOS YOLO core

**Files:**
- Modify: `ios/App/Podfile`
- Create: `ios/App/App/Detector/Detection.swift`
- Create: `ios/App/App/Detector/YoloPostprocessor.swift`
- Create: `ios/App/App/Detector/YoloDetector.swift`
- Create: `ios/Checks/YoloPostprocessorCheck.swift`

**Interfaces:**
- Produces: Swift `YoloPostprocessor.parse` and `YoloDetector.detect(pixelBuffer:)` matching Android behavior.

- [ ] **Step 1: Add ONNX Runtime on macOS**

Add:

```ruby
pod 'onnxruntime-objc', '1.27.0'
```

Run from `ios/App`: `pod install`.

Expected: workspace dependency installation succeeds.

- [ ] **Step 2: Write the failing assert self-check**

`ios/Checks/YoloPostprocessorCheck.swift` builds the same `[6][2]` candidate data as Android and contains:

```swift
@main enum Check {
    static func main() {
        let result = YoloPostprocessor.parse(output: output, threshold: 0.25, iouThreshold: 0.45)
        assert(result.count == 1)
        assert(abs(result[0].confidence - 0.90) < 0.001)
        print("YoloPostprocessorCheck PASS")
    }
}
```

Run:

```bash
xcrun swiftc ios/App/App/Detector/Detection.swift ios/App/App/Detector/YoloPostprocessor.swift ios/Checks/YoloPostprocessorCheck.swift -o /tmp/nature-yolo-check
/tmp/nature-yolo-check
```

Expected: compile failure because production files do not exist.

- [ ] **Step 3: Implement the matching Swift parser**

Use the same normalized `Detection` fields, class-aware NMS, threshold rules and `O(n²)` ceiling comment as Android. Re-run the command; expected `YoloPostprocessorCheck PASS`.

- [ ] **Step 4: Implement the fixed-shape ORT session**

`YoloDetector` validates `[1,3,640,640]`, `[1,84,8400]`, and 80 labels; fills a reusable NCHW Float buffer from the BGRA `CVPixelBuffer`; uses the default CPU provider; returns normalized detections.

Run:

```bash
xcodebuild -workspace ios/App/App.xcworkspace -scheme App -configuration Debug -sdk iphonesimulator build
```

Expected: `** BUILD SUCCEEDED **`.

- [ ] **Step 5: Commit**

```bash
git add ios
git commit -m "feat(ios): add YOLO postprocessing core"
```

### Task 6: Add iOS camera, model download, and native bridge

**Files:**
- Modify: `ios/App/App/Info.plist`
- Create: `ios/App/App/Detector/ModelStore.swift`
- Create: `ios/App/App/Detector/DetectorOverlayView.swift`
- Create: `ios/App/App/Detector/DetectorCameraView.swift`
- Create: `ios/App/App/Detector/NatureDetectorPlugin.swift`

**Interfaces:**
- Consumes: Task 2 plugin contract and Task 5 Swift YOLO core.
- Produces: iOS implementation of `NatureDetector` and native camera/BBox UI.

- [ ] **Step 1: Configure only the camera permission**

Set `NSCameraUsageDescription` to `用於即時辨識畫面中的物種` and do not add any location usage keys.

- [ ] **Step 2: Implement URLSession model storage**

`ModelStore` uses a `URLSessionDownloadDelegate` to emit received/expected progress, requires HTTP 200 and expected length `10_788_809`, and validates a temporary `YoloDetector`. If a final model exists use `FileManager.replaceItemAt`; otherwise use `FileManager.moveItem`. Failure removes only the temporary file and preserves the old final model.

- [ ] **Step 3: Implement AVFoundation preview and overlay**

Use one rear-camera `AVCaptureSession`, an `AVCaptureVideoPreviewLayer`, a BGRA `AVCaptureVideoDataOutput`, `alwaysDiscardsLateVideoFrames = true`, and a serial inference queue. Insert `DetectorOverlayView` above the preview layer. Stop the session on background and restart on foreground.

- [ ] **Step 4: Implement the Capacitor bridge**

`NatureDetectorPlugin` conforms to `CAPBridgedPlugin`, exposes exactly `start`, `downloadModel`, `setThreshold`, `openSettings`, inserts `DetectorCameraView` below `bridge.webView`, and sets the WebView to transparent. `start` requests `AVCaptureDevice` camera access only when status is `.notDetermined`.

- [ ] **Step 5: Verify on iOS**

Run the parser self-check and `xcodebuild` command from Task 5. Then install on a physical iOS 15+ device and verify the same acceptance flow as Android.

- [ ] **Step 6: Update history and commit**

```bash
git add ios history.md
git commit -m "feat(ios): add native live detection"
```

### Task 7: Generate app branding and add the Android one-command runner

**Files:**
- Modify: Android and iOS generated icon resources
- Modify: `src/App.vue`
- Create: `run.bat`
- Create: `README.md`
- Modify: `history.md`

**Interfaces:**
- Produces: final platform icons, exact full-screen brand overlay, and `run.bat`.

- [ ] **Step 1: Generate native icons from the approved source**

Create temporary aliases for the asset generator, generate, then remove only the aliases:

```powershell
Copy-Item assets\branding\app-icon-source.png assets\branding\icon-only.png
npx capacitor-assets generate --assetPath assets\branding
Remove-Item assets\branding\icon-only.png
```

Do not overwrite `splash-source.png`; the Web overlay imports it directly so the full portrait art remains unchanged.

- [ ] **Step 2: Verify the 2-second branded overlay**

Use `performance.now()` to keep the total overlay visible for at least 2000 ms, then call `NatureDetector.start`. Add an App test with fake timers:

```ts
vi.useFakeTimers()
const wrapper = mount(App)
expect(wrapper.get('[data-test="splash"]').exists()).toBe(true)
await vi.advanceTimersByTimeAsync(2000)
expect(wrapper.find('[data-test="splash"]').exists()).toBe(false)
expect(start).toHaveBeenCalledOnce()
```

Run: `npm test -- src/App.test.ts`

Expected: PASS.

- [ ] **Step 3: Add `run.bat`**

Use this exact control flow:

```bat
@echo off
setlocal
cd /d "%~dp0"

where adb >nul 2>nul || (echo [ERROR] adb not found. Install Android SDK Platform Tools.& exit /b 1)
if not exist node_modules call npm install || exit /b 1
call npm run build || exit /b 1
call npx cap sync android || exit /b 1

set "DEVICE="
for /f "skip=1 tokens=1,2" %%A in ('adb devices') do if "%%B"=="device" set "DEVICE=%%A"
if not defined DEVICE (echo [ERROR] No authorized Android device found.& exit /b 1)

pushd android
call gradlew.bat installDebug || (popd & exit /b 1)
popd
adb -s %DEVICE% shell monkey -p tw.gis.natureapp -c android.intent.category.LAUNCHER 1 >nul || exit /b 1
echo [OK] 物種辨識 is running on %DEVICE%.
```

- [ ] **Step 4: Document the two platform workflows**

`README.md` lists Node, Android SDK/adb, USB debugging, `run.bat`, and the macOS-only Xcode/CocoaPods steps. State explicitly that GPS/Easymap and photo/EXIF are excluded from Phase A.

- [ ] **Step 5: Verify and commit**

Run `npm test`, `npm run build`, Android unit tests, `run.bat` with a connected phone, and on macOS the Swift self-check plus `xcodebuild`.

```powershell
git add assets android ios src run.bat README.md history.md
git commit -m "feat: finish Phase A mobile experience"
```

### Task 8: Run the final physical-device acceptance pass

**Files:**
- Modify only when a verified acceptance failure requires a fix.
- Modify: `history.md` with device/OS results and any measured inference time.

**Interfaces:**
- Produces: evidence that the approved Phase A behavior works on one Android and one iOS physical device.

- [ ] **Step 1: Android clean-state pass**

Uninstall `tw.gis.natureapp`, run `run.bat`, accept the camera permission, confirm 2-second splash, camera preview, centered download button, percentage progress, automatic model activation, red boxes, Chinese labels, slider persistence, offline restart, and background/resume.

- [ ] **Step 2: Android failure pass**

Repeat with camera permission denied and with network disabled before download. Confirm `前往設定`, `重新下載`, no crash, and no corrupt final model.

- [ ] **Step 3: iOS clean and failure passes**

Run the same clean/failure checks on an iOS 15+ physical device using Xcode. Confirm the app asks only for camera permission.

- [ ] **Step 4: Confirm performance behavior**

Confirm the preview remains responsive while inference runs and memory does not grow continuously during a 5-minute session. Record device model, OS version, and median visible inference time in `history.md`; do not add an accelerator or tracking layer unless this pass proves it necessary.

- [ ] **Step 5: Run all automated checks**

```powershell
npm test
npm run build
android\gradlew.bat -p android testDebugUnitTest assembleDebug
```

On macOS:

```bash
/tmp/nature-yolo-check
xcodebuild -workspace ios/App/App.xcworkspace -scheme App -configuration Debug -sdk iphonesimulator build
```

Expected: every command succeeds.

- [ ] **Step 6: Commit the acceptance record**

```powershell
git add history.md
git commit -m "test: record Phase A device acceptance"
```
