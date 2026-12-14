import { useState, type PropsWithChildren, type ReactNode } from 'react'
import { api } from './api'
export function Mark() {
  return (
    <svg width="32" height="32" viewBox="0 0 40 40" fill="none" aria-hidden="true">
      <circle cx="20" cy="20" r="15" stroke="currentColor" strokeWidth="3" />
      <circle cx="25" cy="13" r="3" fill="currentColor" />
      <path d="m6 26 10-11 7 8 4-5 8 11-3 3-5-8-4 6-7-9-7 9ZM25 30l7 7h5l-9-10Z" fill="currentColor" />
    </svg>
  )
}
export function Message({ error, loaded = true }: { error?: string; loaded?: boolean }) {
  return error ? (
    <p role="alert" className="error">
      {error}
    </p>
  ) : !loaded ? (
    <p className="hint">正在读取…</p>
  ) : null
}
export function Table({
  heads,
  rows,
}: {
  heads: string[]
  rows: { key: string; cells: ReactNode[]; onOpen?: () => void }[]
}) {
  return (
    <div className="scroll">
      <table>
        <thead>
          <tr>
            {heads.map((s) => (
              <th key={s}>{s}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr
              key={row.key}
              className={row.onOpen ? 'openRow' : undefined}
              tabIndex={row.onOpen ? 0 : undefined}
              onClick={
                row.onOpen
                  ? (e) => {
                      if (!(e.target as Element).closest('button,a,input,select')) row.onOpen?.()
                    }
                  : undefined
              }
              onKeyDown={
                row.onOpen
                  ? (e) => {
                      if (e.target === e.currentTarget && (e.key === 'Enter' || e.key === ' ')) {
                        e.preventDefault()
                        row.onOpen?.()
                      }
                    }
                  : undefined
              }
            >
              {row.cells.map((v, i) => (
                <td key={i} data-label={heads[i]}>
                  {v}
                </td>
              ))}
            </tr>
          ))}
          {!rows.length && (
            <tr>
              <td className="empty" colSpan={heads.length}>
                暂无符合条件的记录
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </div>
  )
}
export function Cell({ image, title, sub }: { image?: string; title: string; sub?: string }) {
  return (
    <div className="cell">
      {image && <img src={image} alt="" />}
      <div>
        <b>{title}</b>
        {sub && <small>{sub}</small>}
      </div>
    </div>
  )
}
export function Field({ label, children }: PropsWithChildren<{ label: string }>) {
  return (
    <label className="formField">
      <span>{label}</span>
      {children}
    </label>
  )
}
export function Upload({
  label,
  value,
  onChange,
  video = false,
}: {
  label: string
  value: string
  onChange: (v: string) => void
  video?: boolean
}) {
  const [busy, setBusy] = useState(false),
    [error, setError] = useState('')
  return (
    <Field label={label}>
      {value &&
        (video ? (
          <video className="preview" src={value} controls muted />
        ) : (
          <img className="preview" src={value} alt="当前素材" />
        ))}
      <input
        type="file"
        disabled={busy}
        accept={video ? 'video/mp4' : 'image/jpeg,image/png,image/webp'}
        onChange={async (e) => {
          const file = e.target.files?.[0]
          if (!file) return
          setBusy(true)
          setError('')
          const form = new FormData()
          form.set('file', file)
          try {
            onChange((await api<{ path: string }>('/admin/media', form)).path)
          } catch (e) {
            setError((e as Error).message)
          } finally {
            setBusy(false)
          }
        }}
      />
      {busy && <small>正在上传…</small>}
      <Message error={error} />
    </Field>
  )
}
export function useSave(done: () => void) {
  const [busy, setBusy] = useState(false),
    [error, setError] = useState('')
  return {
    busy,
    error,
    save: async (fn: () => Promise<unknown>) => {
      if (busy) return
      setBusy(true)
      setError('')
      try {
        await fn()
        done()
      } catch (e) {
        setError((e as Error).message)
      } finally {
        setBusy(false)
      }
    },
  }
}
