import { useState, type ReactNode } from 'react'
import { ArrowRight, RefreshCw, Truck, ScanLine, Search, Download } from 'lucide-react'
import { api, dateTime, useData, type Identity, type Editor } from './api'
import { Message, Table, Cell, Field, useSave } from './ui'
import { VoucherScanner } from './VoucherScanner'
import type { Panel } from './App'

const money = (fen: number) => '¥' + (fen / 100).toLocaleString('zh-CN', { minimumFractionDigits: 2 })
type Stats = {
  today: number
  waiting: number
  sent: number
  returns: number
  low: number
  ranking: { name: string; units: number; fen: number }[]
}
type Branch = { name: string; pending: number; today: number; month: number; points: number }
type Stock = { id: string; name: string; spec: string; stock: number; image: string; listed: boolean }
type Shipment = { id: string; receiver: string; tracking: string; shippedAt: number }
type Refund = {
  id: string
  itemId: string
  name: string
  spec: string
  quantity: number
  requestedAt: number
  completedAt: number | null
  units: number
  received: number
  tracking: string
}

function Metrics({
  rows,
  go,
}: {
  rows: [string, number, Panel, boolean?][]
  go: (p: Panel, today?: boolean) => void
}) {
  return (
    <div className="dailyStrip">
      {rows.map(([label, num, page, today]) => (
        <button key={label} onClick={() => go(page, today)}>
          <span>{label}</span>
          <strong>{num.toLocaleString()}</strong>
        </button>
      ))}
    </div>
  )
}
function Ranking({ stats }: { stats: Stats }) {
  const top = stats.ranking[0]?.units || 1
  return (
    <section className="surface deskSection">
      <div className="split">
        <h2>本月商品销售</h2>
        <small>实付商品扣除退款</small>
      </div>
      <div className="rankTotal">
        <strong>{money(stats.ranking.reduce((s, r) => s + r.fen, 0))}</strong>共售出{' '}
        {stats.ranking.reduce((s, r) => s + r.units, 0)} 件
      </div>
      {stats.ranking.map((r, i) => (
        <div className="rankLine" key={r.name}>
          <small>{i + 1}</small>
          <div>
            {r.name}
            <i style={{ width: (r.units / top) * 100 + '%' }} />
          </div>
          <span>{r.units} 件</span>
          <b>{money(r.fen)}</b>
        </div>
      ))}
      {!stats.ranking.length && <p>本月还没有成交商品</p>}
    </section>
  )
}

type HomeProps = {
  user: Identity
  go: (p: Panel, today?: boolean) => void
  open: (e: Editor) => void
  rev: number
}
export function WorkDesk({ user, go, open, rev }: HomeProps) {
  const seller = user.role === 'MERCHANT'
  const [refresh, set] = useState(0)
  const r = useData<Stats | Branch>(seller ? '/merchant/stats' : '/staff/store', rev + refresh)
  const data = r.data
  return (
    <>
      <div className="split heading">
        <div>
          <small>{seller ? '商家工作台' : user.role === 'PARTNER' ? '合伙人工作台' : '店员工作台'}</small>
          <h1>{data && 'pending' in data ? data.name : user.name}</h1>
        </div>
        <button onClick={() => set(refresh + 1)}>
          <RefreshCw size={15} />
          刷新
        </button>
      </div>
      <Message error={r.error} loaded={!!data} />
      {data &&
        ('ranking' in data ? (
          <>
            <Metrics
              go={go}
              rows={[
                ['待发货', data.waiting, 'dispatch'],
                ['今日订单', data.today, 'dispatch', true],
                ['今日已发', data.sent, 'shipments', true],
                ['待收退货', data.returns, 'returns'],
              ]}
            />
            <div className="deskGrid">
              <section className="surface deskSection">
                <h2>发货与库存</h2>
                <button className="primary taskButton" onClick={() => go('dispatch')}>
                  <Truck size={19} />
                  处理待发货订单
                  <ArrowRight size={17} />
                </button>
                <button className="taskLink" onClick={() => go('stock')}>
                  库存预警<span>{data.low} 项库存 ≤ 5</span>
                  <ArrowRight size={15} />
                </button>
                <button className="taskLink" onClick={() => go('returns')}>
                  售后管理<span>{data.returns} 项待收货</span>
                  <ArrowRight size={15} />
                </button>
                <button className="taskLink" onClick={() => go('shipments')}>
                  查运单与导出
                  <ArrowRight size={15} />
                </button>
              </section>
              <Ranking stats={data} />
            </div>
          </>
        ) : (
          <>
            <Metrics
              go={go}
              rows={[
                ['待核销', data.pending, 'verify'],
                ['今日已核销', data.today, 'reconcile', true],
                ['本月服务单', data.month, 'reconcile'],
                ['本月核销积分', data.points, 'reconcile'],
              ]}
            />
            <div className="deskGrid">
              <section className="surface deskSection">
                <h2>
                  <ScanLine size={20} />
                  到店核销
                </h2>
                <VoucherScanner open={open} />
                <button className="taskLink" onClick={() => go('verify')}>
                  查看待核销订单
                  <ArrowRight size={15} />
                </button>
              </section>
              <section className="surface deskSection">
                <h2>门店服务</h2>
                {(
                  [
                    'localGifts',
                    'reconcile',
                    ...(user.role === 'PARTNER' ? (['earnings', 'clerks'] as const) : []),
                    'stores',
                  ] as const
                ).map((k) => (
                  <button className="taskLink" key={k} onClick={() => go(k)}>
                    {
                      {
                        localGifts: '本店兑换项目',
                        reconcile: '核销记录与对账',
                        earnings: '门店收益',
                        clerks: '员工管理',
                        stores: '门店信息',
                      }[k]
                    }
                    <ArrowRight size={15} />
                  </button>
                ))}
              </section>
            </div>
          </>
        ))}
    </>
  )
}

