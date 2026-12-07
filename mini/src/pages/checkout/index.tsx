import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Input, Picker, Text, View } from '@tarojs/components'
import { go, info, member, media, request, saveCart, tip, useAction, usePageData } from '../../api'
import {
  type Address as SavedAddress,
  type BuyLine,
  type Store,
  type Wallet,
  yuan,
  itemPrice,
  delivery,
} from '../../types'
import { Empty, Notice, Row } from '../../ui'
interface Draft {
  lines: BuyLine[]
  fromCart: boolean
  storeId?: string
  requestKey: string
}
interface Address {
  receiver: string
  phone: string
  address: string
}
export default function Checkout() {
  const [draft] = useState(() => Taro.getStorageSync<Draft>('qiao.checkout'))
  const [place, setPlace] = useState<Address>(
    () => Taro.getStorageSync<Address>('qiao.address') || { receiver: '', phone: '', address: '' },
  )
  const [sid, setSid] = useState(draft?.storeId || '')
  const { data, error, refresh } = usePageData(async () => {
    const config = await info()
    if (!draft?.lines?.length) return { stores: [], wallet: undefined, config }
    const i = draft.lines[0].item
    if (i.method === 'SHIP') {
      const selected = Taro.getStorageSync<SavedAddress>('qiao.selected-address')
      if (selected) {
        setPlace(selected)
        Taro.removeStorageSync('qiao.selected-address')
      } else if (!place.receiver && !place.address) {
        const saved = await member<SavedAddress[]>('/me/addresses')
        if (saved[0]) setPlace(saved[0])
      }
    }
    let stores: Store[] = []
    if (i.method !== 'SHIP') {
      const [all, detail] = await Promise.all([
        request<Store[]>('/stores'),
        request<{ storeIds: string[] }>('/items/' + i.id),
      ])
      stores = all.filter((s) => detail.storeIds.includes(s.id))
    }
    return { stores, wallet: i.kind === 'GIFT' ? await member<Wallet>('/me/wallet') : undefined, config }
  })
  const action = useAction()
  if (!draft?.lines?.length) return <Empty>请先选择商品</Empty>
  if (!data || error) return <Notice error={error} retry={refresh} />
  const first = draft.lines[0].item,
    gift = first.kind === 'GIFT',
    ship = first.method === 'SHIP'
  const store = data.stores.find((x) => x.id === sid) || data.stores[0]
  const total = draft.lines.reduce((sum, l) => sum + (gift ? l.item.points : l.item.priceFen) * l.quantity, 0)
  async function submit() {
    if (ship && (!place.receiver.trim() || !/^1\d{10}$/.test(place.phone) || !place.address.trim())) {
      tip('请填写收件人、11 位手机号和详细地址')
      return
    }
    if (!ship && !store) {
      tip('请选择适用门店')
      return
    }
    const { id } = await member<{ id: string }>('/me/orders', 'POST', {
      requestKey: draft.requestKey,
      storeId: ship ? null : store.id,
      ...place,
      lines: draft.lines.map(({ item, quantity }) => ({
        itemId: item.id,
        quantity,
        expectedPriceFen: item.priceFen,
        expectedPoints: item.points,
      })),
    })
    if (ship) Taro.setStorageSync('qiao.address', place)
    if (draft.fromCart) saveCart([])
    Taro.removeStorageSync('qiao.checkout')
    await Taro.redirectTo({ url: '/pages/order/index?id=' + id })
  }
  return (
    <View className="pad">
      <View className="block">
        <View className="between">
          <Text className="itemname">{ship ? '收货地址' : '领取门店'}</Text>
          {ship && (
            <Text className="points" onClick={() => go('addresses', { choose: '1' })}>
              从地址簿选择 ›
            </Text>
          )}
        </View>
        {ship ? (
          <>
            {(
              [
                ['receiver', '收件人'],
                ['phone', '手机号'],
                ['address', '省市区、街道及门牌号'],
              ] as const
            ).map(([k, label]) => (
              <Input
                key={k}
                className="field"
                placeholder={label}
                type={k === 'phone' ? 'number' : 'text'}
                maxlength={k === 'phone' ? 11 : k === 'receiver' ? 50 : 240}
                value={place[k]}
                onInput={(e) => setPlace({ ...place, [k]: e.detail.value })}
              />
            ))}
          </>
        ) : (
          <Picker
            mode="selector"
            range={data.stores.map((s) => s.city + ' · ' + s.name)}
            onChange={(e) => setSid(data.stores[Number(e.detail.value)].id)}
          >
            <View className="line">{store?.name || '无适用门店'} ▾</View>
            <Text className="small">{store?.address}</Text>
          </Picker>
        )}
      </View>
      {draft.lines.map((l) => (
        <View className="block flex" key={l.item.id}>
          <Image className="thumb" src={media(l.item.image)} />
          <View className="grow">
            <Text>{l.item.name}</Text>
            <View className="small">
              {l.item.spec} · {itemPrice(l.item)}
            </View>
          </View>
          × {l.quantity}
        </View>
      ))}
      <View className="block">
        <Row title="领取方式" end={delivery[first.method]} />
        {gift && <Row title="可用积分" end={String(data.wallet?.balance ?? 0)} />}
        <Row title={gift ? '本次扣除' : '合计（含运费）'} end={gift ? total + ' 积分' : yuan(total)} />
      </View>
      <Text className="small">
        {gift
          ? '兑换不再参与分红，履约前取消可退分。'
          : data.config.local
            ? '本地联调订单，付款步骤使用测试支付。'
            : '提交订单后可使用微信支付。'}
      </Text>
      <Button
        className="primary gap"
        loading={action.busy}
        disabled={action.busy || (gift && total > (data.wallet?.balance ?? 0))}
        onClick={() => action.run(submit)}
      >
        {gift ? '确认兑换' : '提交订单'}
      </Button>
    </View>
  )
}
