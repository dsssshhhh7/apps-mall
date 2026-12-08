import { useState } from 'react'
import { useData } from './api'
import { Message } from './ui'
export function LedgerSource({
  member,
  reference,
  close,
  order,
}: {
  member: string
  reference: string
  close: () => void
  order?: (id: string) => void
}) {
  const [page, turn] = useState(0)
  const r = useData<{ reason: string; sources: { title: string; detail: string; orderId: string }[] }>(
    '/admin/members/' + member + '/ledger/source?ref=' + encodeURIComponent(reference) + '&page=' + page,
  )
  return (
    <section className="surface inset spacing">
      <div className="split">
        <h3>账单来源</h3>
        <button onClick={close}>收起</button>
      </div>
      <Message error={r.error} loaded={!!r.data} />
      {r.data && (
        <>
          <b>{r.data.reason}</b>
          {r.data.sources.map((s, i) => (
            <div className="timeline" key={i}>
              <b>{s.title}</b>
              <small>{s.detail}</small>
              {s.orderId &&
                (order ? (
                  <button className="link" onClick={() => order(s.orderId)}>
                    查看原单
                  </button>
                ) : (
                  <small>{s.orderId}</small>
                ))}
            </div>
          ))}
          {!r.data.sources.length && <small>该笔流水按登记依据入账</small>}
          {(page > 0 || r.data.sources.length === 40) && (
            <div className="pagination">
              <button disabled={!page} onClick={() => turn(page - 1)}>
                上一页
              </button>
              <button disabled={r.data.sources.length < 40} onClick={() => turn(page + 1)}>
                下一页
              </button>
            </div>
          )}
        </>
      )}
    </section>
  )
}