function Pager({ page, turn, more }: { page: number; turn: (v: number) => void; more: boolean }) {
  return (
    <div className="pagination">
      <button disabled={!page} onClick={() => turn(page - 1)}>
        上一页
      </button>
      第 {page + 1} 页
      <button disabled={!more} onClick={() => turn(page + 1)}>
        下一页
      </button>
    </div>
  )
}
function StockEdit({ item, done }: { item: Stock; done: () => void }) {
  const a = useSave(done)
  return (
    <form
      className="miniEdit"
      onSubmit={(e) => {
        e.preventDefault()
        const stock = Number(new FormData(e.currentTarget).get('stock'))
        a.save(() => api('/merchant/stock/' + item.id, { previous: item.stock, stock }))
      }}
    >
      <input
        aria-label={item.name + '可售库存'}
        type="number"
        name="stock"
        required
        min={0}
        max={999999}
        defaultValue={item.stock}
      />
      <button disabled={a.busy}>保存库存</button>
      <Message error={a.error} loaded />
    </form>
  )
}
function Receive({ row, done }: { row: Refund; done: () => void }) {
  const a = useSave(done)
  const remain = row.units - row.received
  return remain > 0 ? (
    <div>
      <form
        className="miniEdit"
        onSubmit={(e) => {
          e.preventDefault()
          const tracking = new FormData(e.currentTarget).get('tracking')
          a.save(() => api('/merchant/returns/' + row.id + '/' + row.itemId, { tracking }))
        }}
      >
        <input
          aria-label="退货物流"
          placeholder="退货物流单号"
          name="tracking"
          defaultValue={row.tracking}
          maxLength={120}
          required
        />
        <button disabled={a.busy}>保存单号</button>
      </form>
      <form
        className="miniEdit"
        onSubmit={(e) => {
          e.preventDefault()
          const units = Number(new FormData(e.currentTarget).get('units'))
          if (confirm('确认已收到 ' + units + ' 件实物并恢复库存？'))
            a.save(() =>
              api('/admin/orders/' + row.id + '/stock-returns', {
                itemId: row.itemId,
                units,
                key: crypto.randomUUID(),
              }),
            )
        }}
      >
        <input
          aria-label="实收数量"
          name="units"
          required
          type="number"
          min={1}
          max={Math.min(99, remain)}
          defaultValue={Math.min(99, remain)}
        />
        <button disabled={a.busy} className="primary">
          确认收货
        </button>
      </form>
      <Message loaded error={a.error} />
    </div>
  ) : (
    <span>{row.tracking || '—'}</span>
  )
}
export function Supply({
  page,
  todayOnly,
}: {
  todayOnly: boolean
  page: 'stock' | 'shipments' | 'returns' | 'stats'
}) {
  const [q, filter] = useState(''),
    [pg, turn] = useState(0),
    [rev, refresh] = useState(0),
    [note, setNote] = useState('')
  const [today, setToday] = useState(todayOnly)
  const path = '/merchant/' + page + '?today=' + today + '&q=' + encodeURIComponent(q) + '&page='
  const r = useData<Stats | Stock[] | Shipment[] | Refund[]>(path + pg, rev)
  const done = () => {
    refresh(rev + 1)
    setNote('已保存')
  }
  const download = useSave(() => setNote('发货记录已导出'))
  async function exportRows() {
    const rows = [['订单号', '收件人', '物流', '发货时间']]
    for (let i = 0; ; i++) {
      const batch = await api<Shipment[]>(path + i)
      for (const x of batch) rows.push([x.id, x.receiver, x.tracking, dateTime(x.shippedAt)])
      if (batch.length < 50) break
    }
    const csv = rows
      .map((row) =>
        row.map((x) => '"' + x.replace(/^[\s]*[=+@-]/, "'$&").replaceAll('"', '""') + '"').join(','),
      )
      .join('\r\n')
    const link = document.createElement('a')
    link.href = URL.createObjectURL(new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' }))
    link.download = '商家发货记录.csv'
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 30000)
  }
  let content: ReactNode
  if (page === 'stock')
    content = (
      <Table
        heads={['供货商品', '状态', '可售库存', '调整库存']}
        rows={((r.data || []) as Stock[]).map((i) => ({
          key: i.id,
          cells: [
            <Cell title={i.name} image={i.image} sub={i.spec} />,
            i.listed ? '在售' : '已下架',
            <b className={i.stock <= 5 ? 'pill' : ''}>
              {i.stock}
              {i.stock <= 5 ? ' · 库存低' : ''}
            </b>,
            <StockEdit item={i} done={done} />,
          ],
        }))}
      />
    )
  if (page === 'shipments')
    content = (
      <Table
        heads={['订单号', '收件人', '物流与单号', '发货时间']}
        rows={((r.data || []) as Shipment[]).map((x) => ({
          key: x.id,
          cells: [x.id, x.receiver, x.tracking, dateTime(x.shippedAt)],
        }))}
      />
    )
  if (page === 'returns')
    content = (
      <Table
        heads={['退单商品', '申请时间', '退款状态', '实收进度', '退货物流与入库']}
        rows={((r.data || []) as Refund[]).map((x) => ({
          key: x.id + x.itemId,
          cells: [
            <Cell title={x.name + ' · ' + x.spec + ' × ' + x.quantity} sub={x.id} />,
            dateTime(x.requestedAt),
            x.completedAt ? '已退款' : '退款处理中',
            x.units ? x.received + ' / ' + x.units : '无需收货',
            <Receive row={x} done={done} />,
          ],
        }))}
      />
    )
  return (
    <>
      <div className="split heading">
        <h1>{{ stock: '商品库存', returns: '售后管理', shipments: '发货记录', stats: '销售统计' }[page]}</h1>
        {page === 'shipments' && (
          <button disabled={download.busy} onClick={() => download.save(exportRows)}>
            <Download size={16} />
            导出查询结果
          </button>
        )}
      </div>
      {note && <p role="status">{note}</p>}
      <Message error={r.error || download.error} loaded={!!r.data} />
      {page === 'stats' ? (
        r.data && <Ranking stats={r.data as Stats} />
      ) : (
        <section className="surface">
          {page !== 'returns' && (
            <form
              className="tools"
              onSubmit={(e) => {
                e.preventDefault()
                filter(String(new FormData(e.currentTarget).get('q')).trim())
                turn(0)
                setNote('')
              }}
            >
              {page === 'shipments' && (
                <select
                  aria-label="发货范围"
                  value={String(today)}
                  onChange={(e) => {
                    setToday(e.target.value === 'true')
                    turn(0)
                  }}
                >
                  <option value="false">全部发货</option>
                  <option value="true">今日发货</option>
                </select>
              )}
              <input
                type="search"
                name="q"
                placeholder={page === 'stock' ? '商品名称或规格' : '运单号、订单号或收件人'}
              />
              <button>
                <Search size={15} />
                查询
              </button>
            </form>
          )}
          {Array.isArray(r.data) && (
            <>
              {content}
              <Pager page={pg} turn={turn} more={r.data.length === (page === 'shipments' ? 50 : 20)} />
            </>
          )}
        </section>
      )}
    </>
  )
}
type Statement = {
  id: string
  startDay: string
  endDay: string
  revenueFen: number
  costFen: number
  partnerFen: number
  companyFen: number
  partnerPoints: number
  allowanceFen: number
  allowancePoints: number
  allowanceMember: string
  dueAt: number
  store: string
  reason: string
  partner: string
}
export function Earnings() {
  const [page, turn] = useState(0)
  const r = useData<Statement[]>('/staff/earnings?page=' + page)
  return (
    <>
      <h1>门店收益</h1>
      <Message error={r.error} loaded={!!r.data} />
      {r.data?.map((s) => (
        <section className="surface deskSection statement" key={s.id}>
          <div className="split">
            <h2>{s.store}</h2>
            <small>
              {s.startDay} 至 {s.endDay}
            </small>
          </div>
          <div className="rankTotal">
            合伙人分红<strong>{money(s.partnerFen)}</strong>
            {s.partnerPoints ? s.partnerPoints.toLocaleString() + ' 积分' : '仅记金额'}
          </div>
          <dl>
            <dt>营业收入</dt>
            <dd>{money(s.revenueFen)}</dd>
            <dt>经营成本</dt>
            <dd>{money(s.costFen)}</dd>
            <dt>公司分红</dt>
            <dd>{money(s.companyFen)}</dd>
            <dt>门店津贴</dt>
            <dd>
              {money(s.allowanceFen)} {s.allowanceMember}
            </dd>
            <dt>分红会员</dt>
            <dd>{s.partner}</dd>
            {!!(s.partnerPoints || s.allowancePoints) && (
              <>
                <dt>计划发放</dt>
                <dd>{dateTime(s.dueAt)}</dd>
              </>
            )}
            <dt>说明</dt>
            <dd>{s.reason}</dd>
          </dl>
        </section>
      ))}
      {r.data && !r.data.length && <p>暂无本店分账记录</p>}
      {r.data && <Pager page={page} turn={turn} more={r.data.length === 20} />}
    </>
  )
}

