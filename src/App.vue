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
let stateHandle: Awaited<ReturnType<typeof NatureDetector.addListener>> | undefined
let progressHandle: Awaited<ReturnType<typeof NatureDetector.addListener>> | undefined

async function attachListeners() {
  stateHandle = await NatureDetector.addListener('state', (event: StateEvent) => {
    state.value = event.state
    message.value = event.message ?? ''
  })
  progressHandle = await NatureDetector.addListener('downloadProgress', (event: ProgressEvent) => {
    percent.value = Math.round(event.percent)
  })
}

async function finishSplash() {
  showSplash.value = false
  try {
    const saved = await Preferences.get({ key: 'confidenceThreshold' })
    threshold.value = Number(saved.value ?? '0.25')
    await NatureDetector.start({
      modelUrl: 'https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11',
      modelFilename: 'project_11_onnx.onnx',
      labels: [...COCO80_ZH_TW],
      threshold: Number(saved.value ?? '0.25'),
    })
  } catch (error) {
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
  const value = Math.min(0.9, Math.max(0.05, Number(input.value)))
  threshold.value = value
  await NatureDetector.setThreshold({ value })
  await Preferences.set({ key: 'confidenceThreshold', value: String(value) })
}

onMounted(() => {
  void attachListeners()
  splashTimer = window.setTimeout(() => void finishSplash(), 2000)
})

onBeforeUnmount(() => {
  window.clearTimeout(splashTimer)
  void stateHandle?.remove()
  void progressHandle?.remove()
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
