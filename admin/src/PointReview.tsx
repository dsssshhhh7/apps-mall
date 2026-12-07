import { useState } from 'react'
import { api, dateTime, useData } from './api'
import { Field, Message, Table, useSave } from './ui'
interface Review {
  id: string
  memberName: string
  reason: string
  referenceId: string
  points: number
  state: string
  proposer: string
  reviewer: string | null
  proposedAt: number
  reviewedAt: number | null
}
const states: Record<string, string> = { PENDING: '待复核', APPROVED: '已冲正', REJECTED: '已驳回' }
export function PointReview({ admin }: { admin: boolean }) {
  const [rev, update] = useState(0),
    [newStaff, add] = useState(false),
    r = useData<Review[]>('/admin/point-review', rev),
    a = useSave(() => {
      add(false)
      update(rev + 1)
    })
  return (
    <>
      <div className="split heading">
        <h1>积分复核</h1>
        {admin && (
          <button className="primary" onClick={() => add(!newStaff)}>
            新建财务账号
          </button>
        )}
      </div>
      {newStaff && (
        <form
          className="surface tools"
          onSubmit={(e) => {
            e.preventDefault()
            const f = Object.fromEntries(new FormData(e.currentTarget))
            a.save(() => api('/admin/point-review/accounts', f))
          }}
        >
          <Field label="姓名">
            <input required name="name" maxLength={80} />
          </Field>
          <Field label="登录账号">
            <input required name="login" maxLength={80} />
          </Field>
          <Field label="初始密码">
            <input
              required
              type="password"
              name="password"
              minLength={10}
              maxLength={64}
              autoComplete="new-password"
            />
          </Field>
          <button disabled={a.busy}>保存账号</button>
        </form>
      )}
      <Message error={a.error || r.error} loaded={!!r.data} />
      <section className="surface">
        <Table
          heads={['会员', '原流水积分', '冲正依据', '申请人 / 时间', '状态', '操作']}
          rows={(r.data || []).map((x) => ({
            key: x.id,
            cells: [
              x.memberName,
              x.points,
              x.reason,
              <div>
                {x.proposer}
                <small>{dateTime(x.proposedAt)}</small>
              </div>,
              states[x.state],
              x.state === 'PENDING' ? (
                <div className="actions">
                  {[true, false].map((v) => (
                    <button
                      className="link"
                      key={String(v)}
                      disabled={a.busy}
                      onClick={() => a.save(() => api('/admin/point-review/' + x.id, { approve: v }))}
                    >
                      {v ? '通过' : '驳回'}
                    </button>
                  ))}
                </div>
              ) : (
                x.reviewer
              ),
            ],
          }))}
        />
      </section>
    </>
  )
}
