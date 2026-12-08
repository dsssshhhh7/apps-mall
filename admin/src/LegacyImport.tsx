import { useRef, useState } from 'react'
import { ArrowDownToLine, FileUp, X } from 'lucide-react'
import { api, dateTime, useData } from './api'
import { Message, Table } from './ui'
interface Code {
  number: string
  code: string
}
interface Import {
  rows: { row: number; number: string; name: string; points: number; status: string; message: string }[]
  ready: number
  skipped: number
  errors: number
  inserted: number
  codes: Code[]
}
type History = {
  legacyNo: string
  name: string
  openingPoints: number
  memberId: string | null
  phoneTail: string
  importedAt: number
}
function download(name: string, rows: string[][]) {
  const safe = (v: string) => '"' + (/^[=+@\-\t]/.test(v) ? "'" : '') + v.replace(/"/g, '""') + '"'
  const blob = new Blob(['\ufeff', rows.map((r) => r.map(safe).join(',')).join('\r\n')], {
    type: 'text/csv;charset=utf-8',
  })
  const u = URL.createObjectURL(blob),
    a = document.createElement('a')
  a.href = u
  a.download = name
  a.click()
  setTimeout(() => URL.revokeObjectURL(u), 30000)
}
export function LegacyImport({ close, changed }: { close: () => void; changed: () => void }) {
  const [file, setFile] = useState<File | null>(null),
    [result, show] = useState<Import | null>(null),
    [codes, setCodes] = useState<Code[]>([]),
    [busy, wait] = useState(false),
    [error, fail] = useState(''),
    [term, setTerm] = useState(''),
    [q, filter] = useState(''),
    [page, turn] = useState(0),
    [rev, tick] = useState(0),
    [samplePage, step] = useState(0)
  const input = useRef<HTMLInputElement>(null),
    list = useData<History[]>('/admin/legacy-members?q=' + encodeURIComponent(q) + '&page=' + page, rev)
  async function act(f: File, commit: boolean) {
    wait(true)
    fail('')
    try {
      const fd = new FormData()
      fd.set('file', f)
      const res = await api<Import>('/admin/legacy-members/' + (commit ? 'import' : 'preview'), fd)
      show(res)
      step(0)
      if (commit) {
        setCodes(res.codes)
        setFile(null)
        changed()
        tick(rev + 1)
      }
    } catch (e) {
      fail((e as Error).message)
    } finally {
      wait(false)
    }
  }
  return (
    <div className="importOverlay" role="dialog" aria-label="历史会员接入" aria-modal="true">
      <section className="importBox">
        <header>
          <div className="sectionTitle">
            <FileUp size={20} />
            <h2>历史会员接入</h2>
          </div>
          <button disabled={busy} aria-label="关闭历史会员接入" onClick={close}>
            <X size={16} />
          </button>
        </header>
        <div className="importBody">
          <p>
            导入经核对的期初可兑换积分。已有同一小程序微信身份的会员可直接查账，其余会员用一次性认领码接入原账户。
          </p>
          <div className="tools">
            <button
              onClick={() =>
                download('历史会员导入模板.csv', [
                  ['原会员编号', '姓名', '核定可兑换积分', '同一小程序openid', '手机尾号'],
                ])
              }
            >
              <ArrowDownToLine size={15} />
              下载模板
            </button>
            <input
              ref={input}
              hidden
              type="file"
              accept=".xlsx,.xls,.csv"
              onChange={(e) => {
                const f = e.target.files?.[0]
                if (f) {
                  setFile(f)
                  show(null)
                  setCodes([])
                  void act(f, false)
                }
                e.target.value = ''
              }}
            />
            <button disabled={busy} onClick={() => input.current?.click()}>
              <FileUp size={15} />
              选择数据表
            </button>
            {file?.name}
          </div>
          {result && (
            <>
              <div className="previewHead">
                <b>{file ? '导入预览' : '导入结果'}</b>
                <small>
                  {result.ready} 行通过　{result.skipped} 行跳过　{result.errors} 行有误　已导入{' '}
                  {result.inserted}
                </small>
              </div>
              <Table
                heads={['行号', '原会员', '期初积分', '处理结果']}
                rows={result.rows
                  .slice(samplePage * 15, samplePage * 15 + 15)
                  .map((x) => ({
                    key: String(x.row),
                    cells: [x.row, x.number + ' · ' + x.name, x.points, x.message],
                  }))}
              />
              {result.rows.length > 15 && (
                <div className="pagination">
                  <button disabled={!samplePage} onClick={() => step(samplePage - 1)}>
                    上一页
                  </button>
                  <button
                    disabled={(samplePage + 1) * 15 >= result.rows.length}
                    onClick={() => step(samplePage + 1)}
                  >
                    下一页
                  </button>
                </div>
              )}
              {file && (
                <button
                  className="primary"
                  disabled={busy || !result.ready || result.errors > 0}
                  onClick={() => act(file, true)}
                >
                  确认导入 {result.ready} 人
                </button>
              )}
            </>
          )}
          {!!codes.length && (
            <div className="tools">
              <button
                onClick={() =>
                  download('待认领会员及一次性认领码.csv', [
                    ['原会员编号', '一次性认领码'],
                    ...codes.map((x) => [x.number, x.code]),
                  ])
                }
              >
                下载本次 {codes.length} 个认领码
              </button>
              <small>核实本人后单独交付。</small>
            </div>
          )}
          <Message error={error || list.error} />
          <div className="tableBar">
            <h2>接入记录</h2>
            <form
              onSubmit={(e) => {
                e.preventDefault()
                filter(term.trim())
                turn(0)
              }}
            >
              <input
                aria-label="查原会员"
                value={term}
                onChange={(e) => setTerm(e.target.value)}
                placeholder="原编号、姓名、手机尾号"
              />
              <button>查询</button>
            </form>
          </div>
          <Table
            heads={['原编号 / 姓名', '核定积分', '导入时间', '状态']}
            rows={(list.data || []).map((m) => ({
              key: m.legacyNo,
              cells: [
                m.legacyNo + ' · ' + m.name,
                m.openingPoints,
                dateTime(m.importedAt),
                m.memberId ? (
                  '已接入'
                ) : (
                  <button
                    disabled={busy}
                    className="link"
                    onClick={async () => {
                      wait(true)
                      try {
                        const v = await api<Code>(
                          '/admin/legacy-members/' + encodeURIComponent(m.legacyNo) + '/new-code',
                          {},
                        )
                        setCodes([v])
                        download('会员认领码.csv', [
                          ['原编号', '新认领码'],
                          [v.number, v.code],
                        ])
                      } catch (e) {
                        fail((e as Error).message)
                      } finally {
                        wait(false)
                      }
                    }}
                  >
                    重发认领码
                  </button>
                ),
              ],
            }))}
          />
          <div className="pagination">
            <button disabled={!page} onClick={() => turn(page - 1)}>
              上一页
            </button>
            <button disabled={(list.data?.length || 0) < 30} onClick={() => turn(page + 1)}>
              下一页
            </button>
          </div>
        </div>
      </section>
    </div>
  )
}