export function LocalGifts() {
  const r =
    useData<(Pick<Stock, 'name' | 'image' | 'spec' | 'stock'> & { points: number; method: string })[]>(
      '/staff/gifts',
    )
  return (
    <>
      <h1>本店兑换项目</h1>
      <section className="surface">
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['兑换项目', '领取方式', '所需积分', '可兑库存']}
            rows={r.data.map((i, k) => ({
              key: String(k),
              cells: [
                <Cell title={i.name} image={i.image} sub={i.spec} />,
                i.method === 'SERVICE' ? '到店服务' : '到店自提',
                i.points,
                i.stock,
              ],
            }))}
          />
        )}
      </section>
    </>
  )
}

export function Profile({
  user,
  logout,
  rename,
}: {
  user: Identity
  logout: () => void
  rename: (name: string) => void
}) {
  const r = useData<{ login: string; name: string; contact: string; returnAddress: string }>('/staff/profile')
  const [note, set] = useState('')
  const save = useSave(() => set('资料已保存'))
  const password = useSave(() => {
    alert('密码已修改，请重新登录')
    logout()
  })
  return (
    <>
      <h1>账号设置</h1>
      <Message error={r.error} loaded={!!r.data} />
      {r.data && (
        <div className="deskGrid">
          <form
            className="surface deskSection"
            onSubmit={(e) => {
              e.preventDefault()
              const f = new FormData(e.currentTarget)
              const name = String(f.get('name')).trim()
              set('')
              save.save(async () => {
                await api('/staff/profile', { returnAddress: '', ...Object.fromEntries(f), name })
                rename(name)
              })
            }}
          >
            <h2>个人资料</h2>
            <p>登录账号　{r.data.login}</p>
            <Field label="显示名称">
              <input required maxLength={80} defaultValue={r.data.name} name="name" />
            </Field>
            <Field label="联系方式">
              <input maxLength={80} defaultValue={r.data.contact} name="contact" />
            </Field>
            {user.role === 'MERCHANT' && (
              <Field label="退货地址">
                <textarea maxLength={240} name="returnAddress" defaultValue={r.data.returnAddress} />
              </Field>
            )}
            <button className="primary" disabled={save.busy}>
              保存资料
            </button>
            <Message error={save.error} loaded />
            <p role="status">{note}</p>
          </form>
          <form
            className="surface deskSection"
            onSubmit={(e) => {
              e.preventDefault()
              const f = new FormData(e.currentTarget)
              password.save(() => api('/staff/password', Object.fromEntries(f)))
            }}
          >
            <h2>修改密码</h2>
            <p>保存后所有设备需要重新登录。</p>
            <Field label="原密码">
              <input type="password" autoComplete="current-password" name="current" required />
            </Field>
            <Field label="新密码">
              <input
                type="password"
                autoComplete="new-password"
                name="password"
                minLength={10}
                maxLength={64}
                placeholder="10 至 64 位"
                required
              />
            </Field>
            <button disabled={password.busy}>确认修改</button>
            <Message error={password.error} loaded />
          </form>
        </div>
      )}
    </>
  )
}
