import { useState } from 'react'
import { api, dateTime, useData } from './api'
import { Message, useSave } from './ui'
export function ReturnStock({ id }: { id: string }) {
  const [rev, refresh] = useState(0),
    [key, renew] = useState(() => crypto.randomUUID()),
    r = useData<{
      lines: { itemId: string; name: string; spec: string; units: number; received: number }[]
      receipts: { name: string; units: number; actor: string; receivedAt: number }[]
    }>('/admin/orders/' + id + '/stock-returns', rev)
  const a = useSave(() => {
    renew(crypto.randomUUID())
    refresh(rev + 1)
  })
  if (r.error) return <Message error={r.error} />
  if (!r.data?.lines.length) return null
  return (
    <section>
      <h3>退货收货入库</h3>
      {r.data.lines.map((l) => (
        <form
          className="tools"
          key={l.itemId}
          onSubmit={(e) => {
            e.preventDefault()
            const units = Number(new FormData(e.currentTarget).get('units'))
            a.save(() => api('/admin/orders/' + id + '/stock-returns', { itemId: l.itemId, units, key }))
          }}
        >
          <span>
            {l.name} · {l.spec}　已收 {l.received}/{l.units} 件
          </span>
          {l.units > l.received && (
            <>
              <input
                aria-label={'收回' + l.name + '件数'}
                required
                name="units"
                type="number"
                min={1}
                max={l.units - l.received}
                defaultValue={l.units - l.received}
              />
              <button className="primary" disabled={a.busy}>
                确认已收并入库
              </button>
            </>
          )}
        </form>
      ))}
      <Message error={a.error} />
      {r.data.receipts.map((s, i) => (
        <small key={i}>
          {dateTime(s.receivedAt)}　{s.actor} 收回 {s.name} × {s.units}
        </small>
      ))}
    </section>
  )
}
