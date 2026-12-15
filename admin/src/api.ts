import { useEffect, useState } from 'react'
export * from '../../mini/src/types'
export interface Identity {
  id: string
  name: string
  role: 'ADMIN' | 'CLERK' | 'MERCHANT' | 'FINANCE' | 'PARTNER'
  storeId: string | null
}
export interface AdminSession {
  token: string
  user: Identity
}
const key = 'qiao.admin'
export function session(): AdminSession | null {
  const raw = sessionStorage.getItem(key)
  return raw ? JSON.parse(raw) : null
}
export function keep(s: AdminSession | null) {
  if (s) sessionStorage.setItem(key, JSON.stringify(s))
  else sessionStorage.removeItem(key)
}
export async function api<T>(path: string, body?: unknown, signal?: AbortSignal): Promise<T> {
  const file = body instanceof FormData
  const headers: Record<string, string> = {}
  const s = session()
  if (s) headers.Authorization = 'Bearer ' + s.token
  if (body !== undefined && !file) headers['Content-Type'] = 'application/json'
  const r = await fetch('/api' + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers,
    body: file ? body : body === undefined ? undefined : JSON.stringify(body),
    signal,
  })
  if (!r.ok) {
    if (r.status === 401 && s) {
      keep(null)
      window.dispatchEvent(new Event('qiao.logout'))
    }
    const result = await r.json().catch(() => ({}))
    throw new Error(result.message || '请求失败，请稍后重试')
  }
  const text = await r.text()
  return text ? JSON.parse(text) : undefined
}
export function useData<T>(path: string, revision = 0) {
  const [data, setData] = useState<T>(),
    [error, setError] = useState('')
  useEffect(() => {
    const ctl = new AbortController()
    setData(undefined)
    setError('')
    api<T>(path, undefined, ctl.signal)
      .then((result) => {
        if (!ctl.signal.aborted) setData(result)
      })
      .catch((e) => {
        if (!ctl.signal.aborted) setError(e.message)
      })
    return () => ctl.abort()
  }, [path, revision])
  return { data, error }
}
export type Editor = {
  page: 'product' | 'store' | 'order' | 'wallet' | 'clerk'
  id?: string
  code?: string
  kind?: 'SALE' | 'GIFT'
}
export const statusKeys = [
  'WAIT_PAY',
  'PAID',
  'SHIPPED',
  'WAIT_VERIFY',
  'DONE',
  'CANCELED',
  'REFUND_REQUESTED',
  'REFUNDING',
  'REFUNDED',
]
