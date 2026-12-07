import { useEffect, useState } from 'react'
import {
  api,
  useData,
  type Item,
  type Store,
  type Kind,
  type Method,
  type OrderDetail,
  type Editor,
  type Identity,
  type Wallet,
  amount,
  dateTime,
  labels,
  delivery,
} from './api'
import { Field, Upload, Message, useSave, Cell } from './ui'
interface Done {
  done: () => void
}
function Save({ error, busy, label = '保存' }: { error: string; busy: boolean; label?: string }) {
  return (
    <>
      <Message error={error} />
      <button className="primary" disabled={busy}>
        {busy ? '处理中…' : label}
      </button>
    </>
  )
}
const blankItem = (kind: Kind) => ({
  kind,
  name: '',
  spec: '',
  image: '',
  description: '',
  priceFen: 0,
  points: 0,
  stock: 0,
  method: 'SHIP' as Method,
  listed: false,
  tierYuan: 0,
  storeIds: [] as string[],
})
type ItemForm = ReturnType<typeof blankItem>
function ProductForm({
  initial,
  stores,
  id,
  done,
}: { initial: ItemForm; stores: Store[]; id?: string } & Done) {
  const [f, set] = useState(initial),
    [price, setPrice] = useState(String(initial.priceFen / 100)),
    a = useSave(done)
  function update<K extends keyof ItemForm>(key: K, v: ItemForm[K]) {
    set((p) => ({ ...p, [key]: v }))
  }
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        a.save(() =>
          api('/admin/items' + (id ? '/' + id : ''), {
            ...f,
            priceFen: Math.round(Number(price) * 100),
            expectedStock: id ? initial.stock : null,
          }),
        )
      }}
    >
      <Field label="名称">
        <input required maxLength={80} value={f.name} onChange={(e) => update('name', e.target.value)} />
      </Field>
      <Field label="规格">
        <input required maxLength={80} value={f.spec} onChange={(e) => update('spec', e.target.value)} />
      </Field>
      <Upload label="商品图片" value={f.image} onChange={(v) => update('image', v)} />
      <Field label="介绍">
        <textarea
          maxLength={1000}
          value={f.description}
          onChange={(e) => update('description', e.target.value)}
        />
      </Field>
      <div className="pair">
        {f.kind === 'SALE' ? (
          <Field label="售价（元，0 为仅展示）">
            <input
              required
              type="number"
              min="0"
              max="100000"
              step=".01"
              value={price}
              onChange={(e) => setPrice(e.target.value)}
            />
          </Field>
        ) : (
          <Field label="兑换积分">
            <input
              required
              type="number"
              min="1"
              value={f.points}
              onChange={(e) => update('points', Number(e.target.value))}
            />
          </Field>
        )}
        <Field label="可售库存">
          <input
            required
            type="number"
            min="0"
            max="9999999"
            value={f.stock}
            onChange={(e) => update('stock', Number(e.target.value))}
          />
        </Field>
      </div>
      {f.kind === 'SALE' ? (
        <Field label="对应套餐">
          <select value={f.tierYuan} onChange={(e) => update('tierYuan', Number(e.target.value))}>
            <option value="0">普通商品</option>
            {[998, 2998, 4998, 14998, 29998].map((v) => (
              <option key={v}>{v}</option>
            ))}
          </select>
        </Field>
      ) : (
        <>
          <Field label="领取方式">
            <select
              value={f.method}
              onChange={(e) => {
                const method = e.target.value as Method
                set({ ...f, method, storeIds: method === 'SHIP' ? [] : f.storeIds })
              }}
            >
              {Object.entries(delivery).map(([k, v]) => (
                <option value={k} key={k}>
                  {v}
                </option>
              ))}
            </select>
          </Field>
          {f.method !== 'SHIP' && (
            <fieldset>
              <legend>适用门店</legend>
              {stores.map((s) => (
                <label className="check" key={s.id}>
                  <input
                    type="checkbox"
                    checked={f.storeIds.includes(s.id)}
                    onChange={(e) =>
                      update(
                        'storeIds',
                        e.target.checked ? [...f.storeIds, s.id] : f.storeIds.filter((id) => s.id !== id),
                      )
                    }
                  />
                  {s.city} · {s.name}
                </label>
              ))}
            </fieldset>
          )}
        </>
      )}
      <label className="check">
        <input type="checkbox" checked={f.listed} onChange={(e) => update('listed', e.target.checked)} />
        上架展示
      </label>
      <Save {...a} />
    </form>
  )
}
export function ProductEditor({ id, kind, done }: { id?: string; kind: Kind } & Done) {
  const shops = useData<Store[]>('/stores')
  const [initial, setInitial] = useState<ItemForm | null>(id ? null : blankItem(kind)),
    [err, errSet] = useState('')
  useEffect(() => {
    if (id) {
      const ctl = new AbortController()
      api<{ item: Item; storeIds: string[] }>('/admin/items/' + id, undefined, ctl.signal)
        .then((v) => setInitial({ ...v.item, storeIds: v.storeIds }))
        .catch((e) => {
          if (!ctl.signal.aborted) errSet(e.message)
        })
      return () => ctl.abort()
    }
  }, [id])
  if (!initial || !shops.data) return <Message error={err || shops.error} loaded={false} />
  return <ProductForm stores={shops.data} initial={initial} id={id} done={done} />
}
export function StoreEditor({ id, done }: { id?: string } & Done) {
  const shops = useData<Store[]>('/stores')
  if (!shops.data) return <Message error={shops.error} loaded={false} />
  const s = shops.data.find((s) => s.id === id)
  return (
    <StoreForm
      initial={
        s || {
          id: '',
          name: '',
          city: '',
          address: '',
          hours: '09:00–18:00',
          latitude: 0,
          longitude: 0,
          image: '',
        }
      }
      done={done}
    />
  )
}
function StoreForm({ initial, done }: { initial: Store } & Done) {
  const [f, set] = useState(initial),
    a = useSave(done)
  const fields = [
    ['name', '门店名称'],
    ['city', '城市'],
    ['address', '详细地址'],
    ['hours', '营业时间'],
  ] as const
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        a.save(() => api('/admin/stores' + (f.id ? '/' + f.id : ''), f))
      }}
    >
      {fields.map(([k, l]) => (
        <Field label={l} key={k}>
          <input required value={f[k]} onChange={(e) => set({ ...f, [k]: e.target.value })} />
        </Field>
      ))}
      <div className="pair">
        {(['longitude', 'latitude'] as const).map((k) => (
          <Field key={k} label={k === 'longitude' ? '地图经度' : '地图纬度'}>
            <input
              required
              type="number"
              step="any"
              min={k === 'latitude' ? -90 : -180}
              max={k === 'latitude' ? 90 : 180}
              value={f[k]}
              onChange={(e) => set({ ...f, [k]: Number(e.target.value) })}
            />
          </Field>
        ))}
      </div>
      <Upload label="门店照片" value={f.image} onChange={(image) => set({ ...f, image })} />
      <Save {...a} />
    </form>
  )
}
export function ClerkEditor({ done }: Done) {
  const shops = useData<Store[]>('/stores'),
    a = useSave(done)
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        const fields = new FormData(e.currentTarget)
        a.save(() => api('/admin/clerks', Object.fromEntries(fields)))
      }}
    >
      {['账号', '姓名', '密码'].map((l, i) => (
        <Field label={l} key={l}>
          <input
            required
            type={i === 2 ? 'password' : 'text'}
            minLength={i === 2 ? 10 : 1}
            name={['login', 'name', 'password'][i]}
          />
        </Field>
      ))}
      <Field label="所属门店">
        <select required name="storeId">
          <option value="">选择门店</option>
          {shops.data?.map((s) => (
            <option value={s.id} key={s.id}>
              {s.name}
            </option>
          ))}
        </select>
      </Field>
      <Message error={shops.error} />
      <Save {...a} />
    </form>
  )
}
export function OrderEditor({ id, user, done }: { id: string; user: Identity } & Done) {
  const result = useData<OrderDetail>('/admin/orders/' + id),
    a = useSave(done)
  if (!result.data) return <Message error={result.error} loaded={false} />
  const { order: o, lines, events } = result.data,
    action =
      user.role === 'CLERK' && o.status === 'WAIT_VERIFY'
        ? 'verify'
        : user.role === 'ADMIN' && o.status === 'PAID'
          ? 'ship'
          : user.role === 'ADMIN' && ['REFUND_REQUESTED', 'REFUNDING'].includes(o.status)
            ? 'refund'
            : ''
  return (
    <>
      <div className="split">
        <small>{id}</small>
        <b className="pill">{labels[o.status]}</b>
      </div>
      <div className="section">
        {lines.map((l) => (
          <Cell key={l.itemId} title={l.name} image={l.image} sub={l.spec + '　× ' + l.quantity} />
        ))}
      </div>
      <dl>
        <dt>订单金额 / 积分</dt>
        <dd>{amount(o)}</dd>
        <dt>领取方式</dt>
        <dd>{delivery[o.method]}</dd>
        {o.storeName ? (
          <>
            <dt>履约门店</dt>
            <dd>{o.storeName}</dd>
          </>
        ) : (
          <>
            <dt>收件人</dt>
            <dd>
              {o.receiver}　{o.phone}
            </dd>
            <dt>收货地址</dt>
            <dd>{o.address}</dd>
          </>
        )}
        {o.tracking && (
          <>
            <dt>物流</dt>
            <dd>{o.tracking}</dd>
          </>
        )}
        {o.eligibleAt && (
          <>
            <dt>付款满 24 小时</dt>
            <dd>{dateTime(o.eligibleAt)}</dd>
          </>
        )}
      </dl>
      <h3>订单进度</h3>
      {events.map((e, i) => (
        <p className="timeline" key={i}>
          {dateTime(e.occurredAt)}　{labels[e.status]} · {e.actor}
        </p>
      ))}
      {action && (
        <form
          className="section"
          onSubmit={(e) => {
            e.preventDefault()
            const value = new FormData(e.currentTarget).get('value')
            a.save(() => api('/admin/orders/' + id + '/actions', { action, value }))
          }}
        >
          {action !== 'refund' && (
            <Field label={action === 'verify' ? '会员出示的核销码' : '快递公司和运单号'}>
              <input required name="value" maxLength={120} />
            </Field>
          )}
          <Save
            {...a}
            label={action === 'ship' ? '确认发货' : action === 'verify' ? '确认核销' : '处理整单退款'}
          />
        </form>
      )}
    </>
  )
}
export function WalletEditor({ id, done }: { id: string } & Done) {
  const result = useData<Wallet>('/admin/members/' + id + '/wallet'),
    a = useSave(done)
  const [requestKey] = useState(() => crypto.randomUUID())
  if (!result.data) return <Message error={result.error} loaded={false} />
  const w = result.data
  return (
    <>
      <div className="balance">
        <small>可兑换积分</small>
        <strong>{w.balance.toLocaleString()}</strong>
      </div>
      <dl>
        <dt>有效套餐累计上限</dt>
        <dd>{w.capPoints.toLocaleString()} 分</dd>
      </dl>
      <h3>积分明细</h3>
      {w.entries.map((e) => (
        <div className="timeline" key={e.referenceId}>
          {e.reason}　
          <b>
            {e.changePoints > 0 ? '+' : ''}
            {e.changePoints}
          </b>
          <small>
            {dateTime(e.createdAt)} · 余额 {e.balance}
          </small>
        </div>
      ))}
      <form
        className="section"
        onSubmit={(e) => {
          e.preventDefault()
          const f = new FormData(e.currentTarget)
          a.save(() =>
            api('/admin/members/' + id + '/points', {
              points: Number(f.get('points')),
              reason: f.get('reason'),
              requestKey,
            }),
          )
        }}
      >
        <h3>登记可兑换积分</h3>
        <Field label="增加积分">
          <input required name="points" type="number" min="1" max="1000000" />
        </Field>
        <Field label="入账依据">
          <input required name="reason" maxLength={80} />
        </Field>
        <Save {...a} label="确认入账" />
      </form>
    </>
  )
}
export function EditorPanel({
  editor,
  user,
  close,
  done,
}: {
  editor: Editor
  user: Identity
  close: () => void
  done: () => void
}) {
  useEffect(() => {
    const fn = (e: KeyboardEvent) => {
      if (e.key === 'Escape') close()
    }
    window.addEventListener('keydown', fn)
    return () => window.removeEventListener('keydown', fn)
  }, [close])
  return (
    <div className="shade">
      <button className="mask" aria-label="关闭" onClick={close} />
      <section className="drawer" role="dialog">
        <header>
          <h2>
            {
              {
                product: editor.id ? '编辑商品' : '新增商品',
                store: editor.id ? '编辑门店' : '新增门店',
                order: '订单详情',
                wallet: '会员账本',
                clerk: '新建店员',
              }[editor.page]
            }
          </h2>
          <button onClick={close}>关闭</button>
        </header>
        <article>
          {editor.page === 'product' ? (
            <ProductEditor kind={editor.kind!} id={editor.id} done={done} />
          ) : editor.page === 'store' ? (
            <StoreEditor id={editor.id} done={done} />
          ) : editor.page === 'order' ? (
            <OrderEditor id={editor.id!} user={user} done={done} />
          ) : editor.page === 'wallet' ? (
            <WalletEditor id={editor.id!} done={done} />
          ) : (
            <ClerkEditor done={done} />
          )}
        </article>
      </section>
    </div>
  )
}
