import { Text, View } from '@tarojs/components'
import { go, member, usePageData } from '../../api'
import { dateTime, type Wallet } from '../../types'
import { Empty, Notice } from '../../ui'
export default function WalletPage() {
  const { data, error, refresh } = usePageData(() => member<Wallet>('/me/wallet'))
  if (!data || error) return <Notice error={error} retry={refresh} />
  return (
    <View className="pad">
      <View className="wallet">
        <Text>可兑换积分</Text>
        <Text className="balance">{data.balance.toLocaleString()}</Text>
      </View>
      <View className="block">
        <Text className="itemname">有效套餐累计上限</Text>
        <View className="points gap">{data.capPoints.toLocaleString()} 积分</View>
        <Text className="small">
          付款满 24 小时且未退单后计入。998 元档每份上限 4,990
          积分，分满停止，复购新增额度。可用积分以实际入账为准。
        </Text>
      </View>
      <View className="section">积分明细</View>
      <View className="block">
        {data.entries.length ? (
          data.entries.map((e) => (
            <View
              key={e.referenceId}
              className="line"
              onClick={() => {
                const id = e.referenceId.match(/^(?:use|return):([a-f0-9]{32})$/)?.[1]
                if (id) go('order', { id })
              }}
            >
              <View className="grow">
                {e.reason}
                <View className="small">
                  {dateTime(e.createdAt)} · 余额 {e.balance}
                </View>
              </View>
              <Text className="points">
                {e.changePoints > 0 ? '+' : ''}
                {e.changePoints}
              </Text>
            </View>
          ))
        ) : (
          <Empty>暂无积分记录</Empty>
        )}
      </View>
    </View>
  )
}
