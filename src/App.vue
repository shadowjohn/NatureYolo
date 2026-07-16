<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { Preferences } from '@capacitor/preferences'
import splashImage from '../assets/branding/splash-source.png'
import { COCO80_ZH_TW } from './coco80.zh-TW'
import { NatureDetector, type DetectorState, type ProgressEvent, type StateEvent } from './detector'

const showSplash = ref(true)
const state = ref<DetectorState>('camera-ready')
const message = ref('')
const percent = ref(0)
const threshold = ref(0.25)

let splashTimer: number | undefined
let unmounted = false
type ListenerHandle = Awaited<ReturnType<typeof NatureDetector.addListener>>
const listenerHandles: ListenerHandle[] = []

function normalizeThreshold(value: unknown) {
  const number = Number(value ?? 0.25)
  return Number.isFinite(number) ? Math.min(0.9, Math.max(0.05, number)) : 0.25
}

async function keepListener(promise: Promise<ListenerHandle>) {
  const handle = await promise
  if (unmounted) void handle.remove()
  else listenerHandles.push(handle)
}

async function finishSplash() {
  showSplash.value = false
  try {
    const saved = await Preferences.get({ key: 'confidenceThreshold' })
    if (unmounted) return
    const savedThreshold = normalizeThreshold(saved.value)
    threshold.value = savedThreshold
    const result = await NatureDetector.start({
      modelUrl: 'https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11',
      modelFilename: 'project_11_onnx.onnx',
      labels: [...COCO80_ZH_TW],
      threshold: savedThreshold,
    })
    if (unmounted) return
    if (result.modelReady && (state.value === 'camera-ready' || state.value === 'model-missing')) {
      state.value = 'model-ready'
    } else if (state.value === 'camera-ready') state.value = 'model-missing'
  } catch (error) {
    if (unmounted) return
    state.value = 'error'
    message.value = error instanceof Error ? error.message : String(error)
  }
}

async function downloadModel() {
  try {
    await NatureDetector.downloadModel()
  } catch (error) {
    state.value = 'error'
    message.value = error instanceof Error ? error.message : String(error)
  }
}

async function changeThreshold(event: Event) {
  const input = event.currentTarget as HTMLInputElement
  const value = normalizeThreshold(input.value)
  threshold.value = value
  await NatureDetector.setThreshold({ value })
  await Preferences.set({ key: 'confidenceThreshold', value: String(value) })
}

onMounted(() => {
  const splashStartedAt = performance.now()
  void keepListener(NatureDetector.addListener('state', (event: StateEvent) => {
    state.value = event.state
    message.value = event.message ?? ''
  }))
  void keepListener(NatureDetector.addListener('downloadProgress', (event: ProgressEvent) => {
    percent.value = Math.round(event.percent)
  }))
  const remaining = Math.max(0, 2000 - (performance.now() - splashStartedAt))
  splashTimer = window.setTimeout(() => void finishSplash(), remaining)
})

onBeforeUnmount(() => {
  unmounted = true
  window.clearTimeout(splashTimer)
  for (const handle of listenerHandles) void handle.remove()
  listenerHandles.length = 0
})
</script>

<template>
  <main aria-label="物種辨識">
    <section v-if="showSplash" class="splash" data-test="splash" aria-label="物種辨識啟動畫面">
      <img :src="splashImage" alt="物種辨識" />
    </section>

    <section v-else class="overlay" aria-live="polite">
      <div v-if="state === 'model-missing' || state === 'error'" class="center-control">
        <button type="button" data-test="download" @click="downloadModel">
          {{ state === 'error' ? '重試下載' : '下載辨識模型' }}
        </button>
        <p v-if="message">{{ message }}</p>
      </div>

      <p v-if="state === 'downloading'" class="download-progress" role="status">
        下載中 {{ percent }}%
      </p>

      <button
        v-if="state === 'permission-denied'"
        type="button"
        class="settings"
        data-test="settings"
        @click="NatureDetector.openSettings()"
      >
        前往設定
      </button>

      <label class="threshold-control">
        信心度 {{ threshold.toFixed(2) }}
        <input
          v-model="threshold"
          data-test="threshold"
          aria-label="辨識信心度"
          type="range"
          min="0.05"
          max="0.90"
          step="0.05"
          @input="changeThreshold"
        />
      </label>
    </section>
  </main>
</template>
