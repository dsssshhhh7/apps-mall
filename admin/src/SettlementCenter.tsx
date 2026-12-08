import { useState, type FormEvent } from 'react'
import { api, dateTime, useData, yuan, type Store } from './api'
import { Field, Message, Table, useSave } from './ui'
import { Settlements } from './Settlements'

const choices = {
  daily: '日结记录',
  sales: '销售提成',
  management: '管理津贴',
  store: '门店分账',
  vehicles: '汽车福利',
} as const
type Panel = keyof typeof choices
const day = (offset = 0) => dateTime(Date.now() + offset * 86400000).slice(0, 10)
const cents = (x: FormDataEntryValue | null) => Math.round(Number(x || 0) * 100)
const modes: Record<string, string> = {
  CHECKED: '按财务核定登记',
  SPLIT: '自动计算，按 5∶3∶2 分栏',
  REDEEM: '自动计算，全额计入可兑换积分',
}
const thresholds: Record<string, string> = {
  OWN_TIER: '本人有效套餐的最高单价',
  REFERRED_SALES: '直接推荐的累计有效销售额',
}
function Pager({
  page,
  set,
  size,
  limit,
}: {
  page: number
  set: (n: number) => void
  size: number
  limit: number
}) {
  return (
    <div className="pagination">
      <button disabled={!page} onClick={() => set(page - 1)}>
        上一页
      </button>
      <b>{page + 1}</b>
      <button disabled={size < limit} onClick={() => set(page + 1)}>
        下一页
      </button>
    </div>
  )
}
interface Sale {
  memberId: string
  name: string
  units: number
  upDepth: number
  downDepth: number
  basePoints: number
  carryIn: number
  carryOut: number
  awarded: number
  mode: string
  confirmedPoints: number | null
  posted: boolean
}
function Sales() {
  const [date, setDate] = useState(day(-2)),
    [page, turn] = useState(0),
    [sourcePage, step] = useState(0),
    [member, open] = useState<Sale | null>(null),
    [editing, edit] = useState(false),
    [rev, reload] = useState(0)
  const policies = useData<{ effectiveAt: number; mode: string; threshold: string; actor: string }[]>(
    '/admin/sales-commissions/policies',
    rev,
  )
  const list = useData<Sale[]>('/admin/sales-commissions?businessDate=' + date + '&page=' + page, rev)
  const a = useSave(() => {
    edit(false)
    reload(rev + 1)
  })
  return (
    <>
      <div className="split heading">
        <h1>销售提成</h1>
        <button onClick={() => edit(!editing)}>设置核算口径</button>
      </div>
      {editing && (
        <form
          className="surface inset spacing"
          onSubmit={(e) => {
            e.preventDefault()
            a.save(() =>
              api('/admin/sales-commissions/policies', Object.fromEntries(new FormData(e.currentTarget))),
            )
          }}
        >
          <div className="pair">
            <Field label="发放方式">
              <select name="mode" defaultValue={policies.data?.[0]?.mode || 'CHECKED'}>
                {Object.entries(modes).map(([v, t]) => (
                  <option key={v} value={v}>
                    {t}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="4,998 / 14,998 元门槛按哪笔金额">
              <select name="threshold" defaultValue={policies.data?.[0]?.threshold || 'OWN_TIER'}>
                {Object.entries(thresholds).map(([v, t]) => (
                  <option key={v} value={v}>
                    {t}
                  </option>
                ))}
              </select>
            </Field>
          </div>
          <p className="hint">
            从今天的营业额起生效。按符合代数条件的其他会员当天套餐分红的 10%
            核算，不足 1 分的尾数跨日累计，销售提成单独记账。有效套餐分满后暂停提成，复购形成新额度后恢复。
          </p>
          <Message error={a.error} />
          <button className="primary" disabled={a.busy}>
            保存口径
          </button>
        </form>
      )}
      <section className="surface spacing">
        <div className="tableBar">
          <h2>会员提成明细</h2>
          <label>
            营业日　
            <input
              type="date"
              value={date}
              max={day()}
              onChange={(e) => {
                if (e.target.value) {
                  setDate(e.target.value)
                  turn(0)
                  open(null)
                }
              }}
            />
          </label>
        </div>
        <Message error={list.error || policies.error} loaded={!!list.data} />
        <Table
          heads={['会员', '推荐份数', '参与代数', '关联日收益', '本次提成', '操作']}
          rows={(list.data || []).map((v) => ({
            key: v.memberId,
            cells: [
              v.name,
              v.units,
              '上 ' + v.upDepth + ' / 下 ' + v.downDepth,
              v.basePoints + ' 分',
              v.mode === 'CHECKED'
                ? v.confirmedPoints == null
                  ? '可核定 ' + v.awarded + ' 分'
                  : v.confirmedPoints + ' 分 · ' + (v.posted ? '已发放' : '已核定')
                : v.awarded + ' 分',
              <button
                className="link"
                onClick={() => {
                  open(v)
                  step(0)
                }}
              >
                查看来源
              </button>,
            ],
          }))}
        />
        <Pager page={page} set={turn} size={list.data?.length || 0} limit={30} />
      </section>
      {policies.data?.[0] && (
        <p className="hint">
          最近核定　{modes[policies.data[0].mode]}　·　{thresholds[policies.data[0].threshold]}　·　
          {policies.data[0].actor}
        </p>
      )}
      {member && (
        <SaleSources date={date} member={member} page={sourcePage} step={step} close={() => open(null)} />
      )}
    </>
  )
}
function SaleSources({
  date,
  member,
  page,
  step,
  close,
}: {
  date: string
  member: Sale
  page: number
  step: (n: number) => void
  close: () => void
}) {
  const r = useData<{ name: string; direction: string; depth: number; basePoints: number; orderId: string | null }[]>(
    '/admin/sales-commissions/' + member.memberId + '/sources?businessDate=' + date + '&page=' + page,
  )
  return (
    <div className="shade">
      <button className="mask" onClick={close} aria-label="关闭" />
      <section className="drawer" role="dialog" aria-label="提成来源">
        <header>
          <h2>{member.name} · 提成来源</h2>
          <button onClick={close}>关闭</button>
        </header>
        <article>
          <div className="balance">
            <small>{member.mode === 'CHECKED' ? '全部来源可核定的积分' : '本次提成'}</small>
            <strong>{member.awarded} 分</strong>
          </div>
          <p className="hint">
            关联日收益 {member.basePoints} 分，乘 10%。期初尾数 {member.carryIn / 10} 分，结转尾数{' '}
            {member.carryOut / 10} 分。
          </p>
          <Message error={r.error} />
          <Table
            heads={['来源会员 / 分红订单号', '关系', '套餐分红']}
            rows={(r.data || []).map((x, i) => ({
              key: String(i),
              cells: [
                <span>{x.name}{x.orderId && <small>{x.orderId}</small>}</span>,
                (x.direction === 'UP' ? '上' : '下') + x.depth + ' 代',
                x.basePoints + ' 分',
              ],
            }))}
          />
          <Pager page={page} set={step} size={r.data?.length || 0} limit={50} />
        </article>
      </section>
    </div>
  )
}

type Kind = 'management' | 'store' | 'vehicles'
interface Manage {
  id: string
  name: string
  startDay: string
  endDay: string
  rankName: string
  rate: number
  basisFen: number
  amountFen: number
  points: number
  state: string
  reason: string
}
interface ShopStatement {
  id: string
  store: string
  partner: string
  startDay: string
  endDay: string
  capitalFen: number
  revenueFen: number
  costFen: number
  companyFen: number
  partnerFen: number
  allowanceFen: number
  dueAt: number
  reason: string
}
interface Car {
  id: string
  name: string
  modelName: string
  reason: string
  dueAt: number
  deliveredAt: number | null
}
interface Report {
  management: Manage[]
  stores: ShopStatement[]
  vehicles: Car[]
}
interface Calc {
  proof:string
  netFen: number
  assessedFen: number
  rankName: string
  rate: number
  amountFen: number
  points: number
  dueAt: number
  companyCapitalFen: number
  partnerCapitalFen: number
  companyFen: number
  partnerFen: number
  allowanceFen: number
  partnerPoints: number
  allowancePoints: number
}
function MemberField({ label, name, required = true }: { label: string; name: string; required?: boolean }) {
  const [term, set] = useState(''),
    [picked, choose] = useState<{ id: string; name: string } | null>(null)
  const matches = useData<{ id: string; name: string }[]>(
    '/admin/members?q=' + encodeURIComponent(term.trim()),
  )
  return (
    <Field label={label}>
      <input
        type="search"
        placeholder="搜索会员姓名或编号"
        value={picked ? picked.name : term}
        onChange={(e) => {
          choose(null)
          set(e.target.value)
        }}
      />
      <select
        aria-label={label + '账号'}
        name={name}
        required={required}
        value={picked?.id || ''}
        onChange={(e) => {
          const m = matches.data?.find((x) => x.id === e.target.value)
          choose(m || null)
        }}
      >
        <option value="">{required ? '选择会员' : '请选择'}</option>
        {(matches.data || []).map((m) => (
          <option key={m.id} value={m.id}>
            {m.name} · {m.id.slice(-8)}
          </option>
        ))}
      </select>
      <Message error={matches.error} />
    </Field>
  )
}
function StatementForm({ kind, done }: { kind: Kind; done: () => void }) {
  const [requestKey] = useState(() => crypto.randomUUID()),
    [calc, show] = useState<Calc | null>(null),
    [busy, wait] = useState(false),
    [error, fail] = useState('')
  const stores = useData<Store[]>('/stores')
  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    const payload: Record<string, unknown> = { ...Object.fromEntries(f), requestKey }
    for (const key of ['capital', 'revenue', 'cost', 'basis', 'assessed'])
      if (f.has(key)) {
        payload[key + 'Fen'] = key === 'assessed' && !f.get(key) ? null : cents(f.get(key))
        delete payload[key]
      }
    if (kind === 'store') payload.creditPoints = f.get('creditPoints') === 'on'
    const endpoint = '/admin/statements/' + kind
    wait(true)
    fail('')
    try {
      if (kind !== 'vehicles' && !calc) show(await api<Calc>(endpoint + '/preview', payload))
      else {
        await api(endpoint+(calc?"?quote="+encodeURIComponent(calc.proof):""), payload)
        done()
      }
    } catch (err) {
      if((err as Error).message.includes("重新计算"))show(null)
      fail((err as Error).message)
    } finally {
      wait(false)
    }
  }
  const money = (name: string, label: string, required = true) => (
    <Field label={label}>
      <input
        type="number"
        name={name}
        min="0"
        step=".01"
        required={required}
        defaultValue={
          name === 'capital' || name === 'cost' || (kind === 'store' && name === 'basis') ? '0' : undefined
        }
      />
    </Field>
  )
  return (
    <form
      className="surface inset spacing"
      onSubmit={submit}
      onChange={() => {
        show(null)
        fail('')
      }}
    >
      {kind !== 'vehicles' ? (
        <div className="pair">
          <Field label="期间开始">
            <input type="date" name="start" defaultValue={day()} max={day()} required />
          </Field>
          <Field label="期间结束">
            <input type="date" name="end" defaultValue={day()} max={day()} required />
          </Field>
        </div>
      ) : (
        <Field label="对应营业日">
          <input type="date" name="businessDate" defaultValue={day()} max={day()} required />
        </Field>
      )}
      {kind === 'management' ? (
        <>
          <MemberField name="memberId" label="领取会员" />
          <div className="pair">
            {money('assessed', '考核业绩（元，留空按推荐实付净额）', false)}
            {money('basis', '核定计提基数（元）')}
          </div>
          <p className="hint">
            试算按当前业绩。零点发放前重新核对本期有效订单，留空的考核业绩按最终净额计算。
          </p>
        </>
      ) : kind === 'store' ? (
        <>
          <Field label="社区店">
            <select name="storeId" required defaultValue="">
              <option value="">选择门店</option>
              {stores.data?.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.city} · {s.name}
                </option>
              ))}
            </select>
          </Field>
          <div className="pair">
            <MemberField name="partnerId" label="社区合伙人" />
            <MemberField name="allowanceMember" label="10% 津贴领取人" required={false} />
          </div>
          <div className="pair">
            {money('revenue', '本期确认收入（元）')}
            {money('cost', '本期确认成本（元）')}
          </div>
          <div className="pair">
            {money('capital', '合作总出资（元）')}
            {money('basis', '社区店津贴计提基数（元）')}
          </div>
          <label className="check">
            <input type="checkbox" name="creditPoints" />
            将已核定的合伙人正利润与津贴按预算折分计入会员账本
          </label>
        </>
      ) : (
        <>
          <MemberField label="福利领取会员" name="memberId" />
          <Field label="全额汽车项目或车型">
            <input name="model" required maxLength={80} />
          </Field>
        </>
      )}
      <Field label="核定依据">
        <input name="reason" required maxLength={80} />
      </Field>
      {calc && (
        <div className="balance">
          <small>{kind === 'management' ? '管理津贴试算' : '门店试算'}</small>
          {kind === 'management' ? (
            <>
              <b>
                {calc.rankName}　{calc.rate}%　·　{yuan(calc.amountFen)}　·　{calc.points} 积分
              </b>
              <p>
                推荐订单净额 {yuan(calc.netFen)}　核定考核业绩 {yuan(calc.assessedFen)}
              </p>
            </>
          ) : (
            <>
              <b>本期净利润 {yuan(calc.netFen)}</b>
              <p>
                公司 30% {yuan(calc.companyFen)}　合伙人 70% {yuan(calc.partnerFen)}
              </p>
              <p>
                10% 津贴 {yuan(calc.allowanceFen)}　公司 / 合伙人出资 {yuan(calc.companyCapitalFen)} /{' '}
                {yuan(calc.partnerCapitalFen)}
              </p>
            </>
          )}
          <small>发放时间　{dateTime(calc.dueAt)}</small>
        </div>
      )}
      <Message error={error} />
      <button
        className="primary"
        disabled={busy || (kind === 'management' && calc !== null && calc.rate === 0)}
      >
        {kind === 'vehicles' ? '登记实物福利' : calc ? '确认核算并排期' : '计算金额'}
      </button>
    </form>
  )
}
function Statements({ kind }: { kind: Kind }) {
  const [page, turn] = useState(0),
    [rev, reload] = useState(0),
    [creating, edit] = useState(false)
  const r = useData<Report>('/admin/statements?page=' + page, rev),
    done = () => {
      edit(false)
      reload(rev + 1)
    },
    a = useSave(done)
  const states: Record<string, string> = { HOLD: '待重新核定',VOID:'已撤销', PENDING: '待发放', POSTED: '已发放' }
  return (
    <>
      <div className="split heading">
        <h1>{choices[kind]}</h1>
        <button className="primary" onClick={() => edit(!creating)}>
          {creating ? '收起' : kind === 'vehicles' ? '登记汽车福利' : '新建核算单'}
        </button>
      </div>
      {creating && <StatementForm kind={kind} done={done} />}
      <section className="surface spacing">
        <Message error={r.error || a.error} loaded={!!r.data} />
        {kind === 'management' ? (
          <Table
            heads={['会员 / 考核期间', '核定职级', '计提基数', '津贴 / 积分', '状态']}
            rows={(r.data?.management || []).map((m) => ({
              key: m.id,
              cells: [
                <div>
                  {m.name}
                  <small>
                    {m.startDay} — {m.endDay}
                  </small>
                </div>,
                m.rankName + ' · ' + m.rate + '%',
                yuan(m.basisFen),
                yuan(m.amountFen) + ' / ' + m.points + ' 分',
                states[m.state],
              ],
            }))}
          />
        ) : kind === 'store' ? (
          <Table
            heads={[
              '社区店 / 合伙人',
              '核算期间',
              '本期净利润',
              '公司 30%',
              '合伙人 70%',
              '另列津贴',
              '发放时间',
            ]}
            rows={(r.data?.stores || []).map((x) => ({
              key: x.id,
              cells: [
                <div>
                  {x.store}
                  <small>{x.partner}</small>
                </div>,
                x.startDay + ' — ' + x.endDay,
                yuan(x.revenueFen - x.costFen),
                yuan(x.companyFen),
                yuan(x.partnerFen),
                yuan(x.allowanceFen),
                dateTime(x.dueAt),
              ],
            }))}
          />
        ) : (
          <Table
            heads={['会员', '实物福利', '核定依据', '发放时间', '交付状态']}
            rows={(r.data?.vehicles || []).map((x) => ({
              key: x.id,
              cells: [
                x.name,
                x.modelName,
                x.reason,
                dateTime(x.dueAt),
                x.deliveredAt ? (
                  dateTime(x.deliveredAt) + ' 已交付'
                ) : x.dueAt > Date.now() ? (
                  '待发放'
                ) : (
                  <button
                    disabled={a.busy}
                    className="link"
                    onClick={() => a.save(() => api('/admin/statements/vehicles/' + x.id + '/deliver', {}))}
                  >
                    确认已交付
                  </button>
                ),
              ],
            }))}
          />
        )}
        <Pager
          page={page}
          set={turn}
          size={
            (kind === 'management'
              ? r.data?.management
              : kind === 'store'
                ? r.data?.stores
                : r.data?.vehicles
            )?.length || 0
          }
          limit={30}
        />
      </section>
    </>
  )
}
export function SettlementCenter() {
  const [p, select] = useState<Panel>('daily')
  return (
    <>
      <div className="settlementTabs" role="navigation" aria-label="结算工作区">
        {Object.entries(choices).map(([k, t]) => (
          <button key={k} className={p === k ? 'active' : ''} onClick={() => select(k as Panel)}>
            {t}
          </button>
        ))}
      </div>
      {p === 'daily' ? <Settlements /> : p === 'sales' ? <Sales /> : <Statements key={p} kind={p} />}
    </>
  )
}
