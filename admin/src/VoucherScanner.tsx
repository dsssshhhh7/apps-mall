import { useEffect, useRef, useState } from 'react'
import type { Editor } from './api'
import { api } from './api'
import { Message } from './ui'
import { Camera, ImagePlus } from 'lucide-react'
export function VoucherScanner({ open }: { open: (e: Editor) => void }) {
  const [code, set] = useState(''),
    [camera, scan] = useState(false),
    [error, fail] = useState(''),
    [busy, wait] = useState(false)
  const view = useRef<HTMLVideoElement>(null),
    picture = useRef<HTMLInputElement>(null),
    pending = useRef(false)
  async function lookup(raw: string) {
    if (pending.current) return
    const value = raw.trim().toUpperCase()
    if (!/^[0-9A-F]{12}$/.test(value)) {
      fail('请使用会员订单中的 12 位核销凭证')
      return
    }
    pending.current = true
    wait(true)
    fail('')
    scan(false)
    try {
      const o = await api<{ id: string }>('/admin/verification/lookup', { code: value })
      open({ page: 'order', id: o.id, code: value })
      set('')
    } catch (e) {
      fail((e as Error).message)
    } finally {
      pending.current = false
      wait(false)
    }
  }
  useEffect(() => {
    if (!camera || !view.current) return
    const video = view.current,
      canvas = document.createElement('canvas'),
      ctx = canvas.getContext('2d', { willReadFrequently: true })
    let stream: MediaStream | undefined,
      timer: number | undefined,
      stopped = false
    async function run() {
      if (!navigator.mediaDevices?.getUserMedia || !ctx)
        throw Error('此浏览器暂不能使用摄像头，可以选择图片或输入凭证')
      const decoder = (await import('jsqr')).default
      stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: 'environment' } },
        audio: false,
      })
      if (stopped) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      video.srcObject = stream
      await video.play()
      const read = () => {
        if (stopped) return
        if (video.readyState >= 2 && video.videoWidth) {
          const w = Math.min(680, video.videoWidth)
          canvas.width = w
          canvas.height = Math.round((w * video.videoHeight) / video.videoWidth)
          ctx.drawImage(video, 0, 0, canvas.width, canvas.height)
          const px = ctx.getImageData(0, 0, canvas.width, canvas.height),
            r = decoder(px.data, px.width, px.height)
          if (r && /^[0-9A-F]{12}$/i.test(r.data)) {
            void lookup(r.data)
            return
          }
        }
        timer = window.setTimeout(read, 220)
      }
      read()
    }
    run().catch((e) => {
      if (!stopped) {
        fail(
          (e as Error).name === 'NotAllowedError'
            ? '摄像头权限未开启，可以选择图片或输入凭证'
            : (e as Error).message,
        )
        scan(false)
      }
    })
    return () => {
      stopped = true
      clearTimeout(timer)
      stream?.getTracks().forEach((t) => t.stop())
      video.srcObject = null
    }
  }, [camera])
  async function image(file: File) {
    fail('')
    const img = await createImageBitmap(file)
    try {
      const c = document.createElement('canvas')
      const factor = Math.min(1, 1400 / Math.max(img.width, img.height))
      c.width = Math.max(1, Math.round(img.width * factor))
      c.height = Math.max(1, Math.round(img.height * factor))
      const ctx = c.getContext('2d')!
      ctx.drawImage(img, 0, 0, c.width, c.height)
      const px = ctx.getImageData(0, 0, c.width, c.height)
      const decoded = (await import('jsqr')).default(px.data, px.width, px.height)
      if (!decoded) throw Error('未识别到二维码，请选择清晰的订单凭证')
      await lookup(decoded.data)
    } finally {
      img.close()
    }
  }
  return (
    <section className="surface spacing inset">
      <h2>查找核销凭证</h2>
      <form
        className="actions"
        onSubmit={(e) => {
          e.preventDefault()
          void lookup(code)
        }}
      >
        <input
          aria-label="会员核销凭证"
          value={code}
          maxLength={12}
          onChange={(e) => set(e.target.value)}
          placeholder="输入 12 位核销码"
        />
        <button className="primary" disabled={busy}>
          查找
        </button>
        <button
          type="button"
          disabled={busy}
          onClick={() => {
            fail('')
            scan(!camera)
          }}
        >
          <Camera size={16} />
          {camera ? '停止扫码' : '扫描凭证'}
        </button>
        <button type="button" disabled={busy} onClick={() => picture.current?.click()}>
          <ImagePlus size={16} />
          识别图片
        </button>
      </form>
      <input
        hidden
        ref={picture}
        type="file"
        accept="image/*"
        onChange={(e) => {
          const f = e.target.files?.[0]
          if (f) void image(f).catch((err) => fail(err.message))
          e.target.value = ''
        }}
      />
      {camera && <video className="scanPreview" ref={view} muted playsInline />}
      <Message error={error} />
    </section>
  )
}
