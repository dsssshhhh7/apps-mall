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
import './styles.css'

type Panel = 'orders' | 'sale' | 'gifts' | 'content' | 'stores' | 'verify' | 'people' | 'clerks' | 'rules'
const sections: [string, [Panel, string][]][] = [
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
      ['clerks', '店员账号'],
    ],
  ],
  [
    '会员与规则',
    [
      ['people', '会员账本'],
      ['rules', '规则草案'],
    ],
  ],
]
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
    [pg, setPg] = useState(0)
  const result = useData<OrderSummary[]>(
    '/admin/orders?status=' +
      status +
      '&q=' +
      encodeURIComponent(filter) +
      '&page=' +
      pg +
      (verify ? '&pickup=true' : ''),
    rev,
  )
  const changeStatus = (v: string) => {
    setStatus(v)
    setPg(0)
  }
  return (
    <>
      <Header title={verify ? '门店核销' : '订单管理'} />
      <div className="surface">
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
          <select value={status} onChange={(e) => changeStatus(e.target.value)}>
            <option value="">全部状态</option>
            {(verify ? ['WAIT_VERIFY', 'DONE', 'CANCELED'] : statusKeys).map((k) => (
              <option value={k} key={k}>
                {labels[k]}
              </option>
            ))}
          </select>
          <button>查询</button>
        </form>
        <Message error={result.error} loaded={!!result.data} />
        {result.data && (
          <>
            <Table
              heads={['商品 / 订单号', '会员', '金额 / 积分', '领取方式', '状态', '操作']}
              rows={result.data.map((o) => ({
                key: o.id,
                cells: [
                  <Cell image={o.image} title={o.itemName} sub={o.id} />,
                  o.memberName,
                  <b>{amount(o)}</b>,
                  o.storeName || delivery[o.method],
                  <span className="pill">{labels[o.status]}</span>,
                  act('查看', () => open({ page: 'order', id: o.id })),
                ],
              }))}
            />
            <Pages pg={pg} set={setPg} more={result.data.length === 30} />
          </>
        )}
      </div>
    </>
  )
}
function Products({ kind, open, rev }: { kind: Kind } & ListProps) {
  const [q, setQ] = useState(''),
    res = useData<Item[]>('/admin/items?kind=' + kind, rev)
  return (
    <>
      <Header
        title={kind === 'SALE' ? '自营商品' : '兑换项目'}
        button={kind === 'SALE' ? '新增商品' : '新增兑换项目'}
        onClick={() => open({ page: 'product', kind })}
      />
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
            heads={['门店', '地址', '营业时间', '操作']}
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
interface MemberRow {
  id: string
  name: string
  points: number
  createdAt: number
}
function People({ open, rev }: ListProps) {
  const [q, setQ] = useState(''),
    [filter, setFilter] = useState(''),
    [pg, setPg] = useState(0)
  const r = useData<MemberRow[]>('/admin/members?q=' + encodeURIComponent(filter) + '&page=' + pg, rev)
  return (
    <>
      <Header title="会员账本" />
      <div className="surface">
        <form
          className="tools"
          onSubmit={(e) => {
            e.preventDefault()
            setPg(0)
            setFilter(q)
          }}
        >
          <input
            type="search"
            value={q}
            placeholder="查会员姓名或编号"
            onChange={(e) => setQ(e.target.value)}
          />
          <button>查询</button>
        </form>
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <>
            <Table
              heads={['会员', '可兑换积分', '加入时间', '操作']}
              rows={r.data.map((m) => ({
                key: m.id,
                cells: [
                  <Cell title={m.name} sub={m.id} />,
                  <b>{m.points}</b>,
                  dateTime(m.createdAt),
                  act('查账', () => open({ page: 'wallet', id: m.id })),
                ],
              }))}
            />
            <Pages pg={pg} set={setPg} more={r.data.length === 30} />
          </>
        )}
      </div>
    </>
  )
}
function Clerks({ open, rev }: ListProps) {
  const r = useData<{ login: string; name: string; store: string }[]>('/admin/clerks', rev)
  return (
    <>
      <Header title="店员账号" button="新建店员" onClick={() => open({ page: 'clerk' })} />
      <div className="surface">
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['账号', '姓名', '所属门店']}
            rows={r.data.map((c) => ({ key: c.login, cells: [c.login, c.name, c.store] }))}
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
  draftMultiple: number
  share: number
}
function Rules({ rev, done }: { rev: number } & Done) {
  const r = useData<Rule[]>('/admin/rules', rev),
    [editing, set] = useState<Rule | null>(null),
    a = useSave(() => {
      set(null)
      done()
    })
  return (
    <>
      <Header title="规则草案" />
      <div className="surface inset">
        <h2>套餐与分红池</h2>
        <p>
          付款满 24 小时且未退单后计入有效订单。998 元档一份上限 4,990 分，两份 9,980
          分，分满停止，复购追加额度。
        </p>
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['套餐', '原表倍数', '单份上限（积分）', '池占比', '倍数草案', '操作']}
            rows={r.data.map((x) => ({
              key: String(x.tierYuan),
              cells: [
                x.tierYuan + ' 元',
                x.multiple,
                x.tierYuan * x.multiple,
                x.share + '%',
                x.draftMultiple,
                act('编辑草案', () => set({ ...x })),
              ],
            }))}
          />
        )}
        {editing && (
          <form
            className="tools"
            onSubmit={(e) => {
              e.preventDefault()
              a.save(() => api('/admin/rules/' + editing.tierYuan, { multiple: editing.draftMultiple }))
            }}
          >
            <label>
              {editing.tierYuan} 元档草案　
              <input
                type="number"
                required
                min="1"
                max="100"
                value={editing.draftMultiple}
                onChange={(e) => set({ ...editing, draftMultiple: Number(e.target.value) })}
              />
            </label>
            <button className="primary" disabled={a.busy}>
              保存草案
            </button>
            <Message error={a.error} />
          </form>
        )}
        <p className="hint">
          其他档位上限按原表试算。草案只供核对，单日池内个人份额和资金来源需用业务样账确认。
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
      <form className="surface" onSubmit={submit}>
        <div className="brand">
          <Mark />
          奇奥商城
        </div>
        <h1>管理后台</h1>
        <Field label="账号">
          <input required name="login" autoComplete="username" autoFocus />
        </Field>
        <Field label="密码">
          <input required name="password" type="password" autoComplete="current-password" />
        </Field>
        <Message error={a.error} />
        <button disabled={a.busy} className="primary">
          登录
        </button>
      </form>
    </main>
  )
}
export default function App() {
  const [s, setS] = useState(session),
    [page, setPage] = useState<Panel>(() => (session()?.user.role === 'CLERK' ? 'verify' : 'orders')),
    [editor, setEditor] = useState<Editor | null>(null),
    [rev, setRev] = useState(0),
    [menu, setMenu] = useState(false)
  const logout = () => {
    keep(null)
    setS(null)
    setEditor(null)
  }
  useEffect(() => {
    window.addEventListener('qiao.logout', logout)
    return () => window.removeEventListener('qiao.logout', logout)
  }, [])
  if (!s)
    return (
      <Login
        onLogin={(v) => {
          setS(v)
          setPage(v.user.role === 'CLERK' ? 'verify' : 'orders')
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
          <Mark />
          奇奥商城
        </div>
        <nav>
          {sections.map(([group, items]) => {
            const allowed = items.filter(
              ([key]) => s.user.role === 'ADMIN' || ['stores', 'verify'].includes(key),
            )
            return allowed.length ? (
              <section key={group}>
                <small>{group}</small>
                {allowed.map(([key, title]) => (
                  <button
                    key={key}
                    className={page === key ? 'on' : ''}
                    onClick={() => {
                      setPage(key)
                      setMenu(false)
                      setEditor(null)
                    }}
                  >
                    {title}
                  </button>
                ))}
              </section>
            ) : null
          })}
        </nav>
        <small className="identity">
          {s.user.name} · {s.user.role === 'ADMIN' ? '总部运营' : '门店店员'}
        </small>
      </aside>
      <div className="body">
        <header>
          <button className="burger" onClick={() => setMenu(!menu)}>
            菜单
          </button>
          <span>管理后台　/　{titles[page]}</span>
          <button
            onClick={async () => {
              try {
                await api('/auth/logout', {})
              } finally {
                logout()
              }
            }}
          >
            退出登录
          </button>
        </header>
        <article key={page}>
          {page === 'orders' || page === 'verify' ? (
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
            <People rev={rev} open={setEditor} />
          ) : (
            <Rules rev={rev} done={done} />
          )}
        </article>
      </div>
      {editor && (
        <EditorPanel
          key={editor.page + editor.id}
          editor={editor}
          user={s.user}
          close={() => setEditor(null)}
          done={done}
        />
      )}
    </main>
  )
}
