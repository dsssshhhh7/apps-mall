import { useEffect, useRef, useState } from 'react'
import {
  ArrowDownToLine,
  ArrowRight,
  Check,
  CheckCircle2,
  FileSpreadsheet,
  ImagePlus,
  LoaderCircle,
  UploadCloud,
  X,
} from 'lucide-react'
import { api, session, type Kind } from './api'
import { Message } from './ui'

interface Line {
  row: number
  name: string
  spec: string
  sku: string
  photo: string
  status: 'READY' | 'SKIP' | 'ERROR'
  message: string
  item: { stock: number; priceFen: number; points: number } | null
}
interface Result {
  rows: Line[]
  ready: number
  skipped: number
  errors: number
  inserted: number
}
export function ImportProducts({ kind, close, done }: { kind: Kind; close: () => void; done: () => void }) {
  const [file, setFile] = useState<File | null>(null),
    [photos, setPhotos] = useState<File[]>([])
  const [preview, setPreview] = useState<Result | null>(null),
    [finished, setFinished] = useState<Result | null>(null)
  const [error, setError] = useState(''),
    [busy, setBusy] = useState(''),
    [skip, setSkip] = useState(false),
    [page, setPage] = useState(0),
    [errorsOnly, setErrorsOnly] = useState(false)
  const serial = useRef(0),
    uploads = useRef(new Map<File, string>()),
    choose = useRef<HTMLInputElement>(null),
    pictures = useRef<HTMLInputElement>(null)
  useEffect(() => {
    const seq = ++serial.current
    setFinished(null)
    setPreview(null)
    setSkip(false)
    setError('')
    setPage(0)
    setErrorsOnly(false)
    if (!file) {
      setBusy('')
      return
    }
    const names = new Set(photos.map((f) => f.name))
    if (names.size !== photos.length) {
      setBusy('')
      setError('已选择的图片有重名，请用不同文件名后再选择')
      return
    }
    const fd = new FormData()
    fd.append('file', file)
    fd.append('kind', kind)
    fd.append('images', JSON.stringify(Object.fromEntries(photos.map((f) => [f.name, '']))))
    const ctl = new AbortController()
    setBusy('正在校验商品')
    api<Result>('/admin/import/preview', fd, ctl.signal)
      .then((r) => {
        if (seq === serial.current) setPreview(r)
      })
      .catch((e) => {
        if (!ctl.signal.aborted) setError(e.message)
      })
      .finally(() => {
        if (seq === serial.current && !ctl.signal.aborted) setBusy('')
      })
    return () => ctl.abort()
  }, [file, photos, kind])
  async function template() {
    try {
      const r = await fetch('/api/admin/import/template?kind=' + kind, {
        headers: { Authorization: 'Bearer ' + session()?.token },
      })
      if (!r.ok) throw Error('模板下载失败，请重新登录后重试')
      const url = URL.createObjectURL(await r.blob()),
        link = document.createElement('a')
      link.href = url
      link.download = (kind === 'SALE' ? '自营商品' : '积分兑换') + '导入模板.xlsx'
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 30000)
    } catch (e) {
      setError((e as Error).message)
    }
  }
  async function commit() {
    if (!file || !preview || busy) return
    setError('')
    setBusy('正在导入商品')
    try {
      const expected = new Set(preview.rows.filter((r) => r.status === 'READY').map((r) => r.photo))
      const files = photos.filter((f) => expected.has(f.name))
      const map: Record<string, string> = {}
      let next = 0,
        uploaded = 0
      const worker = async () => {
        while (next < files.length) {
          const f = files[next++]
          let path = uploads.current.get(f)
          if (!path) {
            const form = new FormData()
            form.set('file', f)
            path = (await api<{ path: string }>('/admin/media', form)).path
            uploads.current.set(f, path)
          }
          map[f.name] = path
          setBusy('上传商品图 ' + ++uploaded + ' / ' + files.length)
        }
      }
      const results = await Promise.allSettled(Array.from({ length: Math.min(4, files.length) }, worker))
      for (const r of results) if (r.status === 'rejected') throw r.reason
      const fd = new FormData()
      fd.set('file', file)
      fd.set('kind', kind)
      fd.set('images', JSON.stringify(map))
      fd.set('skipInvalid', String(skip))
      setBusy('正在保存商品')
      setFinished(await api<Result>('/admin/import/commit', fd))
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy('')
    }
  }
  const visible = (preview?.rows || []).filter((r) => !errorsOnly || r.status === 'ERROR')
  const isWriting = busy !== '' && busy !== '正在校验商品'
  return (
    <div className="importOverlay" role="dialog" aria-modal="true" aria-label="一键导入">
      <section className="importBox">
        <header>
          <div className="importHeading">
            <span className="iconTile">
              <FileSpreadsheet size={22} />
            </span>
            <div>
              <h2>一键导入{kind === 'SALE' ? '自营商品' : '兑换项目'}</h2>
              <small>从 Excel 或 CSV 批量添加商品</small>
            </div>
          </div>
          <button
            aria-label="关闭导入"
            className="iconButton"
            disabled={isWriting}
            onClick={finished ? done : close}
          >
            <X size={19} />
          </button>
        </header>
        {finished ? (
          <div className="importSuccess">
            <CheckCircle2 size={46} />
            <h2>已新增 {finished.inserted} 个商品</h2>
            <p>
              跳过重复 {finished.skipped} 行，未导入错误 {finished.errors} 行。
            </p>
            <button className="primary" onClick={done}>
              回到商品列表
            </button>
          </div>
        ) : (
          <>
            <div className="importBody">
              <div className="importIntro">
                <span>使用模板填写商品名称、价格和库存。</span>
                <button className="subtleButton" onClick={template}>
                  <ArrowDownToLine size={16} />
                  下载 Excel 模板
                </button>
              </div>
              <input
                type="file"
                ref={choose}
                hidden
                accept=".xlsx,.xls,.csv"
                onChange={(e) => {
                  setFile(e.target.files?.[0] || null)
                  e.target.value = ''
                }}
              />
              <button
                className="dropzone"
                disabled={isWriting}
                onClick={() => choose.current?.click()}
                onDragOver={(e) => e.preventDefault()}
                onDrop={(e) => {
                  e.preventDefault()
                  if (!isWriting) setFile(e.dataTransfer.files[0] || null)
                }}
              >
                {file ? <FileSpreadsheet size={28} /> : <UploadCloud size={28} />}
                <b>{file ? file.name : '选择商品表格或拖到这里'}</b>
                <small>{file ? '点击更换文件' : '支持 .xlsx、.xls、.csv'}</small>
              </button>
              <input
                type="file"
                ref={pictures}
                hidden
                multiple
                accept="image/jpeg,image/png,image/webp"
                onChange={(e) => {
                  setPhotos(Array.from(e.target.files || []))
                  e.target.value = ''
                }}
              />
              <div className="importIntro">
                <small>表中填图片文件名，可一次选中全部配图。</small>
                <button disabled={isWriting} onClick={() => pictures.current?.click()}>
                  <ImagePlus size={16} />
                  {photos.length ? '已选 ' + photos.length + ' 张' : '批量选图'}
                </button>
              </div>
              <Message error={error} />
              {preview && (
                <>
                  <div className="previewHead">
                    <b>导入预览</b>
                    <span>
                      {preview.ready} 行可导入　{preview.skipped} 行重复　{preview.errors} 行有误
                    </span>
                  </div>
                  {preview.errors > 0 && (
                    <label className="check">
                      <input
                        type="checkbox"
                        checked={errorsOnly}
                        onChange={(e) => {
                          setErrorsOnly(e.target.checked)
                          setPage(0)
                        }}
                      />
                      只看错误行
                    </label>
                  )}
                  <div className="previewGrid">
                    <table>
                      <thead>
                        <tr>
                          {['行号', '商品 / 规格', '库存', '校验结果'].map((s) => (
                            <th key={s}>{s}</th>
                          ))}
                        </tr>
                      </thead>
                      <tbody>
                        {visible.slice(page * 20, page * 20 + 20).map((r) => (
                          <tr key={r.row}>
                            <td>{r.row}</td>
                            <td>
                              <b>{r.name || '—'}</b>
                              <small>{r.spec}</small>
                            </td>
                            <td>{r.item?.stock ?? '—'}</td>
                            <td className={'result' + r.status}>
                              {r.status === 'READY' && <Check size={13} />} {r.message}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  {visible.length > 20 && (
                    <div className="pagination">
                      <button disabled={!page} onClick={() => setPage(page - 1)}>
                        上一页
                      </button>
                      <small>
                        {page + 1} / {Math.ceil(visible.length / 20)}
                      </small>
                      <button disabled={(page + 1) * 20 >= visible.length} onClick={() => setPage(page + 1)}>
                        下一页
                      </button>
                    </div>
                  )}
                  {preview.errors > 0 && (
                    <label className="check">
                      <input type="checkbox" checked={skip} onChange={(e) => setSkip(e.target.checked)} />
                      只导入校验通过的行
                    </label>
                  )}
                </>
              )}
            </div>
            <footer>
              <small>{busy || '重复货号或同名同规格会自动跳过。'}</small>
              <button
                className="primary"
                disabled={!preview?.ready || !!busy || (!!preview?.errors && !skip)}
                onClick={commit}
              >
                {busy ? <LoaderCircle size={16} /> : <ArrowRight size={16} />}确认导入
                {preview?.ready ? ' ' + preview.ready + ' 个' : ''}
              </button>
            </footer>
          </>
        )}
      </section>
    </div>
  )
}
