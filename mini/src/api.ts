import Taro from '@tarojs/taro'
import { useCallback, useRef, useState } from 'react'
import type { BuyLine, Store } from './types'
declare const API_BASE: string
export const base = (
  (process.env.TARO_ENV === 'h5' && Taro.getStorageSync<string>('qiao.service')) ||
  API_BASE
).replace(/\/$/, '')
export function configureService(value: string) {
  const address = value.trim().replace(/\/$/, '')
  if (!/^https:\/\/[\w.-]+(?::\d+)?$/.test(address) && address !== 'http://127.0.0.1:18326') {
    tip('请填写商城的 HTTPS 地址')
    return
  }
  if (address === base) return
  for (const name of ['session', 'cart', 'checkout', 'address', 'selected-address', 'lastMember'])
    Taro.removeStorageSync('qiao.' + name)
  Taro.setStorageSync('qiao.service', address)
  if (process.env.TARO_ENV === 'h5') window.location.reload()
}
export const media = (path: string) => (path ? base + path : '')
export function tip(e: unknown) {
  Taro.showToast({ title: e instanceof Error ? e.message : String(e), icon: 'none', duration: 2400 })
}
export interface Session {
  token: string
  user: { id: string; name: string }
}
let inFlight: Promise<Session> | undefined
let settings: Promise<{ local: boolean; payment: string }> | undefined
export function info() {
  return (settings ??= request<{ local: boolean; payment: string }>('/info').catch((e) => {
    settings = undefined
    throw e
  }))
}
export async function request<T>(
  path: string,
  method: 'GET' | 'POST' = 'GET',
  data?: object,
  token?: string,
): Promise<T> {
  const res = await Taro.request<T & { message?: string }>({
    url: base + '/api' + path,
    method,
    data,
    timeout: 12000,
    header: token ? { Authorization: 'Bearer ' + token } : {},
  })
  if (res.statusCode === 401 && token && Taro.getStorageSync<Session>('qiao.session')?.token === token)
    Taro.removeStorageSync('qiao.session')
  if (res.statusCode < 200 || res.statusCode >= 300) throw new Error(res.data?.message || '服务暂时不可用')
  return res.data
}
export async function login(): Promise<Session> {
  const session = Taro.getStorageSync<Session>('qiao.session')
  if (session?.token) return session
  if (process.env.TARO_ENV === 'h5' || Taro.getStorageSync('qiao.signed-out'))
    throw new Error('请登录会员账号')
  if (!inFlight)
    inFlight = (async () => {
      const cfg = await info()
      const url = cfg.local ? '/auth/local-member' : '/auth/wechat'
      const body = cfg.local ? {} : { code: (await Taro.login()).code }
      const s = await request<Session>(url, 'POST', body)
      rememberSession(s)
      return s
    })().finally(() => {
      inFlight = undefined
    })
  return inFlight
}
export function rememberSession(s: Session) {
  const previous = Taro.getStorageSync('qiao.lastMember')
  if (previous && previous !== s.user.id) {
    for (const k of ['cart', 'checkout', 'address', 'selected-address']) Taro.removeStorageSync('qiao.' + k)
  }
  Taro.setStorageSync('qiao.lastMember', s.user.id)
  Taro.setStorageSync('qiao.session', s)
  Taro.removeStorageSync('qiao.signed-out')
}
export function clearSession() {
  for (const k of ['session', 'cart', 'checkout', 'address', 'selected-address'])
    Taro.removeStorageSync('qiao.' + k)
  Taro.setStorageSync('qiao.signed-out', true)
}
export async function member<T>(path: string, method: 'GET' | 'POST' = 'GET', body?: object) {
  return request<T>(path, method, body, (await login()).token)
}
export function usePageData<T>(fetcher: () => Promise<T>) {
  const ref = useRef(fetcher)
  ref.current = fetcher
  const next = useRef(0)
  const [data, set] = useState<T>()
  const [error, setError] = useState('')
  const refresh = useCallback(async () => {
    const id = ++next.current
    setError('')
    try {
      const result = await ref.current()
      if (id === next.current) set(result)
    } catch (e) {
      if (id === next.current) setError(e instanceof Error ? e.message : '无法连接商城，请检查网络')
    }
  }, [])
  Taro.useDidShow(() => {
    void refresh()
  })
  return { data, error, refresh }
}
export function useAction() {
  const running = useRef(false)
  const [busy, set] = useState(false)
  return {
    busy,
    run: async (fn: () => Promise<void>) => {
      if (running.current) return
      running.current = true
      set(true)
      try {
        await fn()
      } catch (e) {
        tip(e)
      } finally {
        running.current = false
        set(false)
      }
    },
  }
}
export const go = (page: string, params: Record<string, string> = {}) =>
  Taro.navigateTo({
    url:
      '/pages/' +
      page +
      '/index?' +
      Object.entries(params)
        .map(([k, v]) => k + '=' + encodeURIComponent(v))
        .join('&'),
  })
export const tab = (page: string) => Taro.switchTab({ url: '/pages/' + page + '/index' })
export const cart = (): BuyLine[] => Taro.getStorageSync<BuyLine[]>('qiao.cart') || []
export function saveCart(lines: BuyLine[]) {
  Taro.setStorageSync('qiao.cart', lines)
}
export function checkout(lines: BuyLine[], fromCart = false, storeId = '') {
  Taro.setStorageSync('qiao.checkout', {
    lines,
    fromCart,
    storeId,
    requestKey: Date.now().toString(36) + Math.random().toString(36).slice(2),
  })
  return go('checkout')
}
export async function mapStore(store: Pick<Store, 'name' | 'address' | 'latitude' | 'longitude'>) {
  let title = '未找到可用的导航软件'
  try {
    if (process.env.TARO_ENV === 'weapp') {
      const context = Taro.createMapContext('qiaoExternalNavigation')
      if (typeof context?.openMapApp === 'function') {
        await new Promise<void>((resolve, reject) => {
          const result = context.openMapApp({
            longitude: store.longitude,
            latitude: store.latitude,
            destination: store.name,
            success: () => resolve(),
            fail: reject,
          })
          result?.catch?.(reject)
        })
        return
      }
      title = '此微信版本暂不能唤起导航'
    } else if (process.env.TARO_ENV === 'h5') {
      const native = await import('./native.h5')
      if (native.isAndroidApp()) {
        const status = await native.openMap(store)
        if (status === 'opened' || status === 'cancelled') return
        if (status === 'unavailable') title = '暂时无法打开导航软件'
      }
    }
  } catch (error) {
    const failure = error as { errMsg?: string; message?: string } | null
    if (/cancel|取消/i.test(failure?.errMsg || failure?.message || '')) return
    title = '暂时无法打开导航软件'
  }
  const answer = await Taro.showModal({
    title,
    content: store.name + '\n' + store.address,
    confirmText: '复制地址',
    cancelText: '取消',
  })
  if (answer.confirm) await Taro.setClipboardData({ data: store.address })
}
