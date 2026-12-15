import { useState } from 'react'
import { ArrowDownToLine } from 'lucide-react'
import { dateTime, session, useData, type Identity, type Store } from './api'
import { Message, Table } from './ui'
interface Report {
  totals: { orders: number; points: number }
  rows: {
    orderId: string
    store: string
    memberName: string
    operatorName: string
    verifiedAt: number
    points: number
  }[]
}
export function StoreReconciliation({ user, todayOnly }: { user: Identity; todayOnly: boolean }) {
  const today = dateTime(Date.now()).slice(0, 10),
    [start, setStart] = useState(todayOnly ? today : today.slice(0, 8) + '01'),
    [end, setEnd] = useState(today),
    [store, choose] = useState(user.storeId || ''),
    [page, turn] = useState(0),
    [err, fail] = useState('')
  const q = new URLSearchParams({ start, end, store }).toString(),
    r = useData<Report>('/admin/store-reconciliation?' + q + '&page=' + page),
    stores = useData<Store[]>('/stores')
  async function download() {
    fail('')
    try {
      const res = await fetch('/api/admin/store-reconciliation.csv?' + q, {
        headers: { Authorization: 'Bearer ' + session()?.token },
      })
      if (!res.ok) throw Error('导出失败，请检查日期和账号权限')
      const url = URL.createObjectURL(await res.blob()),
        a = document.createElement('a')
      a.href = url
      a.download = start + '至' + end + '门店核销对账.csv'
      a.click()
      setTimeout(() => URL.revokeObjectURL(url), 30000)
    } catch (e) {
      fail((e as Error).message)
    }
  }
  return (
    <>
      <div className="split heading">
        <h1>门店核销对账</h1>
        <button disabled={!r.data} onClick={download}>
          <ArrowDownToLine size={15} />
          导出当前范围
        </button>
      </div>
      <section className="surface">
        <div className="tools">
          <label>
            核销日期　
            <input
              aria-label="核销开始日期"
              type="date"
              value={start}
              max={end}
              onChange={(e) => {
                if (e.target.value) {
                  setStart(e.target.value)
                  turn(0)
                }
              }}
            />
          </label>
          <label>
            至　
            <input
              aria-label="核销结束日期"
              type="date"
              value={end}
              min={start}
              onChange={(e) => {
                if (e.target.value) {
                  setEnd(e.target.value)
                  turn(0)
                }
              }}
            />
          </label>
          <select
            aria-label="对账门店"
            disabled={!!user.storeId}
            value={store}
            onChange={(e) => {
              choose(e.target.value)
              turn(0)
            }}
          >
            {!user.storeId && <option value="">全部门店</option>}
            {stores.data
              ?.filter((s) => !user.storeId || s.id === user.storeId)
              .map((s) => (
                <option key={s.id} value={s.id}>
                  {s.city} · {s.name}
                </option>
              ))}
          </select>
        </div>
        <Message error={err || r.error} loaded={!!r.data} />
        {r.data && (
          <>
            <div className="tableBar">
              <h2>已核销 {r.data.totals.orders} 单</h2>
              <b>合计 {r.data.totals.points.toLocaleString()} 积分</b>
            </div>
            <Table
              heads={['订单号', '履约门店', '会员', '实扣积分', '核销人', '核销时间']}
              rows={r.data.rows.map((x) => ({
                key: x.orderId,
                cells: [x.orderId, x.store, x.memberName, x.points, x.operatorName, dateTime(x.verifiedAt)],
              }))}
            />
            <div className="pagination">
              <button disabled={!page} onClick={() => turn(page - 1)}>
                上一页
              </button>
              <b>{page + 1}</b>
              <button disabled={(page + 1) * 30 >= r.data.totals.orders} onClick={() => turn(page + 1)}>
                下一页
              </button>
            </div>
          </>
        )}
      </section>
    </>
  )
}
