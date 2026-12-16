import { useEffect, useState, type FormEvent } from 'react'
import {
  api,
  keep,
  session,
  useData,
  statusKeys,
  amount,
  dateTime,
  itemPrice,
  delivery,
  labels,
  type Item,
  type Kind,
  type Home,
  type Store,
  type Summary,
  type Identity,
  type AdminSession,
  type Editor,
} from './api'
import { Mark, Table, Field, Upload, Cell, Message, useSave } from './ui'
import { EditorPanel } from './Editors'
import { ImportProducts } from './ImportProducts'
import {
  FileUp,
  Plus,
  ReceiptText,
  Package,
  Gift,
  ImagePlay,
  Store as StoreIcon,
  ScanLine,
  UsersRound,
  BookOpen,
  SlidersHorizontal,
  LayoutGrid,
  ChevronRight,
  LogOut,
  PanelLeft,
  CalendarDays,
  Eye,
  EyeOff,
} from 'lucide-react'
import { SettlementCenter } from './SettlementCenter'
import { MerchantOrders, MerchantAccounts } from './MerchantDesk'
import { StoreReconciliation } from './StoreReconciliation'
import { VoucherScanner } from './VoucherScanner'
import { PointReview } from './PointReview'
import { MemberBook } from './MemberBook'
import { WorkDesk, Profile, Supply, LocalGifts, Earnings } from './WorkDesk'
import { Warehouse, Truck, Undo2, ChartColumn, Settings, Wallet, House } from 'lucide-react'
import './styles.css'
import './desk.css'

export type Panel =
  | 'work'
  | 'stock'
  | 'shipments'
  | 'returns'
  | 'stats'
  | 'localGifts'
  | 'earnings'
  | 'profile'
  | 'orders'
  | 'sale'
  | 'gifts'
  | 'content'
  | 'stores'
  | 'verify'
  | 'people'
  | 'clerks'
  | 'rules'
  | 'merchants'
  | 'dispatch'
  | 'settlements'
  | 'review'
  | 'reconcile'
