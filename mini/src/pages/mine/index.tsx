import { Text, View } from '@tarojs/components'
import { go, member, usePageData } from '../../api'
import { Notice, Row } from '../../ui'
import type { Wallet } from '../../types'
export default function Mine() {
  const { data, error, refresh } = usePageData(async () => {
    const [me, wallet] = await Promise.all([member<{ name: string }>('/me'), member<Wallet>('/me/wallet')])
    return { me, wallet }
  })
  if (!data || error)
    return (
      <View className="pad">
        <Notice error={error} retry={refresh} />
        <Row title="会员账号" end="登录 / 注册" onClick={() => go('account')} />
      </View>
    )
  return (
    <View className="pad">
      <View className="heading">{data.me.name}</View>
      <View className="wallet gap" onClick={() => go('wallet')}>
        <Text>可兑换积分</Text>
        <Text className="balance">{data.wallet.balance.toLocaleString()}</Text>查看个人账本 ›
      </View>
      <View className="block">
        <Row title="我的订单" onClick={() => go('orders')} />
        {[
          ['待付款', 'WAIT_PAY'],
          ['待发货', 'PAID'],
          ['待核销', 'WAIT_VERIFY'],
          ['售后退款', 'REFUND_REQUESTED'],
        ].map(([s, status]) => (
          <Row key={status} title={s} onClick={() => go('orders', { status })} />
        ))}
      </View>
      <View className="block">
        <Row title="我的推荐" onClick={() => go('referral')} />
        <Row title="个人账本" onClick={() => go('wallet')} />
        <Row title="收货地址" onClick={() => go('addresses')} />
        <Row title="会员账号" onClick={() => go('account')} />
        <Row title="积分与福利说明" onClick={() => go('benefits')} />
        <Row title="购物车" onClick={() => go('cart')} />
      </View>
    </View>
  )
}
