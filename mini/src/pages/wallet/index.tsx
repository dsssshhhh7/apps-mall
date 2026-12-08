import Taro from '@tarojs/taro'
import { Button, Text, View } from '@tarojs/components'
import { go, member, usePageData } from '../../api'
import { dateTime, type Wallet } from '../../types'
import { Empty, Notice, Row } from '../../ui'
export default function WalletPage() {
  const page = Math.max(0, Number(Taro.useRouter().params.page) || 0)
  const turn = (n: number) => Taro.redirectTo({ url: '/pages/wallet/index?page=' + n })
  const { data, error, refresh } = usePageData(() => member<Wallet>('/me/wallet?page=' + page))
  if (!data || error) return <Notice error={error} retry={refresh} />
  return (
    <View className="pad walletPage">
      <View className="wallet">
        <Text className="passLabel">可兑换积分</Text>
        <Text className="balance">{data.balance.toLocaleString()}</Text>
      </View>
      <View className="block">
        <Text className="itemname">有效套餐累计上限</Text>
        <View className="points gap">{data.capPoints.toLocaleString()} 积分</View>
        <View className="pointsbar">
          <View
            className="pointsbarFill"
            style={{
              width:
                (data.capPoints ? Math.min(100, (data.totals.distributed * 100) / data.capPoints) : 0) + '%',
            }}
          />
        </View>
        <View className="gap">
          累计已分 {data.totals.distributed.toLocaleString()} 分　剩余{' '}
          {Math.max(0, data.capPoints - data.totals.distributed).toLocaleString()} 分
        </View>
        <Text className="small">
          每笔付款可在 24 小时内退单。当天营业额在退单期结束后的 24:00 统一分红。
          上限按下单时的套餐规则计算。分满后停止套餐分红和销售提成，复购的套餐生效后恢复。
        </Text>
      </View>
      <View className="section">分红与收益</View>
      <View className="block">
        <Row title="50% 渠道记录" end={(data.totals.channelTenths / 10).toLocaleString() + ' 分'} />
        <Row title="20% 留存记录" end={(data.totals.reservedTenths / 10).toLocaleString() + ' 分'} />
        {data.incomes.length ? (
          data.incomes.map((x) => (
            <View className="line" key={x.referenceId} onClick={() => go('source', { ref: x.referenceId })}>
              <View className="grow">
                {x.reason}
                <View className="small">
                  {dateTime(x.dueAt)} · 可兑换 +{x.redeemable}
                </View>
              </View>
              <Text className="points">+{x.gross}</Text>
            </View>
          ))
        ) : (
          <Empty>暂无分红与收益</Empty>
        )}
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
                else go('source', { ref: e.referenceId })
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
      {(page > 0 || Math.max(data.incomes.length, data.entries.length) === 100) && (
        <View className="between">
          <Button className="ghost" disabled={!page} onClick={() => turn(page - 1)}>
            上一页
          </Button>
          <Button
            className="ghost"
            disabled={Math.max(data.incomes.length, data.entries.length) < 100}
            onClick={() => turn(page + 1)}
          >
            下一页
          </Button>
        </View>
      )}
    </View>
  )
}
