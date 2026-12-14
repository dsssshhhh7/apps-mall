import { Voucher } from './Voucher'
import { useEffect, useState } from 'react'
import { NavigationHost } from '../../NavigationHost'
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
  const { data, error, refresh } = usePageData(async () => {
    const d = await member<OrderDetail>(path)
    const drift = d.serverTime ? d.serverTime - Date.now() : 0
    return { d, drift, config: await info() }
  })
  const action = useAction()
  const [choosing, choose] = useState(false),
    [quantities, setQuantities] = useState<Record<string, number>>({})
  const [returnKey, setReturnKey] = useState('')
  const [deviceNow, setNow] = useState(Date.now)
  const now = deviceNow + (data?.drift || 0)
  const refundLimit = data?.d.order.refundUntil,
    validUntil = data?.d.voucherExpiresAt
  Taro.useDidShow(() => setNow(Date.now()))
  useEffect(() => {
    const next = Math.min(
      ...[refundLimit, validUntil].filter((t): t is number => typeof t === 'number' && t > now),
    )
    if (!Number.isFinite(next)) return
    const timer = setTimeout(() => setNow(Date.now()), Math.min(next - now, 86400000))
    return () => clearTimeout(timer)
  }, [now, refundLimit, validUntil])
  if (!data || error) return <Notice error={error} retry={refresh} />
  const { d, config } = data,
    o = d.order,
    eligible = d.lines.reduce(
      (s, l) =>
        s +
        (l.capPoints / l.quantity) *
          (l.quantity - (d.returned?.find((r) => r.itemId === l.itemId)?.quantity || 0)),
      0,
    )
  async function invoke(key: string, title: string) {
    const answer = await Taro.showModal({
      title,
      content: key === 'refund' ? '本次申请退回本单所有剩余可退商品。' : '确认进行此操作？',
    })
    if (!answer.confirm) return
    await member(path + '/actions', 'POST', { action: key })
    await refresh()
  }
  const left = (itemId: string, qty: number) =>
    qty - (d.returned?.find((r) => r.itemId === itemId)?.quantity || 0)
  const canRefund =
    o.kind === 'SALE' &&
    !!o.refundUntil &&
    now < o.refundUntil &&
    ['PAID', 'SHIPPED', 'DONE'].includes(o.status)
  async function submitPartial() {
    const lines = Object.entries(quantities)
      .filter(([, n]) => n > 0)
      .map(([itemId, quantity]) => ({ itemId, quantity }))
    if (!lines.length) {
      tip('请选择要退的商品数量')
      return
    }
    const total = d.lines.reduce((sum, l) => sum + l.priceFen * (quantities[l.itemId] || 0), 0)
    if (
      !(
        await Taro.showModal({
          title: '确认退货',
          content: '本次申请退回 ' + (total / 100).toFixed(2) + ' 元。',
        })
      ).confirm
    )
      return
    await member(path + '/returns', 'POST', { requestKey: returnKey, lines })
    choose(false)
    setQuantities({})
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
    <View className="pad orderPage">
      <NavigationHost store={d.pickupStore} />
      <View className="wallet">
        <Text className="heading">{labels[o.status]}</Text>
        <View className="gap">{amount(o)}</View>
        {canRefund && <Text className="small">退单截止　{dateTime(o.refundUntil!)}（北京时间）</Text>}
      </View>
      {o.redeemCode && (!d.voucherExpiresAt || now < d.voucherExpiresAt) && (
        <Voucher code={o.redeemCode} expires={d.voucherExpiresAt} />
      )}
      {d.voucherExpiresAt != null && now >= d.voucherExpiresAt && o.status === 'WAIT_VERIFY' && (
        <View className="block">凭证已到期，积分退回处理中。</View>
      )}
      <View className="block">
        {o.storeId ? (
          <Row
            title={o.storeName}
            end="导航"
            onClick={() =>
              action.run(async () => {
                const store = d.pickupStore || (await request<{ store: Store }>('/stores/' + o.storeId)).store
                await mapStore(store)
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
        {d.parcels?.length > 1
          ? d.parcels.map((p) => (
              <Row
                key={p.merchantId}
                title={p.merchantName}
                end={p.tracking || '待发货'}
                onClick={p.tracking ? () => Taro.setClipboardData({ data: p.tracking }) : undefined}
              />
            ))
          : o.tracking && (
              <Row
                title="物流"
                end={o.tracking}
                onClick={() => Taro.setClipboardData({ data: o.tracking })}
              />
            )}
      </View>
      <View className="block">
        {d.lines.map((l) => (
          <View className="flex gap" key={l.itemId}>
            <Image className="thumb" src={media(l.image)} />
            <View className="grow">
              {l.name}
              <View className="small">{l.spec}</View>
              {d.kits?.some((k) => k.itemId === l.itemId) && (
                <View className="small">装箱清单　{d.kits.find((k) => k.itemId === l.itemId)?.contents}</View>
              )}
            </View>
            × {l.quantity}
          </View>
        ))}
        <Row title="合计" end={amount(o)} />
        <View className="receiptNumber" onClick={() => Taro.setClipboardData({ data: o.id })}>
          <Text className="small grow" selectable>
            订单号　{o.id}
          </Text>
          <Text className="textAction">复制</Text>
        </View>
        <View className="small">下单　{dateTime(o.createdAt)}</View>
        {!canRefund && o.refundUntil && (
          <View className="small">退单截止　{dateTime(o.refundUntil)}（北京时间）</View>
        )}
        {eligible > 0 &&
          o.eligibleAt != null &&
          !['REFUNDED', 'REFUND_REQUESTED', 'REFUNDING'].includes(o.status) && (
            <View className="small gap">
              本单套餐上限 {eligible.toLocaleString()} 积分。所属营业日在 {dateTime(o.eligibleAt)} 统一结算。
            </View>
          )}
      </View>
      <View className="block orderHistory">
        <Text className="itemname">订单进度</Text>
        {d.events.map((e, i) => (
          <Row key={i} title={labels[e.status]} end={dateTime(e.occurredAt)} />
        ))}
      </View>
      {!!d.refunds?.length && (
        <View className="block">
          <Text className="itemname">退款记录</Text>
          {d.refunds.map((r) => (
            <Row
              key={r.id}
              title={(r.completedAt ? '已退回' : '申请中') + ' ¥' + (r.amountFen / 100).toFixed(2)}
              end={dateTime(r.requestedAt)}
            />
          ))}
        </View>
      )}
      <View className="vert">
        {o.status === 'WAIT_PAY' && (
          <Button
            className="primary"
            disabled={action.busy || config.payment === 'UNCONFIGURED'}
            onClick={() => action.run(pay)}
          >
            {config.local ? '本地测试支付' : config.payment === 'UNCONFIGURED' ? '支付暂未开放' : '微信支付'}
          </Button>
        )}
        {(o.status === 'WAIT_PAY' ||
          (o.kind === 'GIFT' &&
            ['PAID', 'WAIT_VERIFY'].includes(o.status) &&
            !d.parcels?.some((p) => p.shippedAt))) && (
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
        {canRefund && (
          <Button
            className="ghost"
            disabled={action.busy}
            onClick={() => action.run(() => invoke('refund', '申请退款'))}
          >
            申请退款
          </Button>
        )}
        {canRefund && d.lines.reduce((sum, l) => sum + left(l.itemId, l.quantity), 0) > 1 && (
          <Button
            className="ghost"
            disabled={action.busy}
            onClick={() => {
              if (!choosing) {
                setReturnKey(Date.now().toString(36) + Math.random().toString(36).slice(2))
                setQuantities({})
              }
              choose(!choosing)
            }}
          >
            {choosing ? '收起选项' : '选择部分商品退单'}
          </Button>
        )}
        {canRefund && choosing && (
          <View className="block">
            {d.lines
              .filter((l) => left(l.itemId, l.quantity) > 0)
              .map((l) => (
                <View className="between gap" key={l.itemId}>
                  <Text>{l.name}</Text>
                  <View className="qty">
                    <Button
                      size="mini"
                      disabled={!quantities[l.itemId]}
                      onClick={() =>
                        setQuantities({ ...quantities, [l.itemId]: (quantities[l.itemId] || 0) - 1 })
                      }
                    >
                      −
                    </Button>
                    <Text>{quantities[l.itemId] || 0}</Text>
                    <Button
                      size="mini"
                      disabled={(quantities[l.itemId] || 0) >= left(l.itemId, l.quantity)}
                      onClick={() =>
                        setQuantities({ ...quantities, [l.itemId]: (quantities[l.itemId] || 0) + 1 })
                      }
                    >
                      +
                    </Button>
                  </View>
                </View>
              ))}
            <Button className="primary gap" disabled={action.busy} onClick={() => action.run(submitPartial)}>
              提交所选退单
            </Button>
          </View>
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
