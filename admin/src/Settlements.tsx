import { useState } from 'react'
import { IncomeRecheck } from './IncomeRecheck'
import { CalendarClock } from 'lucide-react'
import { api, dateTime, useData, yuan } from './api'
import { Field, Message, Table, useSave } from './ui'
const types: Record<string, string> = {
  SALES: '销售提成',
  MANAGEMENT: '管理津贴',
  STORE: '社区店津贴',
  PARTNER: '门店利润分配',
  WELFARE: '福利津贴',
}
interface Report {
  days: { dueAt: number; turnoverFen: number; budget: number; awarded: number; postedAt: number }[]
  approvals: {
    id: string
    name: string
    kind: string
    points: number
    dueAt: number
    reason: string
    hold: string | null
    posted: boolean
  }[]
  rates: { effectiveAt: number; pointsPerYuan: number; actor: string }[]
  firstUnconfiguredDue: number | null
}
function Cohort({
  slot,
  page,
  turn,
  close,
}: {
  slot: number
  page: number
  turn: (v: number) => void
  close: () => void
}) {
  const r = useData<
    {
      orderId: string
      memberName: string
      amountFen: number
      refundFen: number
      netFen: number
      status: string
    }[]
  >('/admin/settlements/' + slot + '/orders?page=' + page)
  return (
    <section className="surface spacing">
      <div className="tableBar">
        <h2>{dateTime(slot)} 逐单核对</h2>
        <button onClick={close}>收起</button>
      </div>
      <Message error={r.error} loaded={!!r.data} />
      <Table
        heads={['订单号', '会员', '实付', '已退', '计入营业额']}
        rows={(r.data || []).map((o) => ({
          key: o.orderId,
          cells: [o.orderId, o.memberName, yuan(o.amountFen), yuan(o.refundFen), yuan(o.netFen)],
        }))}
      />
      {r.data && !r.data.length && !page && <p className="hint">本批次未保存逐单快照。</p>}
      <div className="pagination">
        <button disabled={!page} onClick={() => turn(page - 1)}>
          上一页
        </button>
        <button disabled={(r.data?.length || 0) < 50} onClick={() => turn(page + 1)}>
          下一页
        </button>
      </div>
    </section>
  )
}
export function Settlements() {
  const [rev, refresh] = useState(0),
    [requestKey, setKey] = useState(() => crypto.randomUUID()),
    [form, edit] = useState(''),
    data = useData<Report>('/admin/settlements', rev)
  const a = useSave(() => {
    edit('')
    refresh(rev + 1)
    setKey(crypto.randomUUID())
  })
  const [cohort, selectCohort] = useState<number | null>(null),
    [orderPage, turnOrders] = useState(0)
  const [review, selectReview] = useState<Report['approvals'][number] | null>(null)
  const latest = data.data?.rates[0]
  return (
    <>
      <div className="split heading">
        <h1>日结与发放</h1>
        <div className="actions">
          <button onClick={() => edit(form === 'rate' ? '' : 'rate')}>预算折分</button>
          <button className="primary" onClick={() => edit(form === 'approval' ? '' : 'approval')}>
            登记已核定收益
          </button>
        </div>
      </div>
      <Message error={data.error} loaded={!!data.data} />
      {form && (
        <section className="surface inset spacing">
          <form
            onSubmit={(e) => {
              e.preventDefault()
              const f = new FormData(e.currentTarget)
              if (form === 'rate')
                a.save(() => api('/admin/settlements/policy', { pointsPerYuan: Number(f.get('rate')) }))
              else
                a.save(() =>
                  api('/admin/settlements/approve', {
                    ...Object.fromEntries(f),
                    points: Number(f.get('points')),
                    orderIds: String(f.get('basis') || '')
                      .trim()
                      .split(/[\s,，]+/)
                      .filter(Boolean),
                    requestKey,
                  }),
                )
            }}
          >
            {form === 'rate' ? (
              <>
                <Field label="每元分红预算折合积分">
                  <input name="rate" type="number" required min="0.0001" max="1000" step="0.0001" />
                </Field>
                <p className="hint">
                  新比例从今天的营业额起生效。此前缺少比例的营业日也使用这次填写的比例，已到期的批次在下一个零点补结。
                </p>
              </>
            ) : (
              <>
                <div className="pair">
                  <Field label="会员完整编号">
                    <input name="memberId" required />
                  </Field>
                  <Field label="收益类型">
                    <select name="kind">
                      {Object.entries(types).map(
                        ([v, t]) =>
                          v !== 'MANAGEMENT' && (
                            <option key={v} value={v}>
                              {t}
                            </option>
                          ),
                      )}
                    </select>
                  </Field>
                </div>
                <div className="pair">
                  <Field label="对应营业日">
                    <input type="date" name="businessDate" required max={dateTime(Date.now()).slice(0, 10)} />
                  </Field>
                  <Field label="核定可兑换积分">
                    <input type="number" name="points" required min={1} max={1000000} />
                  </Field>
                </div>
                <Field label="关联订单号（销售提成必填）">
                  <textarea name="basis" placeholder="可填写多笔，用换行分隔" />
                </Field>
                <Field label="核定依据">
                  <input name="reason" required maxLength={80} />
                </Field>
                <p className="hint">
                  管理津贴在「管理津贴」登记。手工登记销售提成时，请先核对该营业日已结算的提成来源，同一会员同一营业日只登记一笔。补登收益在下一个零点发放。
                </p>
              </>
            )}
            <Message error={a.error} />
            <button disabled={a.busy} className="primary">
              保存
            </button>
          </form>
        </section>
      )}
      <div className="surface spacing">
        <div className="tableBar">
          <div className="sectionTitle">
            <CalendarClock size={18} />
            <h2>营业日分红</h2>
          </div>
          <small>
            {data.data?.firstUnconfiguredDue
              ? '存在缺少折分比例的批次，最早 ' + dateTime(data.data.firstUnconfiguredDue)
              : latest
                ? '最近设置 · 每元预算 ' + latest.pointsPerYuan + ' 分'
                : '待设置预算折分'}
          </small>
        </div>
        <Table
          heads={['统一发放时间', '有效营业额', '总池积分', '实际已分', '未分配', '操作']}
          rows={(data.data?.days || []).map((d) => ({
            key: String(d.dueAt),
            cells: [
              dateTime(d.dueAt),
              yuan(d.turnoverFen),
              d.budget,
              d.awarded,
              d.budget - d.awarded,
              <button
                className="link"
                onClick={() => {
                  selectCohort(d.dueAt)
                  turnOrders(0)
                }}
              >
                查看订单
              </button>,
            ],
          }))}
        />
      </div>
      {cohort !== null && (
        <Cohort slot={cohort} page={orderPage} turn={turnOrders} close={() => selectCohort(null)} />
      )}
      <div className="surface spacing">
        <div className="tableBar">
          <h2>收益发放记录</h2>
        </div>
        <Table
          heads={['会员', '收益', '可兑换积分', '发放时间', '状态', '操作']}
          rows={(data.data?.approvals || []).map((x) => ({
            key: x.id,
            cells: [
              x.name,
              types[x.kind],
              x.points,
              dateTime(x.dueAt),
              <span className="pill" title={x.hold || x.reason}>
                {x.hold?.startsWith('已撤销')
                  ? '已撤销'
                  : x.hold
                    ? '待重新核定'
                    : x.posted
                      ? '已发放'
                      : '待发放'}
              </span>,
              <button className="link" onClick={() => selectReview(x)}>
                {x.hold && !x.hold.startsWith('已撤销') ? '重新核定' : '查看依据'}
              </button>,
            ],
          }))}
        />
      </div>
      {review && (
        <IncomeRecheck
          key={review.id}
          id={review.id}
          kind={review.kind}
          points={review.points}
          held={!!review.hold && !review.hold.startsWith('已撤销')}
          close={() => selectReview(null)}
          done={() => {
            selectReview(null)
            refresh(rev + 1)
          }}
        />
      )}
    </>
  )
}
