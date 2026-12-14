import { Image, Text, View } from '@tarojs/components'
import { go, member, usePageData } from '../../api'
import { Icon, Notice, Row } from '../../ui'
import type { Wallet } from '../../types'
const actions = [
  ['待付款', 'WAIT_PAY', 'CreditCard'],
  ['待发货', 'PAID', 'Package'],
  ['待核销', 'WAIT_VERIFY', 'ScanLine'],
  ['售后退款', 'AFTERSALE', 'RotateCcw'],
]
export default function Mine() {
  const { data, error, refresh } = usePageData(async () => {
    const [me, wallet] = await Promise.all([
      member<{ id: string; name: string }>('/me'),
      member<Wallet>('/me/wallet'),
    ])
    return { me, wallet }
  })
  if (!data || error)
    return (
      <View className="pad minePage">
        {error?.includes('登录') ? (
          <View className="memberHead" onClick={() => go('account')}>
            <View className="memberMonogram">
              <Icon name="UserRound" />
            </View>
            <View className="grow">
              <Text className="pageTitle">登录 / 注册</Text>
              <Text className="small">查看订单和可兑换积分</Text>
            </View>
            <Icon name="ChevronRight" small />
          </View>
        ) : (
          <Notice error={error} retry={refresh} />
        )}
        <View className="block groupedRows">
          <Row icon="ShoppingBag" title="购物车" onClick={() => go('cart')} />
          <Row icon="UserRound" title="会员账号" onClick={() => go('account')} />
          <Row icon="ShieldCheck" title="历史会员接入" onClick={() => go('legacy')} />
        </View>
      </View>
    )
  return (
    <View className="pad minePage">
      <View className="memberHead">
        <View className="memberMonogram">{data.me.name.slice(0, 1)}</View>
        <View className="grow">
          <Text className="pageTitle">{data.me.name}</Text>
          <Text className="small">会员编号 · {data.me.id.slice(-8).toUpperCase()}</Text>
        </View>
        <Image className="brandStamp" src="/assets/system/mark.png" mode="aspectFit" />
      </View>
      <View className="wallet accountPass" onClick={() => go('wallet')}>
        <View>
          <Text className="passLabel">可兑换积分</Text>
          <Text className="balance">{data.wallet.balance.toLocaleString()}</Text>
        </View>
        <Text className="passLink">查看账本 ›</Text>
      </View>
      <View className="block ordersHub">
        <Row title="我的订单" end="全部订单" onClick={() => go('orders')} />
        <View className="orderShortcuts">
          {actions.map(([title, status, icon]) => (
            <View key={status} onClick={() => go('orders', { status })}>
              <Icon name={icon} />
              <Text>{title}</Text>
            </View>
          ))}
        </View>
      </View>
      <View className="block groupedRows">
        <Row icon="WalletCards" title="个人账本" onClick={() => go('wallet')} />
        <Row icon="UsersRound" title="我的推荐" onClick={() => go('referral')} />
        <Row icon="Gift" title="积分与福利说明" onClick={() => go('benefits')} />
      </View>
      <View className="block groupedRows">
        <Row icon="MapPin" title="收货地址" onClick={() => go('addresses')} />
        <Row icon="UserRound" title="会员账号" onClick={() => go('account')} />
        <Row icon="ShieldCheck" title="历史会员接入" onClick={() => go('legacy')} />
        <Row icon="ShoppingBag" title="购物车" onClick={() => go('cart')} />
      </View>
    </View>
  )
}
