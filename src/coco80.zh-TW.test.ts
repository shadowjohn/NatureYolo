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
