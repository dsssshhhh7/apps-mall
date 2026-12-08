import { useState } from 'react'
import {
  ArrowDownLeft,
  ArrowUpRight,
  BookOpen,
  CalendarDays,
  ChevronRight,
  Coins,
  History,
  RefreshCw,
  Search,
  UserRoundPlus,
  UsersRound,
  WalletCards,
} from 'lucide-react'
import { dateTime, useData, type Editor } from './api'
import { LegacyImport } from './LegacyImport'
import { Message, Table } from './ui'
interface Member {
  id: string
  name: string
  points: number
  createdAt: number
}
interface Overview {
  totals: { members: number; balance: number; newThisMonth: number }
  recent: {
    id: string
    memberId: string
    name: string
    changePoints: number
    balance: number
    reason: string
    createdAt: number
  }[]
}
const number = (v: number | undefined) => (v === undefined ? '—' : v.toLocaleString('zh-CN'))
export function MemberBook({ rev, open }: { rev: number; open: (e: Editor) => void }) {
  const [term, set] = useState(''),
    [applied, apply] = useState(''),
    [page, turn] = useState(0),
    [reload, refresh] = useState(0)
  const summary = useData<Overview>('/admin/member-overview', rev + reload)
  const list = useData<Member[]>(
    '/admin/members?q=' + encodeURIComponent(applied) + '&page=' + page,
    rev + reload,
  )
  const totals = summary.data?.totals
  const [legacy, setLegacy] = useState(false)
  const wallet = (id: string) => open({ page: 'wallet', id })
  return (
    <>
      <div className="split heading">
        <div>
          <h1>会员账本</h1>
        </div>
        <div className="actions">
          <button onClick={() => setLegacy(true)}>历史会员接入</button>
          <button className="quiet" onClick={() => refresh((v) => v + 1)}>
            <RefreshCw size={15} />
            刷新
          </button>
        </div>
      </div>
      {legacy && <LegacyImport close={() => setLegacy(false)} changed={() => refresh((v) => v + 1)} />}
      <div className="bookMetrics">
        <section className="bookMetric featuredMetric">
          <div className="metricLabel">
            <WalletCards size={18} />
            可兑换积分总额
          </div>
          <div className="metricNumber">
            {number(totals?.balance)}
            <span>积分</span>
          </div>
        </section>
        <section className="bookMetric">
          <div className="metricLabel">
            <span className="metricIcon sage">
              <UsersRound size={17} />
            </span>
            会员总数
          </div>
          <div className="metricNumber">
            {number(totals?.members)}
            <span>人</span>
          </div>
        </section>
        <section className="bookMetric">
          <div className="metricLabel">
            <span className="metricIcon amber">
              <UserRoundPlus size={17} />
            </span>
            本月新增会员
          </div>
          <div className="metricNumber">
            {number(totals?.newThisMonth)}
            <span>人</span>
          </div>
        </section>
      </div>
      <Message error={summary.error} />
      <section className="surface memberList">
        <div className="tableBar">
          <div className="sectionTitle">
            <BookOpen size={18} />
            <h2>会员列表</h2>
          </div>
          <form
            className="tableSearch"
            onSubmit={(e) => {
              e.preventDefault()
              apply(term.trim())
              turn(0)
            }}
          >
            <Search size={16} />
            <input
              type="search"
              placeholder="查姓名、编号或尾号"
              value={term}
              onChange={(e) => {
                set(e.target.value)
                if (!e.target.value) {
                  apply('')
                  turn(0)
                }
              }}
            />
            <button aria-label="查询会员">查询</button>
          </form>
        </div>
        <Message error={list.error} loaded={!!list.data} />
        {list.data && (
          <Table
            heads={['会员', '可兑换积分', '加入时间', '操作']}
            rows={list.data.map((m) => ({
              key: m.id,
              cells: [
                <div className="personCell">
                  <span className="avatar" data-color={parseInt(m.id[0], 16) % 3}>
                    {m.name.slice(0, 1)}
                  </span>
                  <div>
                    <b>{m.name}</b>
                    <small title={m.id}>ID · {m.id.slice(0, 8).toUpperCase()}</small>
                  </div>
                </div>,
                <span className="creditValue">
                  <Coins size={15} />
                  {number(m.points)}
                </span>,
                <span className="memberDate" title={dateTime(m.createdAt)}>
                  <CalendarDays size={14} />
                  {dateTime(m.createdAt).split(' ')[0]}
                </span>,
                <button className="link" onClick={() => wallet(m.id)}>
                  查账 <ChevronRight size={14} />
                </button>,
              ],
            }))}
          />
        )}
        <div className="bookFoot">
          <small>
            {applied
              ? '当前结果 ' + (list.data?.length ?? 0) + ' 条'
              : '共 ' + number(totals?.members) + ' 位会员'}
          </small>
          <div className="pagination">
            <button disabled={page === 0} onClick={() => turn(page - 1)}>
              上一页
            </button>
            <b>{page + 1}</b>
            <button
              disabled={applied ? (list.data?.length ?? 0) < 30 : (page + 1) * 30 >= (totals?.members ?? 0)}
              onClick={() => turn(page + 1)}
            >
              下一页
            </button>
          </div>
        </div>
      </section>
      <section className="surface ledgerFeed">
        <div className="tableBar">
          <div className="sectionTitle">
            <History size={18} />
            <h2>最近积分变动</h2>
          </div>
          <small>最近 6 笔</small>
        </div>
        {summary.data?.recent.map((r) => (
          <button className="movement" key={r.id} onClick={() => wallet(r.memberId)}>
            <span className={'moveIcon ' + (r.changePoints > 0 ? 'in' : 'out')}>
              {r.changePoints > 0 ? <ArrowDownLeft size={18} /> : <ArrowUpRight size={18} />}
            </span>
            <span className="moveMain">
              <b>{r.reason}</b>
              <small>
                {r.name}　·　{dateTime(r.createdAt)}
              </small>
            </span>
            <span className="moveSum">
              <b>
                {r.changePoints > 0 ? '+' : ''}
                {number(r.changePoints)}
              </b>
              <small>余额 {number(r.balance)}</small>
            </span>
            <ChevronRight size={14} />
          </button>
        ))}
        {summary.data && !summary.data.recent.length && <p className="empty">暂无积分流水</p>}
      </section>
    </>
  )
}
