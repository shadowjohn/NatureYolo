import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App.vue'
import { COCO80_ZH_TW } from './coco80.zh-TW'

const mocks = vi.hoisted(() => ({
  stateListener: (_event: { state: string; message?: string }) => {},
  progressListener: (_event: { received: number; total: number; percent: number }) => {},
  stateRemove: vi.fn(async () => {}),
  progressRemove: vi.fn(async () => {}),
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
      if (event === 'state') {
        mocks.stateListener = listener
        return { remove: mocks.stateRemove }
      }

      mocks.progressListener = listener
      return { remove: mocks.progressRemove }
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

describe('App', () => {
  it('waits two seconds before starting the fixed model with the saved threshold', async () => {
    mocks.preferencesGet.mockResolvedValueOnce({ value: '0.40' })
    const wrapper = mount(App)

    expect(wrapper.get('[data-test="splash"]').isVisible()).toBe(true)
    await vi.advanceTimersByTimeAsync(1999)
    expect(mocks.start).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(1)
    await flushPromises()
    expect(wrapper.find('[data-test="splash"]').exists()).toBe(false)
    expect(mocks.start).toHaveBeenCalledWith({
      modelUrl: 'https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11',
      modelFilename: 'project_11_onnx.onnx',
      labels: [...COCO80_ZH_TW],
      threshold: 0.4,
    })
    wrapper.unmount()
  })

  it('shows a retry when detector startup fails', async () => {
    mocks.start.mockRejectedValueOnce(new Error('模型啟動失敗'))
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    await flushPromises()

    expect(wrapper.get('button[data-test="download"]').text()).toBe('重試下載')
    expect(wrapper.text()).toContain('模型啟動失敗')
    wrapper.unmount()
  })

  it('downloads when the model is missing', async () => {
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    mocks.stateListener({ state: 'model-missing' })
    await flushPromises()
    await wrapper.get('button[data-test="download"]').trigger('click')
    expect(mocks.downloadModel).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('offers a retry with the native error message', async () => {
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    mocks.stateListener({ state: 'error', message: '模型格式不相容' })
    await flushPromises()

    const retry = wrapper.get('button[data-test="download"]')
    expect(retry.text()).toBe('重試下載')
    expect(wrapper.text()).toContain('模型格式不相容')
    await retry.trigger('click')
    expect(mocks.downloadModel).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('offers a retry when downloading rejects', async () => {
    mocks.downloadModel.mockRejectedValueOnce(new Error('下載失敗'))
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    mocks.stateListener({ state: 'model-missing' })
    await flushPromises()

    await wrapper.get('button[data-test="download"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('button[data-test="download"]').text()).toBe('重試下載')
    expect(wrapper.text()).toContain('下載失敗')
    wrapper.unmount()
  })

  it('shows native download progress', async () => {
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    mocks.stateListener({ state: 'downloading' })
    mocks.progressListener({ received: 63, total: 100, percent: 63 })
    await flushPromises()

    expect(wrapper.get('[role="status"]').text()).toContain('下載中 63%')
    wrapper.unmount()
  })

  it('opens settings only when camera permission is denied', async () => {
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    expect(wrapper.find('[data-test="settings"]').exists()).toBe(false)

    mocks.stateListener({ state: 'permission-denied' })
    await flushPromises()
    const settings = wrapper.get('button[data-test="settings"]')
    expect(settings.text()).toBe('前往設定')
    await settings.trigger('click')
    expect(mocks.openSettings).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('removes both native event listeners on unmount', async () => {
    const wrapper = mount(App)
    await flushPromises()
    wrapper.unmount()
    await flushPromises()
    await vi.advanceTimersByTimeAsync(2000)

    expect(mocks.stateRemove).toHaveBeenCalledOnce()
    expect(mocks.progressRemove).toHaveBeenCalledOnce()
    expect(mocks.start).not.toHaveBeenCalled()
  })

  it('clamps and persists threshold changes', async () => {
    const wrapper = mount(App)
    await vi.advanceTimersByTimeAsync(2000)
    const input = wrapper.get('input[data-test="threshold"]')
    expect(input.attributes()).toMatchObject({
      'aria-label': '辨識信心度',
      min: '0.05',
      max: '0.90',
      step: '0.05',
    })
    await input.setValue('0.05')
    expect(mocks.setThreshold).toHaveBeenCalledWith({ value: 0.05 })
    expect(mocks.preferencesSet).toHaveBeenCalledWith({ key: 'confidenceThreshold', value: '0.05' })
    wrapper.unmount()
  })
})
