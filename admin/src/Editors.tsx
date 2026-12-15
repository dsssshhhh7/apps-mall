import { Fragment, useEffect, useState } from 'react'
import {
  api,
  session,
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
import { ReturnStock } from './ReturnStock'
import { LedgerSource } from './LedgerSource'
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
  merchantId: '',
  options: { styleCode: '', validDays: 0, certificateNo: '', certificateImage: '', packList: '' },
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
  const tiers = useData<{ tierYuan: number; multiple: number }[]>('/admin/rules')
  const merchants = useData<{ id: string; name: string }[]>('/admin/merchants')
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
            merchantId: f.method === 'SHIP' ? f.merchantId || null : null,
            options: { ...f.options, validDays: f.method === 'SHIP' ? 0 : f.options.validDays },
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
      <Field label="同款款号（多规格共用，可选）">
        <input
          maxLength={64}
          value={f.options.styleCode}
          onChange={(e) => update('options', { ...f.options, styleCode: e.target.value })}
        />
      </Field>
      <Field label="每套装箱清单（可选）">
        <textarea
          maxLength={1200}
          value={f.options.packList}
          onChange={(e) => update('options', { ...f.options, packList: e.target.value })}
          placeholder="每行填写商品、规格和每套件数"
        />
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
            {(tiers.data || [])
              .filter((t) => t.multiple > 0)
              .map((t) => t.tierYuan)
              .map((v) => (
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
      {f.method === 'SHIP' && (
        <Field label="发货商家">
          <select
            required={f.listed && (f.kind === 'GIFT' || Number(price) > 0)}
            value={f.merchantId}
            onChange={(e) => update('merchantId', e.target.value)}
          >
            <option value="">请选择发货商家</option>
            {merchants.data?.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name}
              </option>
            ))}
          </select>
        </Field>
      )}
      {f.method === 'SHIP' && merchants.data?.length === 0 && (
        <small>可下单的快递商品上架前，请在「发货商家」新建商家账号。</small>
      )}
      <Message error={merchants.error || tiers.error} />
      {f.method !== 'SHIP' && (
        <Field label="到店凭证有效天数（0 为长期）">
          <input
            type="number"
            min="0"
            max="3650"
            value={f.options.validDays}
            onChange={(e) => update('options', { ...f.options, validDays: Number(e.target.value) })}
          />
        </Field>
      )}
      <details className="section">
        <summary>注册或备案信息</summary>
        <Field label="注册或备案信息（可选）">
          <input
            maxLength={120}
            value={f.options.certificateNo}
            onChange={(e) => update('options', { ...f.options, certificateNo: e.target.value })}
          />
        </Field>
        <Upload
          label="资质凭证图片"
          value={f.options.certificateImage}
          onChange={(v) => update('options', { ...f.options, certificateImage: v })}
        />
      </details>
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
      api<{ item: Item; storeIds: string[]; merchantId: string; options: ItemForm['options'] }>(
        '/admin/items/' + id,
        undefined,
        ctl.signal,
      )
        .then((v) =>
          setInitial({ ...v.item, storeIds: v.storeIds, merchantId: v.merchantId, options: v.options }),
        )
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
          <Field key={k} label={k === 'longitude' ? '地图经度（GCJ-02）' : '地图纬度（GCJ-02）'}>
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
  const [partner, setPartner] = useState(false),
    user = session()!.user,
    shops = useData<Store[]>('/stores'),
    a = useSave(done)
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        const fields = new FormData(e.currentTarget)
        const memberLogin = fields.get('memberLogin')
        fields.delete('memberLogin')
        const staff = Object.fromEntries(fields)
        a.save(() => (partner ? api('/staff/partners', { memberLogin, staff }) : api('/admin/clerks', staff)))
      }}
    >
      {user.role === 'ADMIN' && (
        <Field label="岗位">
          <select
            value={partner ? 'partner' : 'clerk'}
            onChange={(e) => setPartner(e.target.value === 'partner')}
          >
            <option value="clerk">店员</option>
            <option value="partner">社区店合伙人</option>
          </select>
        </Field>
      )}
      {partner && (
        <Field label="对应商城会员账号">
          <input name="memberLogin" required placeholder="用于匹配该会员的本店分账" />
        </Field>
      )}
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
        <select required name="storeId" defaultValue={user.storeId || ''}>
          <option value="">选择门店</option>
          {shops.data
            ?.filter((s) => !user.storeId || user.storeId === s.id)
            .map((s) => (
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
function AssignMerchant({ id, lines, done }: { id: string; lines: OrderDetail['lines'] } & Done) {
  const merchants = useData<{ id: string; name: string }[]>('/admin/merchants')
  const a = useSave(done)
  return (
    <form
      className="section"
      onSubmit={(e) => {
        e.preventDefault()
        const form = new FormData(e.currentTarget)
        a.save(() =>
          api('/admin/orders/' + id + '/actions', {
            action: 'assign-merchant',
            value: form.get('itemId'),
            merchantId: form.get('merchantId'),
          }),
        )
      }}
    >
      <h3>分派历史待发商品</h3>
      <Field label="待分派商品">
        <select required name="itemId">
          {lines.map((line) => (
            <option key={line.itemId} value={line.itemId}>
              {line.name} · {line.spec}
            </option>
          ))}
        </select>
      </Field>
      <Field label="发货商家">
        <select required name="merchantId" defaultValue="">
          <option value="">请选择发货商家</option>
          {merchants.data?.map((merchant) => (
            <option key={merchant.id} value={merchant.id}>
              {merchant.name}
            </option>
          ))}
        </select>
      </Field>
      <Message error={merchants.error} loaded={!!merchants.data} />
      {merchants.data?.length ? (
        <Save error={a.error} busy={a.busy} label="分派给商家" />
      ) : merchants.data ? (
        <small>请先在「发货商家」新建商家账号。</small>
      ) : null}
    </form>
  )
}

export function OrderEditor({
  id,
  user,
  done,
  changed,
  code,
}: { id: string; user: Identity; code?: string; changed: () => void } & Done) {
  const [revision, reload] = useState(0),
    result = useData<OrderDetail>('/admin/orders/' + id, revision),
    a = useSave(done)
  if (!result.data) return <Message error={result.error} loaded={false} />
  const { order: o, lines, events } = result.data,
    unassigned = lines.filter((line) => result.data?.unassignedItemIds?.includes(line.itemId)),
    action =
      user.storeId && o.status === 'WAIT_VERIFY'
        ? 'verify'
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
          <Cell
            key={l.itemId}
            title={l.name}
            image={l.image}
            sub={
              l.spec +
              '　× ' +
              l.quantity +
              '　' +
              (result.data?.kits?.find((k) => k.itemId === l.itemId)?.contents || '')
            }
          />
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
        {result.data.parcels?.map((p) => (
          <Fragment key={p.merchantId}>
            <dt>{p.merchantName}</dt>
            <dd>{p.tracking || (p.merchantId === 'HQ' ? '待分派' : '待发货')}</dd>
          </Fragment>
        ))}
        {!result.data.parcels?.length && o.tracking && (
          <>
            <dt>物流</dt>
            <dd>{o.tracking}</dd>
          </>
        )}
        {o.eligibleAt && (
          <>
            <dt>退单截止（北京时间）</dt>
            <dd>{o.refundUntil && dateTime(o.refundUntil)}</dd>
            <dt>所属营业日分红时间</dt>
            <dd>{dateTime(o.eligibleAt)}</dd>
          </>
        )}
      </dl>
      {unassigned.length > 0 && (
        <AssignMerchant
          id={id}
          lines={unassigned}
          done={() => {
            changed()
            reload((value) => value + 1)
          }}
        />
      )}
      {!!result.data.refunds?.length && (
        <>
          <h3>退单明细</h3>
          {result.data.refunds.map((r) => (
            <div className="timeline" key={r.id}>
              {r.completedAt ? '已退' : '申请中'}　¥{(r.amountFen / 100).toFixed(2)}
              <small>{dateTime(r.requestedAt)}</small>
            </div>
          ))}
        </>
      )}
      {user.role === 'ADMIN' && (result.data.refunds.length > 0 || o.status === 'REFUNDED') && (
        <ReturnStock id={id} />
      )}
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
          {action === 'verify' && (
            <Field label="会员出示的核销码">
              <input required name="value" maxLength={120} defaultValue={code} />
            </Field>
          )}
          <Save {...a} label={action === 'verify' ? '确认核销' : '处理本次退款'} />
        </form>
      )}
    </>
  )
}
export function WalletEditor({
  id,
  done,
  admin,
  openOrder,
}: { id: string; admin: boolean; openOrder: (id: string) => void } & Done) {
  const [page, turn] = useState(0),
    [reference, trace] = useState('')
  const result = useData<Wallet>('/admin/members/' + id + '/wallet?page=' + page),
    a = useSave(done)
  const [requestKey] = useState(() => crypto.randomUUID())
  if (!result.data) return <Message error={result.error} loaded={false} />
  const w = result.data
  const correctable = [
    ...w.entries
      .filter(
        (e) =>
          e.referenceId.startsWith('grant:') ||
          e.referenceId.startsWith('opening:') ||
          e.referenceId === 'local-opening',
      )
      .map((e) => ({ ref: e.referenceId, points: e.changePoints, reason: e.reason, at: e.createdAt })),
    ...w.incomes
      .filter(
        (e) =>
          (e.kind === 'MANAGEMENT' || e.kind === 'SALES') &&
          e.gross === e.redeemable &&
          e.gross > 0 &&
          e.channelTenths === 0 &&
          e.reservedTenths === 0,
      )
      .map((e) => ({ ref: e.referenceId, points: e.redeemable, reason: e.reason, at: e.dueAt })),
  ]
  return (
    <>
      <div className="balance">
        <small>可兑换积分</small>
        <strong>{w.balance.toLocaleString()}</strong>
      </div>
      <dl>
        <dt>有效套餐累计上限</dt>
        <dd>{w.capPoints.toLocaleString()} 分</dd>
        <dt>50% 渠道记录</dt>
        <dd>{(w.totals.channelTenths / 10).toLocaleString()} 分</dd>
        <dt>20% 留存记录</dt>
        <dd>{(w.totals.reservedTenths / 10).toLocaleString()} 分</dd>
        <dt>累计已分 / 剩余额度</dt>
        <dd>
          {w.totals.distributed.toLocaleString()} /{' '}
          {Math.max(0, w.capPoints - w.totals.distributed).toLocaleString()} 分
        </dd>
      </dl>
      {w.incomes.length > 0 && (
        <>
          <h3>分红与收益</h3>
          {w.incomes.map((x) => (
            <div className="timeline" key={x.referenceId}>
              <button className="link" onClick={() => trace(x.referenceId)}>
                {x.reason} · {x.gross} 分
              </button>
              <small>
                {dateTime(x.dueAt)}　可兑换 +{x.redeemable}
              </small>
            </div>
          ))}
        </>
      )}
      {reference && (
        <LedgerSource
          key={reference}
          member={id}
          reference={reference}
          close={() => trace('')}
          order={admin ? openOrder : undefined}
        />
      )}
      <h3>积分明细</h3>
      {w.entries.map((e) => (
        <div className="timeline" key={e.referenceId}>
          <button className="link" onClick={() => trace(e.referenceId)}>
            {e.reason}
          </button>
          　
          <b>
            {e.changePoints > 0 ? '+' : ''}
            {e.changePoints}
          </b>
          <small>
            {dateTime(e.createdAt)} · 余额 {e.balance}
          </small>
        </div>
      ))}
      {(page > 0 || Math.max(w.entries.length, w.incomes.length) === 100) && (
        <div className="pagination">
          <button disabled={!page} onClick={() => turn(page - 1)}>
            上一页
          </button>
          <button
            disabled={Math.max(w.entries.length, w.incomes.length) < 100}
            onClick={() => turn(page + 1)}
          >
            下一页
          </button>
        </div>
      )}
      {admin && (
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
          <h3>登记期初或差错补分</h3>
          <Field label="增加积分">
            <input required name="points" type="number" min="1" max="1000000" />
          </Field>
          <Field label="入账依据">
            <input required name="reason" maxLength={80} />
          </Field>
          <Save {...a} label="确认入账" />
        </form>
      )}
      {correctable.length > 0 && (
        <form
          className="section"
          onSubmit={(e) => {
            e.preventDefault()
            const f = Object.fromEntries(new FormData(e.currentTarget))
            a.save(() => api('/admin/point-review', { ...f, memberId: id }))
          }}
        >
          <h3>申请冲正</h3>
          <Field label="原积分流水">
            <select required name="referenceId">
              {correctable.map((e) => (
                <option key={e.ref} value={e.ref}>
                  {dateTime(e.at)} · {e.reason} · {e.points} 分 · {e.ref.slice(-12)}
                </option>
              ))}
            </select>
          </Field>
          <Field label="冲正原因">
            <input required name="reason" maxLength={80} />
          </Field>
          <Save {...a} label="提交复核" />
        </form>
      )}
    </>
  )
}
export function EditorPanel({
  openOrder,
  editor,
  user,
  close,
  done,
  changed,
}: {
  openOrder: (id: string) => void
  editor: Editor
  user: Identity
  close: () => void
  done: () => void
  changed: () => void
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
                clerk: '新建门店账号',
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
            <OrderEditor id={editor.id!} user={user} done={done} changed={changed} code={editor.code} />
          ) : editor.page === 'wallet' ? (
            <WalletEditor id={editor.id!} done={done} admin={user.role === 'ADMIN'} openOrder={openOrder} />
          ) : (
            <ClerkEditor done={done} />
          )}
        </article>
      </section>
    </div>
  )
}