const sections: [string, [Panel, string][]][] = [
  ['工作台', [['work', '工作概览']]],
  [
    '供货管理',
    [
      ['dispatch', '商家发货'],
      ['stock', '商品库存'],
      ['shipments', '发货记录'],
      ['returns', '售后管理'],
      ['stats', '销售统计'],
    ],
  ],
  [
    '商城运营',
    [
      ['orders', '订单管理'],
      ['sale', '自营商品'],
      ['gifts', '兑换项目'],
      ['content', '首页内容'],
    ],
  ],
  [
    '门店服务',
    [
      ['stores', '社区门店'],
      ['verify', '门店核销'],
      ['localGifts', '本店兑换项目'],
      ['reconcile', '门店对账'],
      ['earnings', '门店收益'],
      ['clerks', '员工管理'],
      ['merchants', '发货商家'],
    ],
  ],
  [
    '会员与规则',
    [
      ['people', '会员账本'],
      ['rules', '规则草案'],
      ['settlements', '日结与发放'],
      ['review', '积分复核'],
    ],
  ],
  ['个人', [['profile', '账号设置']]],
]
const allowed: Record<Identity['role'], Panel[]> = {
  ADMIN: [
    'orders',
    'sale',
    'gifts',
    'content',
    'stores',
    'verify',
    'reconcile',
    'clerks',
    'merchants',
    'people',
    'rules',
    'settlements',
    'review',
    'profile',
  ],
  FINANCE: ['review', 'people', 'settlements', 'reconcile', 'profile'],
  MERCHANT: ['work', 'dispatch', 'stock', 'shipments', 'returns', 'stats', 'profile'],
  PARTNER: ['work', 'verify', 'earnings', 'stores', 'localGifts', 'reconcile', 'clerks', 'profile'],
  CLERK: ['work', 'verify', 'reconcile', 'stores', 'localGifts', 'profile'],
}
const menuIcons = {
  work: House,
  profile: Settings,
  stock: Warehouse,
  shipments: Truck,
  returns: Undo2,
  stats: ChartColumn,
  localGifts: Gift,
  earnings: Wallet,
  settlements: CalendarDays,
  review: BookOpen,
  reconcile: ReceiptText,
  merchants: StoreIcon,
  dispatch: Package,
  orders: ReceiptText,
  sale: Package,
  gifts: Gift,
  content: ImagePlay,
  stores: StoreIcon,
  verify: ScanLine,
  clerks: UsersRound,
  people: BookOpen,
  rules: SlidersHorizontal,
}
const titles = Object.fromEntries(sections.flatMap(([, items]) => items))
const act = (label: string, fn: () => void) => (
  <button className="link" onClick={fn}>
    {label}
  </button>
)
type ListProps = { open: (e: Editor) => void; rev: number }
function Header({ title, button, onClick }: { title: string; button?: string; onClick?: () => void }) {
  return (
    <div className="split heading">
      <h1>{title}</h1>
      {button && (
        <button className="primary" onClick={onClick}>
          {button}
        </button>
      )}
    </div>
  )
}
function Pages({ pg, set, more }: { pg: number; set: (n: number) => void; more: boolean }) {
  return (
    <div className="pagination">
      <button disabled={!pg} onClick={() => set(pg - 1)}>
        上一页
      </button>
      <span>第 {pg + 1} 页</span>
      <button disabled={!more} onClick={() => set(pg + 1)}>
        下一页
      </button>
    </div>
  )
}
interface OrderSummary extends Summary {
  memberName: string
  storeName: string
  method: keyof typeof delivery
}
function OrderList({ verify, open, rev }: { verify: boolean } & ListProps) {
  const [status, setStatus] = useState(verify ? 'WAIT_VERIFY' : ''),
    [query, setQuery] = useState(''),
    [filter, setFilter] = useState(''),
    [kind, setKind] = useState(''),
    [pg, setPg] = useState(0)
  const scope = '&kind=' + kind + '&q=' + encodeURIComponent(filter) + (verify ? '&pickup=true' : '')
  const counts = useData<Record<string, number>>('/admin/order-counts?' + scope.slice(1), rev)
  const result = useData<OrderSummary[]>('/admin/orders?status=' + status + scope + '&size=8&page=' + pg, rev)
  const changeStatus = (v: string) => {
    setStatus(v)
    setPg(0)
  }
  return (
    <>
      <Header title={verify ? '门店核销' : '订单管理'} />
      {verify && session()?.user.storeId && <VoucherScanner open={open} />}

      {!verify && (
        <div className="orderMetrics">
          {[
            ['', '全部订单'],
            ['PAID', '待发货'],
            ['WAIT_VERIFY', '待核销'],
            ['REFUND_REQUESTED', '待处理退款'],
          ].map(([key, title]) => (
            <button
              key={title}
              aria-pressed={key === status}
              className={key === status ? 'chosen' : ''}
              onClick={() => changeStatus(key)}
            >
              <span>{title}</span>
              <strong>{counts.data ? counts.data[key || 'ALL'] || 0 : '—'}</strong>
            </button>
          ))}
        </div>
      )}
      <div className="surface ordersTable">
        <form
          className="tools"
          onSubmit={(e) => {
            e.preventDefault()
            setPg(0)
            setFilter(query)
          }}
        >
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="搜索订单号、会员或商品"
          />
          {!verify && (
            <select
              aria-label="订单类型"
              value={kind}
              onChange={(e) => {
                setKind(e.target.value)
                setPg(0)
              }}
            >
              <option value="">全部类型</option>
              <option value="SALE">购物</option>
              <option value="GIFT">兑换</option>
            </select>
          )}
          <select value={status} onChange={(e) => changeStatus(e.target.value)}>
            <option value="">全部状态</option>
            {!verify && <option value="UNASSIGNED">待分派商家</option>}
            {(verify ? ['WAIT_VERIFY', 'DONE', 'CANCELED'] : statusKeys).map((k) => (
              <option value={k} key={k}>
                {labels[k]}
              </option>
            ))}
          </select>
          <button>查询</button>
          <button
            type="button"
            onClick={() => {
              setQuery('')
              setKind('')
              setFilter('')
              changeStatus(verify ? 'WAIT_VERIFY' : '')
            }}
          >
            重置
          </button>
        </form>
        <Message error={result.error} loaded={!!result.data} />
        {result.data && (
          <>
            <Table
              heads={['商品 / 订单号', '会员', '金额 / 积分', '领取方式', '状态', '操作']}
              rows={result.data.map((o) => ({
                key: o.id,
                onOpen: () => open({ page: 'order', id: o.id }),
                cells: [
                  <Cell image={o.image} title={o.itemName} sub={o.id} />,
                  o.memberName,
                  <b>{amount(o)}</b>,
                  o.storeName || delivery[o.method],
                  <span className={'pill state' + o.status}>{labels[o.status]}</span>,
                  act('查看', () => open({ page: 'order', id: o.id })),
                ],
              }))}
            />
            <Pages
              pg={pg}
              set={setPg}
              more={
                counts.data && status !== 'UNASSIGNED'
                  ? (pg + 1) * 8 < (counts.data[status || 'ALL'] || 0)
                  : result.data.length === 8
              }
            />
          </>
        )}
      </div>
    </>
  )
}
function Products({ kind, open, rev }: { kind: Kind } & ListProps) {
  const [importing, setImporting] = useState(false),
    [importRev, setImportRev] = useState(0)
  const [q, setQ] = useState(''),
    res = useData<Item[]>('/admin/items?kind=' + kind, rev + importRev)
  return (
    <>
      <div className="split heading">
        <h1>{kind === 'SALE' ? '自营商品' : '兑换项目'}</h1>
        <div className="actionsGroup">
          <button onClick={() => setImporting(true)}>
            <FileUp size={16} />
            一键导入
          </button>
          <button className="primary" onClick={() => open({ page: 'product', kind })}>
            <Plus size={16} />
            {kind === 'SALE' ? '新增商品' : '新增兑换项目'}
          </button>
        </div>
      </div>
      {importing && (
        <ImportProducts
          kind={kind}
          close={() => setImporting(false)}
          done={() => {
            setImporting(false)
            setImportRev((v) => v + 1)
          }}
        />
      )}
      <div className="surface">
        <div className="tools">
          <input placeholder="搜索商品名称" type="search" value={q} onChange={(e) => setQ(e.target.value)} />
        </div>
        <Message error={res.error} loaded={!!res.data} />
        {res.data && (
          <Table
            heads={['商品', '价格', '库存', '领取方式', '状态', '操作']}
            rows={res.data
              .filter((i) => i.name.includes(q))
              .map((i) => ({
                key: i.id,
                cells: [
                  <Cell image={i.image} title={i.name} sub={i.spec} />,
                  itemPrice(i),
                  i.stock,
                  delivery[i.method],
                  <span className={'pill ' + (!i.listed ? 'off' : '')}>
                    {!i.listed ? '已下架' : !i.stock ? '无库存' : '已上架'}
                  </span>,
                  act('编辑', () => open({ page: 'product', id: i.id, kind })),
                ],
              }))}
          />
        )}
      </div>
    </>
  )
}
function Shops({ user, open, rev }: { user: Identity } & ListProps) {
  const res = useData<Store[]>('/stores', rev)
  return (
    <>
      <Header
        title="社区门店"
        button={user.role === 'ADMIN' ? '新增门店' : ''}
        onClick={() => open({ page: 'store' })}
      />
      <div className="surface">
        <Message error={res.error} loaded={!!res.data} />
        {res.data && (
          <Table
            heads={['门店', '地址', '营业时间', user.role === 'ADMIN' ? '操作' : '城市']}
            rows={res.data
              .filter((s) => user.role === 'ADMIN' || s.id === user.storeId)
              .map((s) => ({
                key: s.id,
                cells: [
                  <Cell image={s.image} title={s.name} sub={s.city} />,
                  s.address,
                  s.hours,
                  user.role === 'ADMIN' ? act('编辑', () => open({ page: 'store', id: s.id })) : s.city,
                ],
              }))}
          />
        )}
      </div>
    </>
  )
}
function Clerks({ open, rev }: ListProps) {
  const [version, reload] = useState(0)
  const save = useSave(() => reload(version + 1))
  const r = useData<
    { id: string; login: string; name: string; store: string; disabled: number; role: string }[]
  >('/admin/clerks', rev + version)
  return (
    <>
      <Message error={save.error} loaded />
      <Header title="员工管理" button="新建门店账号" onClick={() => open({ page: 'clerk' })} />
      <div className="surface">
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['账号', '姓名', '岗位', '所属门店', '状态', '操作']}
            rows={r.data.map((c) => ({
              key: c.login,
              cells: [
                c.login,
                c.name,
                c.role === 'PARTNER' ? '合伙人' : '店员',
                c.store,
                c.disabled ? '已停用' : '正常',
                <button
                  disabled={save.busy}
                  onClick={() => {
                    if (confirm((c.disabled ? '启用' : '停用') + c.name + ' 的账号？'))
                      save.save(() => api('/staff/team/' + c.id, { disabled: !c.disabled }))
                  }}
                >
                  {c.disabled ? '启用' : '停用'}
                </button>,
              ],
            }))}
          />
        )}
      </div>
    </>
  )
}
function HomeConfig({ rev, done }: { rev: number } & Done) {
  const h = useData<Home>('/admin/home', rev),
    p = useData<Item[]>('/admin/items?kind=SALE', rev)
  return (
    <>
      <Header title="首页内容" />
      {h.data && p.data ? (
        <HomeForm initial={h.data} products={p.data} done={done} />
      ) : (
        <Message error={h.error || p.error} loaded={false} />
      )}
    </>
  )
}
type Done = { done: () => void }
function HomeForm({ initial, products, done }: { initial: Home; products: Item[] } & Done) {
  const [b, set] = useState(initial.banner),
    [ids, setIds] = useState(initial.featured.map((i) => i.id)),
    a = useSave(done)
  function swap(i: number, dir: number) {
    const v = [...ids],
      j = i + dir
    ;[v[i], v[j]] = [v[j], v[i]]
    setIds(v)
  }
  return (
    <form
      className="twocol"
      onSubmit={(e) => {
        e.preventDefault()
        a.save(() => api('/admin/home', { ...b, itemId: b.itemId || null, featuredIds: ids }))
      }}
    >
      <div className="surface inset">
        <h2>首页产品视频</h2>
        <label className="check">
          <input
            type="checkbox"
            checked={b.enabled}
            onChange={(e) => set({ ...b, enabled: e.target.checked })}
          />
          循环播放
        </label>
        <Field label="视频标题">
          <input required value={b.title} onChange={(e) => set({ ...b, title: e.target.value })} />
        </Field>
        <Field label="关联商品">
          <select value={b.itemId || ''} onChange={(e) => set({ ...b, itemId: e.target.value })}>
            <option value="">请选择</option>
            {products.map((i) => (
              <option value={i.id} key={i.id}>
                {i.name}
              </option>
            ))}
          </select>
        </Field>
        <Upload
          video
          label="视频（MP4）"
          value={b.video}
          onChange={(video) => set((p) => ({ ...p, video }))}
        />
        <Upload label="封面" value={b.poster} onChange={(poster) => set((p) => ({ ...p, poster }))} />
      </div>
      <div className="surface inset">
        <h2>精选商品</h2>
        {[...ids, ...products.filter((i) => !ids.includes(i.id)).map((i) => i.id)].map((id) => {
          const i = products.find((i) => i.id === id)
          if (!i) return null
          const pos = ids.indexOf(id)
          return (
            <div className="featured" key={id}>
              <Cell image={i.image} title={i.name} />
              <span>
                {pos >= 0 && (
                  <>
                    <button type="button" disabled={!pos} onClick={() => swap(pos, -1)}>
                      ↑
                    </button>
                    <button type="button" disabled={pos === ids.length - 1} onClick={() => swap(pos, 1)}>
                      ↓
                    </button>
                  </>
                )}
                <input
                  aria-label={'精选 ' + i.name}
                  type="checkbox"
                  checked={pos >= 0}
                  onChange={(e) => setIds(e.target.checked ? [...ids, id] : ids.filter((v) => v !== id))}
                />
              </span>
            </div>
          )
        })}
        <Message error={a.error} />
        <button disabled={a.busy} className="primary">
          保存首页
        </button>
      </div>
    </form>
  )
}
interface Rule {
  tierYuan: number
  multiple: number
  poolLevel: number | null
  draft: { multiple: number; poolLevel: number | null } | null
}
function Rules({ rev, done }: { rev: number } & Done) {
  const r = useData<Rule[]>('/admin/rules', rev),
    versions = useData<
      { tierYuan: number; multiple: number; poolLevel: number; effectiveAt: number; actor: string }[]
    >('/admin/rules/versions', rev),
    [editing, set] = useState<{ tierYuan: number; multiple: number; poolLevel: number } | null>(null),
    [publishing, publish] = useState<Rule | null>(null),
    a = useSave(() => {
      set(null)
      done()
    })
  return (
    <>
      <Header
        title="规则草案"
        button="新增套餐草案"
        onClick={() => set({ tierYuan: 0, multiple: 3, poolLevel: 1 })}
      />
      <div className="surface inset">
        <h2>套餐与分红池</h2>
        <p>
          每笔付款保留 24 小时退单期。同一营业日的有效订单在退单期结束后的 24:00 统一发放分红与收益。
          套餐分满后停止套餐分红和销售提成，复购的套餐生效后恢复。
        </p>
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['套餐', '现行倍数', '单份上限（积分）', '现行最高参与池', '待发布草案', '操作']}
            rows={r.data.map((x) => ({
              key: String(x.tierYuan),
              cells: [
                x.tierYuan + ' 元',
                x.multiple || '待启用',
                x.multiple ? x.tierYuan * x.multiple : '—',
                x.poolLevel ? '第 ' + x.poolLevel + ' 池' : '—',
                x.draft ? x.draft.multiple + ' 倍 · 第 ' + (x.draft.poolLevel ?? x.poolLevel) + ' 池' : '—',
                <div className="actions">
                  {act('编辑草案', () =>
                    set({
                      tierYuan: x.tierYuan,
                      multiple: x.draft?.multiple ?? x.multiple,
                      poolLevel: x.draft?.poolLevel ?? x.poolLevel ?? 1,
                    }),
                  )}
                  {x.draft && act('审核启用', () => publish(x))}
                </div>,
              ],
            }))}
          />
        )}
        {editing && (
          <form
            className="tools"
            onSubmit={(e) => {
              e.preventDefault()
              a.save(() =>
                api('/admin/rules/' + editing.tierYuan, {
                  multiple: editing.multiple,
                  poolLevel: editing.poolLevel,
                }),
              )
            }}
          >
            <label>
              档位金额　
              <input
                aria-label="档位金额"
                type="number"
                required
                min="1"
                max="100000"
                value={editing.tierYuan || ''}
                onChange={(e) => set({ ...editing, tierYuan: Number(e.target.value) })}
              />
            </label>
            <label>
              参与池　
              <select
                value={editing.poolLevel}
                onChange={(e) => set({ ...editing, poolLevel: Number(e.target.value) })}
              >
                {[1, 2, 3, 4, 5].map((n) => (
                  <option key={n} value={n}>
                    {n === 1 ? '第 1 池' : '第 1 至 ' + n + ' 池'}
                  </option>
                ))}
              </select>
            </label>
            <label>
              上限倍数　
              <input
                type="number"
                required
                min="1"
                max="100"
                value={editing.multiple}
                onChange={(e) => set({ ...editing, multiple: Number(e.target.value) })}
              />
            </label>
            <button className="primary" disabled={a.busy}>
              保存草案
            </button>
            <Message error={a.error} />
          </form>
        )}
        {publishing && (
          <form
            className="tools"
            onSubmit={(e) => {
              e.preventDefault()
              const date = new FormData(e.currentTarget).get('date')
              a.save(async () => {
                await api('/admin/rules/' + publishing.tierYuan + '/publish', { date })
                publish(null)
              })
            }}
          >
            <label>
              {publishing.tierYuan} 元档 · 生效日　
              <input
                name="date"
                type="date"
                required
                min={dateTime(Date.now()).slice(0, 10)}
                defaultValue={dateTime(Date.now()).slice(0, 10)}
              />
            </label>
            <button className="primary" disabled={a.busy}>
              确认启用
            </button>
            <button type="button" onClick={() => publish(null)}>
              取消
            </button>
            <Message error={a.error} />
          </form>
        )}
        {!!versions.data?.length && (
          <>
            <h3>发布记录</h3>
            <Table
              heads={['套餐', '倍数', '生效时间', '操作人']}
              rows={versions.data.map((v) => ({
                key: v.tierYuan + '-' + v.effectiveAt,
                cells: [v.tierYuan + ' 元', v.multiple, dateTime(v.effectiveAt), v.actor],
              }))}
            />
          </>
        )}
        <p className="hint">
          已下单套餐按下单时生效的倍数计算。同一池按有效份数分配，分满的套餐退出。预算折分和每次实际发放记录见「日结与发放」。
        </p>
      </div>
      <div className="surface inset spacing">
        <h2>个人积分拆分</h2>
        <div className="band">
          <i />
          <i />
          <i />
        </div>
        <p>50% 渠道待定　　30% 可兑换　　20% 用途待定</p>
        <p className="hint">
          内部核对口径：零份上二代，一份上下四代，两份上下六代，三份上下八代（4,998
          元条件），五份上下十代（14,998 元条件）。四份暂沿用三份档。10% 的资金来源和个人份额待样账核对。
        </p>
        <p className="hint">
          管理津贴草案：主管 10 万 / 5%，主任 30 万 / 9%，总监 100 万 / 13%，经理 300 万 / 16%，总裁 1,000 万
          / 20%。社区店津贴为 10%，门店按 51% / 49% 出资、30% / 70% 分配利润。汽车福利条件待定。
        </p>
      </div>
    </>
  )
}
function Login({ onLogin }: { onLogin: (s: AdminSession) => void }) {
  const [visible, setVisible] = useState(false)
  const a = useSave(() => {})
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const data = new FormData(e.currentTarget)
    a.save(async () => {
      const s = await api<AdminSession>('/auth/staff', Object.fromEntries(data))
      keep(s)
      onLogin(s)
    })
  }
  return (
    <main className="login">
      <div className="loginPhoto" aria-hidden="true" />
      <form className="surface" onSubmit={submit}>
        <div className="brand">
          <span className="brandSign">
            <Mark />
          </span>
          旭恒鸿域商城
        </div>
        <h1>管理后台</h1>
        <Field label="账号">
          <input required name="login" autoComplete="username" autoFocus />
        </Field>
        <div className="formField">
          <label htmlFor="staff-password">密码</label>
          <div className="passwordControl">
            <input
              id="staff-password"
              required
              name="password"
              type={visible ? 'text' : 'password'}
              autoComplete="current-password"
            />
            <button
              type="button"
              aria-label={visible ? '隐藏密码' : '显示密码'}
              onClick={() => setVisible(!visible)}
            >
              {visible ? <EyeOff size={18} /> : <Eye size={18} />}
            </button>
          </div>
        </div>
        <Message error={a.error} />
        <button disabled={a.busy} className="primary">
          {a.busy ? '登录中…' : '登录'}
        </button>
      </form>
    </main>
  )
}
export default function App() {
  const [s, setS] = useState(session),
    [page, setPage] = useState<Panel>(() => {
      const panel = location.hash.slice(1) as Panel
      const list = allowed[session()?.user.role || 'ADMIN']
      return list.includes(panel) ? panel : list[0]
    }),
    [editor, setEditor] = useState<Editor | null>(null),
    [rev, setRev] = useState(0),
    [menu, setMenu] = useState(false),
    [todayOnly, limitToday] = useState(false)
  const logout = () => {
    keep(null)
    setS(null)
    setEditor(null)
  }
  useEffect(() => {
    window.addEventListener('qiao.logout', logout)
    return () => window.removeEventListener('qiao.logout', logout)
  }, [])
  function go(key: Panel, today = false) {
    limitToday(today)
    setPage(key)
    history.replaceState(null, '', '#' + key)
    setMenu(false)
    setEditor(null)
    window.scrollTo(0, 0)
  }
  if (!s)
    return (
      <Login
        onLogin={(v) => {
          setS(v)
          go(allowed[v.user.role][0])
        }}
      />
    )
  const done = () => {
    setEditor(null)
    setRev((r) => r + 1)
  }
  return (
    <main className={'app ' + (menu ? 'expanded' : '')}>
      <button aria-label="关闭菜单" className="navMask" onClick={() => setMenu(false)} />
      <aside>
        <div className="brand">
          <span className="brandSign">
            <Mark />
          </span>
          <span>
            旭恒鸿域商城<small>运营管理后台</small>
          </span>
        </div>
        <nav>
          {sections.map(([group, items]) => {
            const visible = items.filter(([key]) => allowed[s.user.role].includes(key))
            return visible.length ? (
              <section key={group}>
                <small>{group}</small>
                {visible.map(([key, title]) => (
                  <button
                    key={key}
                    title={title}
                    className={page === key ? 'on' : ''}
                    onClick={() => go(key)}
                  >
                    {(() => {
                      const Icon = menuIcons[key]
                      return <Icon size={18} strokeWidth={1.7} />
                    })()}
                    <span>{title}</span>
                  </button>
                ))}
              </section>
            ) : null
          })}
        </nav>
        <div className="identity">
          <span className="identityAvatar">{s.user.name[0]}</span>
          <div className="identityName">
            <b title={s.user.name}>{s.user.name}</b>
            <small>
              {s.user.role === 'ADMIN'
                ? '总部管理员'
                : s.user.role === 'FINANCE'
                  ? '财务复核员'
                  : s.user.role === 'MERCHANT'
                    ? '发货商家'
                    : s.user.role === 'PARTNER'
                      ? '社区店合伙人'
                      : '门店核销员'}
            </small>
          </div>
          <button
            className="identityLogout"
            aria-label="退出登录"
            title="退出登录"
            onClick={async () => {
              try {
                await api('/auth/logout', {})
              } finally {
                logout()
              }
            }}
          >
            <LogOut size={15} />
            退出
          </button>
        </div>
      </aside>
      <div className="body">
        <header>
          <button className="burger" aria-label="打开菜单" onClick={() => setMenu(!menu)}>
            <PanelLeft size={19} />
          </button>
          <span className="crumb">
            <LayoutGrid size={16} />
            管理后台
            <ChevronRight size={13} />
            <b>{titles[page]}</b>
          </span>
          <span className="topDate">
            <CalendarDays size={15} />
            {new Date().toLocaleDateString('zh-CN', { month: 'long', day: 'numeric', weekday: 'short' })}
          </span>
        </header>
        <article
          key={page}
          data-panel={page}
          className={
            [
              'dispatch',
              'stock',
              'clerks',
              'stores',
              'returns',
              'localGifts',
              'shipments',
              'reconcile',
            ].includes(page)
              ? 'deskList'
              : ''
          }
        >
          {page === 'work' ? (
            <WorkDesk user={s.user} go={go} open={setEditor} rev={rev} />
          ) : page === 'stock' || page === 'shipments' || page === 'returns' || page === 'stats' ? (
            <Supply page={page} todayOnly={todayOnly} />
          ) : page === 'localGifts' ? (
            <LocalGifts />
          ) : page === 'earnings' ? (
            <Earnings />
          ) : page === 'profile' ? (
            <Profile
              user={s.user}
              logout={logout}
              rename={(name) => {
                const next = { ...s, user: { ...s.user, name } }
                keep(next)
                setS(next)
              }}
            />
          ) : page === 'reconcile' ? (
            <StoreReconciliation user={s.user} todayOnly={todayOnly} />
          ) : page === 'review' ? (
            <PointReview admin={s.user.role === 'ADMIN'} />
          ) : page === 'settlements' ? (
            <SettlementCenter />
          ) : page === 'dispatch' ? (
            <MerchantOrders today={todayOnly} />
          ) : page === 'merchants' ? (
            <MerchantAccounts />
          ) : page === 'orders' || page === 'verify' ? (
            <OrderList open={setEditor} rev={rev} verify={page === 'verify'} />
          ) : page === 'sale' || page === 'gifts' ? (
            <Products kind={page === 'sale' ? 'SALE' : 'GIFT'} rev={rev} open={setEditor} />
          ) : page === 'stores' ? (
            <Shops rev={rev} open={setEditor} user={s.user} />
          ) : page === 'content' ? (
            <HomeConfig rev={rev} done={done} />
          ) : page === 'clerks' ? (
            <Clerks rev={rev} open={setEditor} />
          ) : page === 'people' ? (
            <MemberBook rev={rev} open={setEditor} />
          ) : (
            <Rules rev={rev} done={done} />
          )}
        </article>
      </div>
      {allowed[s.user.role][0] === 'work' && !editor && (
        <div className="mobileDesk">
          {[...allowed[s.user.role].slice(0, 3), 'profile' as const].map((key) => {
            const Icon = menuIcons[key]
            return (
              <button key={key} className={page === key ? 'active' : ''} onClick={() => go(key)}>
                <Icon size={19} />
                {
                  (
                    {
                      work: '工作台',
                      verify: '核销',
                      dispatch: '发货',
                      reconcile: '对账',
                      stock: '库存',
                      earnings: '收益',
                      profile: '我的',
                    } as Partial<Record<Panel, string>>
                  )[key]
                }
              </button>
            )
          })}
          <button onClick={() => setMenu(true)}>
            <LayoutGrid size={19} />
            全部
          </button>
        </div>
      )}
      {editor && (
        <EditorPanel
          key={editor.page + editor.id}
          editor={editor}
          openOrder={(id) => setEditor({ page: 'order', id })}
          user={s.user}
          close={() => setEditor(null)}
          done={done}
          changed={() => setRev((revision) => revision + 1)}
        />
      )}
    </main>
  )
}
