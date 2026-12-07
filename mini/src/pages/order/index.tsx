import Taro from '@tarojs/taro'
import { Button, Image, Text, View } from '@tarojs/components'
import { info, mapStore, media, member, request, tip, useAction, usePageData } from '../../api'
import { amount, labels, dateTime, type OrderDetail, type Store } from '../../types'
import { Notice, Row } from '../../ui'
interface Prepay {
  mode: string
  timeStamp: string
  nonceStr: string
  package: string
  signType: 'RSA'
  paySign: string
}
export default function Order() {
  const id = Taro.useRouter().params.id || '',
    path = '/me/orders/' + id
  const { data, error, refresh } = usePageData(async () => ({
    d: await member<OrderDetail>(path),
    config: await info(),
  }))
  const action = useAction()
  if (!data || error) return <Notice error={error} retry={refresh} />
  const { d, config } = data,
    o = d.order,
    eligible = d.lines.reduce((s, l) => s + l.capPoints, 0)
  async function invoke(key: string, title: string) {
    const answer = await Taro.showModal({
      title,
      content: key === 'refund' ? '本次申请整单退款。' : '确认进行此操作？',
    })
    if (!answer.confirm) return
    await member(path + '/actions', 'POST', { action: key })
    await refresh()
  }
  async function pay() {
    if (
      config.local &&
      !(await Taro.showModal({ title: '本地测试支付', content: '仅用于开发联调，本次不扣款。' })).confirm
    )
      return
    const p = await member<Prepay>(path + '/pay', 'POST')
    if (p.mode === 'WECHAT') {
      try {
        await Taro.requestPayment({
          timeStamp: p.timeStamp,
          nonceStr: p.nonceStr,
          package: p.package,
          signType: p.signType,
          paySign: p.paySign,
        })
      } finally {
        await member(path + '/actions', 'POST', { action: 'sync' })
        await refresh()
      }
    } else await refresh()
  }
  return (
    <View className="pad">
      <View className="wallet">
        <Text className="heading">{labels[o.status]}</Text>
        <View className="gap">{amount(o)}</View>
      </View>
      {o.redeemCode && (
        <View className="block">
          <Text className="small">请向所选门店店员出示核销码</Text>
          <Text className="code" selectable>
            {o.redeemCode}
          </Text>
        </View>
      )}
      <View className="block">
        {o.storeId ? (
          <Row
            title={o.storeName}
            end="导航"
            onClick={() =>
              action.run(async () => {
                const r = await request<{ store: Store }>('/stores/' + o.storeId)
                await mapStore(r.store)
              })
            }
          />
        ) : (
          <>
            <Text>
              {o.receiver}　{o.phone}
            </Text>
            <View className="small">{o.address}</View>
          </>
        )}
        {o.tracking && <Row title="物流" end={o.tracking} />}
      </View>
      <View className="block">
        {d.lines.map((l) => (
          <View className="flex gap" key={l.itemId}>
            <Image className="thumb" src={media(l.image)} />
            <View className="grow">
              {l.name}
              <View className="small">{l.spec}</View>
            </View>
            × {l.quantity}
          </View>
        ))}
        <Row title="合计" end={amount(o)} />
        <Text className="small" selectable>
          订单号　{o.id}
        </Text>
        <View className="small">下单　{dateTime(o.createdAt)}</View>
        {eligible > 0 &&
          o.eligibleAt != null &&
          !['REFUNDED', 'REFUND_REQUESTED', 'REFUNDING'].includes(o.status) && (
            <View className="small gap">
              本单套餐上限 {eligible.toLocaleString()} 积分。付款满 24 小时（{dateTime(o.eligibleAt)}
              ）后计入有效订单。
            </View>
          )}
      </View>
      <View className="block">
        <Text className="itemname">订单进度</Text>
        {d.events.map((e, i) => (
          <Row key={i} title={labels[e.status]} end={dateTime(e.occurredAt)} />
        ))}
      </View>
      <View className="vert">
        {o.status === 'WAIT_PAY' && (
          <Button className="primary" disabled={action.busy} onClick={() => action.run(pay)}>
            {config.local ? '本地测试支付' : '微信支付'}
          </Button>
        )}
        {(o.status === 'WAIT_PAY' || (o.kind === 'GIFT' && ['PAID', 'WAIT_VERIFY'].includes(o.status))) && (
          <Button
            className="ghost"
            disabled={action.busy}
            onClick={() =>
              action.run(() => invoke('cancel', o.kind === 'GIFT' ? '取消兑换并退分' : '取消订单'))
            }
          >
            取消{o.kind === 'GIFT' ? '兑换' : '订单'}
          </Button>
        )}
        {o.kind === 'SALE' && ['PAID', 'SHIPPED', 'DONE'].includes(o.status) && (
          <Button
            className="ghost"
            disabled={action.busy}
            onClick={() => action.run(() => invoke('refund', '申请退款'))}
          >
            申请退款
          </Button>
        )}
        {o.status === 'SHIPPED' && (
          <Button
            className="primary"
            disabled={action.busy}
            onClick={() => action.run(() => invoke('receive', '确认已收到商品'))}
          >
            确认收货
          </Button>
        )}
        <Button
          className="ghost"
          disabled={action.busy}
          onClick={() =>
            action.run(async () => {
              await member(path + '/actions', 'POST', { action: 'sync' })
              await refresh()
              tip('已刷新')
            })
          }
        >
          刷新状态
        </Button>
      </View>
    </View>
  )
}
