import { useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { go, member, useAction, usePageData } from '../../api'
import { dateTime, yuan } from '../../types'
import { Empty, Notice, Row } from '../../ui'
type Benefits = {
  stores: {
    id: string
    store: string
    startDay: string
    endDay: string
    partnerFen: number
    allowanceFen: number
    partnerPoints: number
    allowancePoints: number
    dueAt: number
  }[]
  vehicles: { id: string; modelName: string; reason: string; dueAt: number; deliveredAt: number | null }[]
}
export default function BenefitsPage() {
  const [records, set] = useState<Benefits | null>(null),
    [page, turn] = useState(0),
    a = useAction()
  async function load(n: number) {
    const r = await member<Benefits>('/me/benefits?page=' + n)
    set(r)
    turn(n)
    return true
  }
  const state = usePageData(() => load(0))
  return (
    <View className="pad benefitsPage">
      <View className="block">
        <Text className="itemname">积分与分红</Text>
        <View className="gap">
          每笔付款后可在 24 小时内退单。当日有效营业额在退单期结束后的当晚 24:00 结算。个人套餐分红按
          50%、30%、20% 分栏，30% 可用于兑换。
        </View>
        <Row title="查看个人账本" onClick={() => go('wallet')} />
      </View>
      <View className="section">汽车福利</View>
      <View className="block">
        {!records || state.error ? (
          <Notice error={state.error} retry={state.refresh} />
        ) : records.vehicles.length ? (
          records.vehicles.map((c) => (
            <View className="line" key={c.id}>
              <View className="grow">
                <Text className="itemname">{c.modelName}</Text>
                <View className="small">
                  {c.reason}　·　{dateTime(c.dueAt)} 发放
                </View>
              </View>
              <Text className="points">{c.deliveredAt ? '已交付' : '待交付'}</Text>
            </View>
          ))
        ) : (
          <Empty>暂无获批汽车福利</Empty>
        )}
      </View>
      <View className="section">门店分账</View>
      <View className="block">
        {records?.stores.length ? (
          records.stores.map((s) => (
            <View key={s.id} className="statementRow">
              <Text className="itemname">{s.store}</Text>
              <View className="small">
                {s.startDay} 至 {s.endDay}
              </View>
              <Row title="本人合伙利润" end={yuan(s.partnerFen)} />
              <Row title="本人社区店津贴" end={yuan(s.allowanceFen)} />
              {s.partnerPoints + s.allowancePoints > 0 && (
                <Row title="其中核定可兑换" end={s.partnerPoints + s.allowancePoints + ' 积分'} />
              )}
            </View>
          ))
        ) : (
          <Empty>暂无已发布的门店分账</Empty>
        )}
      </View>
      {records && (
        <View className="between">
          {page > 0 && (
            <Button
              className="ghost"
              disabled={a.busy}
              onClick={() =>
                a.run(async () => {
                  await load(page - 1)
                })
              }
            >
              上一页
            </Button>
          )}
          {Math.max(records.stores.length, records.vehicles.length) === 30 && (
            <Button
              className="ghost"
              disabled={a.busy}
              onClick={() =>
                a.run(async () => {
                  await load(page + 1)
                })
              }
            >
              下一页
            </Button>
          )}
        </View>
      )}
    </View>
  )
}
