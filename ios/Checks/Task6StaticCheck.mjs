import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'

const require = createRequire(import.meta.url)
const plistParser = require('plist')
const xcode = require('xcode')

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')
const plugin = read('../App/App/Detector/NatureDetectorPlugin.swift')
const camera = read('../App/App/Detector/DetectorCameraView.swift')
const store = read('../App/App/Detector/ModelStore.swift')
const project = read('../App/App.xcodeproj/project.pbxproj')
const plist = read('../App/App/Info.plist')
const storyboard = read('../App/App/Base.lproj/Main.storyboard')
const debugConfig = read('../debug.xcconfig')
const generationCheck = read('./Task6GenerationCheck.swift')
const ownershipCheck = read('./Task6OwnershipCheck.swift')
const detection = read('../App/App/Detector/Detection.swift')
const detector = read('../App/App/Detector/YoloDetector.swift')
const overlay = read('../App/App/Detector/DetectorOverlayView.swift')
const postprocessorCheck = read('./YoloPostprocessorCheck.swift')
const capacitorViewController = read('../../node_modules/@capacitor/ios/Capacitor/Capacitor/CAPBridgeViewController.swift')
const capacitorBridgeProtocol = read('../../node_modules/@capacitor/ios/Capacitor/Capacitor/CAPBridgeProtocol.swift')

assert.deepEqual(
  [...plugin.matchAll(/CAPPluginMethod\(name: "([^"]+)"/g)].map(match => match[1]),
  ['start', 'downloadModel', 'setThreshold', 'openSettings'],
)
assert.match(plugin, /registerPluginInstance\(NatureDetectorPlugin\(\)\)/)
assert.match(plugin, /case \.notDetermined:/)
assert.match(plugin, /modelURLString\s*==\s*phaseAModelURL/)
assert.match(plugin, /let phaseAModelURL = "https:\/\/3wa\.tw\/myyolo\/\?mode=downloadONNX&project_id=11"/)
assert.match(plugin, /deliverLoadResult/)
assert.match(plugin, /deliverThresholdResult/)
assert.match(generationCheck, /precondition\(!state\.isCurrent\(first\.generation\)\)/)
assert.match(generationCheck, /state\.deliverIfCurrent\(second\.generation\)/)
assert.match(ownershipCheck, /commitIfActive/)
assert.match(ownershipCheck, /callbacks\s*==\s*2/)
assert.match(camera, /AVCaptureDevice\.default\([^)]*\.back/)
assert.match(camera, /kCVPixelFormatType_32BGRA/)
assert.match(camera, /alwaysDiscardsLateVideoFrames\s*=\s*true/)
assert.match(detector, /LetterboxGeometry\(sourceWidth:/)
assert.match(detector, /padValue/)
assert.match(overlay, /formatDetectionLabel\(\s*name:/)
assert.match(detection, /return "\\\(name\) \\\(Int\(\(confidence \* 100\)\.rounded\(\)\)\)%"/)
assert.match(postprocessorCheck, /"鳥 78%"/)
assert.match(store, /URLSessionDownloadDelegate/)
assert.match(store, /10_788_809/)
assert.match(store, /replaceItemAt/)
assert.match(store, /moveItem/)
assert.ok(store.indexOf('download = Download(') < store.indexOf('removeItem(at: partURL)'), 'download ownership must precede .part cleanup')
assert.match(store, /func cancel\(\)/)
assert.match(store, /final class TaskOwnership/)
assert.match(store, /func commitIfActive/)
assert.ok(store.indexOf('let validator = try YoloDetector') < store.indexOf('guard let committed = try ownership.commitIfActive'), 'YOLO validation must finish before filesystem ownership commit')
assert.match(store, /let session: URLSession/)
assert.match(store, /finishTasksAndInvalidate\(\)/)
assert.match(plist, /NSCameraUsageDescription/)
assert.doesNotMatch(plist, /NSLocation/)
assert.match(storyboard, /customClass="NatureBridgeViewController"/)
assert.equal(plistParser.parse(plist).NSCameraUsageDescription, '用於即時辨識畫面中的物種')
assert.doesNotThrow(() => xcode.project(fileURLToPath(new URL('../App/App.xcodeproj/project.pbxproj', import.meta.url))).parseSync())
assert.match(capacitorViewController, /open func capacitorDidLoad\(\)/)
assert.match(capacitorBridgeProtocol, /func registerPluginInstance\(_ pluginInstance: CAPPlugin\)/)
assert.match(debugConfig, /^#include\? "App\/Pods\/Target Support Files\/Pods-App\/Pods-App\.debug\.xcconfig"$/m)

for (const source of ['ModelStore.swift', 'DetectorOverlayView.swift', 'DetectorCameraView.swift', 'NatureDetectorPlugin.swift']) {
  assert.equal((project.match(new RegExp(`${source} in Sources`, 'g')) ?? []).length, 2, `${source} must have one build file and one Compile Sources entry`)
  assert.equal((project.match(new RegExp(`/\\* ${source} \\*/`, 'g')) ?? []).length, 3, `${source} must have one file reference plus two source comments`)
}

console.log('Task 6 iOS static contract check passed')
