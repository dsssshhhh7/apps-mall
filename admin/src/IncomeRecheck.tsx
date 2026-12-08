import { useState } from 'react'
import { api, dateTime, useData, yuan } from './api'
import { Field, Message, Table, useSave } from './ui'

interface Case {
  orders: { orderId: string; beforeFen: number; netFen: number; status: string }[]
  management: { startDay: string; endDay: string; assessedFen: number; basisFen: number } | null
  history: {
    state: string
    oldPoints: number
    newPoints: number
    reason: string
    actor: string
    atTime: number
  }[]
}

export function IncomeRecheck({
  id,
  kind,
  points,
  held,
  close,
  done,
}: {
  id: string
  kind: string
  points: number
  held: boolean
  close: () => void
  done: () => void
}) {
  const path = '/admin/settlements/' + id + '/recheck'
  const result = useData<Case>(path)
  const [key] = useState(() => crypto.randomUUID())
  const [cancelSelected, selectCancel] = useState(false)
  const a = useSave(done)
  const sales = kind === 'SALES'
  const cancel = sales || cancelSelected

  return (
    <div className="shade">
      <button className="mask" aria-label="关闭复核" onClick={close} />
      <section className="drawer" role="dialog" aria-label="收益复核">
        <header>
          <h2>收益复核</h2>
          <button onClick={close}>关闭</button>
        </header>
        <article>
          <Message error={result.error} loaded={!!result.data} />
          {result.data && (
            <>
              <Table
                heads={['原订单', '上次净额', '当前净额']}
                rows={result.data.orders.map((o) => ({
                  key: o.orderId,
                  cells: [
                    o.orderId,
                    yuan(o.beforeFen),
                    ['PAID', 'SHIPPED', 'DONE'].includes(o.status) ? yuan(o.netFen) : '退款或作废',
                  ],
                }))}
              />
              {held && (
                <form
                  className="section"
                  onSubmit={(e) => {
                    e.preventDefault()
                    const f = new FormData(e.currentTarget)
                    a.save(() =>
                      api(path, {
                        key,
                        cancel,
                        reason: f.get('reason'),
                        points: cancel || result.data?.management ? null : Number(f.get('points')),
                        basisFen: f.has('basis') ? Math.round(Number(f.get('basis')) * 100) : null,
                        assessedFen: f.get('assessed') ? Math.round(Number(f.get('assessed')) * 100) : null,
                      }),
                    )
                  }}
                >
                  {sales ? (
                    <p className="hint">撤销原记录后，可按该营业日的已核算提成和订单来源重新登记。</p>
                  ) : (
                    <Field label="处理方式">
                      <select
                        value={cancel ? 'VOID' : 'RECHECK'}
                        onChange={(e) => selectCancel(e.target.value === 'VOID')}
                      >
                        <option value="RECHECK">按仍有效的订单重新核定</option>
                        <option value="VOID">撤销发放</option>
                      </select>
                    </Field>
                  )}
                  {!cancel &&
                    (result.data.management ? (
                      <>
                        <Field label="重新核定考核业绩（元，留空按当前净额）">
                          <input type="number" name="assessed" min="0" step=".01" />
                        </Field>
                        <Field label="重新核定计提基数（元）">
                          <input
                            type="number"
                            name="basis"
                            required
                            min=".01"
                            step=".01"
                            defaultValue={result.data.management.basisFen / 100}
                          />
                        </Field>
                      </>
                    ) : (
                      <Field label="重新核定可兑换积分">
                        <input
                          name="points"
                          required
                          type="number"
                          defaultValue={points}
                          min={1}
                          max={1000000}
                        />
                      </Field>
                    ))}
                  <Field label="复核说明">
                    <input required name="reason" maxLength={80} />
                  </Field>
                  <Message error={a.error} />
                  <button disabled={a.busy} className="primary">
                    {cancel ? '确认撤销' : '确认重新核定'}
                  </button>
                </form>
              )}
              <h3>复核记录</h3>
              {result.data.history.length ? (
                result.data.history.map((v, i) => (
                  <p className="timeline" key={i}>
                    {v.oldPoints} → {v.newPoints} 分　{v.reason}
                    <small>
                      {v.actor}　{dateTime(v.atTime)}
                    </small>
                  </p>
                ))
              ) : (
                <p className="hint">暂无复核记录</p>
              )}
            </>
          )}
        </article>
      </section>
    </div>
  )
}
