import { useState } from 'react'
import { PackageCheck, Plus, Search, Truck, X } from 'lucide-react'
import { api, dateTime, labels, useData, type Line } from './api'
import { Cell, Field, Message, Table, useSave } from './ui'

type Row = { id: string; status: string; createdAt: number; receiver: string; tracking: string }
type Delivery = {
  order: Row
  phone: string
  address: string
  lines: Line[]
  kits: { itemId: string; contents: string }[]
}
function PackageEditor({ id, close, done }: { id: string; close: () => void; done: () => void }) {
  const r = useData<Delivery>('/merchant/orders/' + id),
    save = useSave(done)
  return (
    <div className="shade">
      <button className="mask" onClick={close} aria-label="关闭详情" />
      <section className="drawer" role="dialog" aria-label="发货详情">
        <header>
          <h2>发货详情</h2>
          <button aria-label="关闭" onClick={close}>
            <X size={16} />
          </button>
        </header>
        <article>
          <Message error={r.error} loaded={!!r.data} />
          {r.data && (
            <>
              <div className="split">
                <small>{id}</small>
                <b className={'pill state' + r.data.order.status}>{labels[r.data.order.status]}</b>
              </div>
              <div className="section">
                {r.data.lines.map((l) => (
                  <Cell
                    key={l.itemId}
                    image={l.image}
                    title={l.name}
                    sub={
                      l.spec +
                      '　× ' +
                      l.quantity +
                      '　' +
                      (r.data?.kits?.find((k) => k.itemId === l.itemId)?.contents || '')
                    }
                  />
                ))}
              </div>
              <dl>
                <dt>收件人</dt>
                <dd>
                  {r.data.order.receiver}　{r.data.phone}
                </dd>
                <dt>地址</dt>
                <dd>{r.data.address}</dd>
                {r.data.order.tracking && (
                  <>
                    <dt>物流</dt>
                    <dd>{r.data.order.tracking}</dd>
                  </>
                )}
              </dl>
              {r.data.order.status === 'PAID' && (
                <form
                  onSubmit={(e) => {
                    e.preventDefault()
                    const tracking = new FormData(e.currentTarget).get('tracking')
                    save.save(() => api('/merchant/orders/' + id + '/ship', { tracking }))
                  }}
                >
                  <Field label="快递公司和运单号">
                    <input required name="tracking" maxLength={120} placeholder="例如 顺丰速运 SF…" />
                  </Field>
                  <Message error={save.error} />
                  <button className="primary" disabled={save.busy}>
                    <Truck size={16} />
                    确认发货
                  </button>
                </form>
              )}
            </>
          )}
        </article>
      </section>
    </div>
  )
}
export function MerchantOrders({ today }: { today: boolean }) {
  const [status, setStatus] = useState(today ? 'TODAY' : 'PAID'),
    [q, query] = useState(''),
    [term, filter] = useState(''),
    [page, turn] = useState(0),
    [active, open] = useState(''),
    [ver, update] = useState(0)
  const r = useData<Row[]>(
    '/merchant/orders?status=' + status + '&q=' + encodeURIComponent(term) + '&page=' + page,
    ver,
  )
  return (
    <>
      <div className="split heading">
        <h1>商家发货</h1>
        <span className="pill">
          <PackageCheck size={14} />
          我的包裹
        </span>
      </div>
      <section className="surface">
        <form
          className="tools"
          onSubmit={(e) => {
            e.preventDefault()
            filter(q.trim())
            turn(0)
          }}
        >
          <select
            aria-label="发货状态"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value)
              turn(0)
            }}
          >
            {[
              ['PAID', '待发货'],
              ['SHIPPED', '已发货'],
              ['TODAY', '今日订单'],
              ['', '全部订单'],
            ].map(([v, t]) => (
              <option key={v} value={v}>
                {t}
              </option>
            ))}
          </select>
          <input
            type="search"
            aria-label="订单号、收件人或运单号"
            placeholder="订单号、收件人或运单号"
            value={q}
            onChange={(e) => query(e.target.value)}
          />
          <button>
            <Search size={15} />
            查询
          </button>
        </form>
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['订单号', '收件人', '状态', '下单时间', '操作']}
            rows={r.data.map((o) => ({
              key: o.id,
              cells: [
                o.id,
                o.receiver,
                <span className="pill">{labels[o.status]}</span>,
                dateTime(o.createdAt),
                <button className="link" onClick={() => open(o.id)}>
                  {o.status === 'PAID' ? '去发货' : '查看'}
                </button>,
              ],
            }))}
          />
        )}
        <div className="pagination">
          <button disabled={!page} onClick={() => turn(page - 1)}>
            上一页
          </button>
          <b>{page + 1}</b>
          <button disabled={(r.data?.length ?? 0) < 20} onClick={() => turn(page + 1)}>
            下一页
          </button>
        </div>
      </section>
      {active && (
        <PackageEditor
          id={active}
          close={() => open('')}
          done={() => {
            open('')
            update(ver + 1)
          }}
        />
      )}
    </>
  )
}
export function MerchantAccounts() {
  const [editing, set] = useState(false),
    [rev, update] = useState(0)
  const r = useData<{ id: string; name: string; login: string }[]>('/admin/merchants', rev),
    a = useSave(() => {
      set(false)
      update(rev + 1)
    })
  return (
    <>
      <div className="split heading">
        <h1>发货商家</h1>
        <button className="primary" onClick={() => set(true)}>
          <Plus size={16} />
          新建商家账号
        </button>
      </div>
      <div className="surface">
        <Message error={r.error} loaded={!!r.data} />
        {r.data && (
          <Table
            heads={['商家名称', '登录账号']}
            rows={r.data.map((m) => ({ key: m.id, cells: [m.name, m.login] }))}
          />
        )}
      </div>
      {editing && (
        <div className="shade">
          <button className="mask" onClick={() => set(false)} aria-label="关闭" />
          <section className="drawer" role="dialog" aria-label="新建商家账号">
            <header>
              <h2>新建商家账号</h2>
              <button onClick={() => set(false)} aria-label="关闭">
                <X size={16} />
              </button>
            </header>
            <article>
              <form
                onSubmit={(e) => {
                  e.preventDefault()
                  const f = Object.fromEntries(new FormData(e.currentTarget))
                  a.save(() => api('/admin/merchants', f))
                }}
              >
                <Field label="商家名称">
                  <input name="name" required maxLength={80} />
                </Field>
                <Field label="登录账号">
                  <input name="login" required maxLength={80} />
                </Field>
                <Field label="初始密码">
                  <input
                    name="password"
                    type="password"
                    autoComplete="new-password"
                    minLength={10}
                    maxLength={64}
                    required
                  />
                </Field>
                <Message error={a.error} />
                <button className="primary" disabled={a.busy}>
                  保存账号
                </button>
              </form>
            </article>
          </section>
        </div>
      )}
    </>
  )
}
