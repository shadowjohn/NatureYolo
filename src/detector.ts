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
