import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Input, Picker, Text, View } from '@tarojs/components'
import { cart, go, info, member, media, request, saveCart, tip, useAction, usePageData } from '../../api'
import {
  type Address as SavedAddress,
  type BuyLine,
  type Item,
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
  const [draft, setDraft] = useState(() => Taro.getStorageSync<Draft>('qiao.checkout'))
  const [place, setPlace] = useState<Address>(
    () => Taro.getStorageSync<Address>('qiao.address') || { receiver: '', phone: '', address: '' },
  )
  const [sid, setSid] = useState(draft?.storeId || '')
  const { data, error, refresh } = usePageData(async () => {
    const config = await info()
    if (!draft?.lines?.length) return { stores: [], wallet: undefined, config, items: [] as Item[] }
    const quote = await request<{ items: Item[]; allowedStores: string[] }>('/checkout/quote', 'POST', {
      ids: draft.lines.map((l) => l.item.id),
    })
    const i = quote.items.find((v) => v.id === draft.lines[0].item.id) || draft.lines[0].item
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
      const all = await request<Store[]>('/stores')
      stores = all.filter((s) => quote.allowedStores.includes(s.id))
    }
    return {
      stores,
      wallet: i.kind === 'GIFT' ? await member<Wallet>('/me/wallet') : undefined,
      config,
      items: quote.items,
    }
  })
  const action = useAction()
  if (!draft?.lines?.length) return <Empty>请先选择商品</Empty>
  if (!data || error) return <Notice error={error} retry={refresh} />
  const live = draft.lines.map((l) => ({
    quantity: l.quantity,
    item: data.items.find((i) => i.id === l.item.id) || { ...l.item, listed: false },
  }))
  const changed = live.some(
    (l, i) =>
      l.item.priceFen !== draft.lines[i].item.priceFen ||
      l.item.points !== draft.lines[i].item.points ||
      l.item.method !== draft.lines[i].item.method,
  )
  const unavailable = live.some(
    (l) => !l.item.listed || l.quantity > l.item.stock || l.item.method !== live[0].item.method,
  )
  const first = live[0].item,
    gift = first.kind === 'GIFT',
    ship = first.method === 'SHIP'
  const store = sid ? data.stores.find((entry) => entry.id === sid) : data.stores[0]
  const total = live.reduce((sum, l) => sum + (gift ? l.item.points : l.item.priceFen) * l.quantity, 0)
  async function submit() {
    if (changed) {
      const next = { ...draft, lines: live }
      setDraft(next)
      Taro.setStorageSync('qiao.checkout', next)
      tip('已更新结算信息')
      return
    }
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
      storeId: ship ? null : store?.id,
      ...place,
      lines: draft.lines.map(({ item, quantity }) => ({
        itemId: item.id,
        quantity,
        expectedPriceFen: item.priceFen,
        expectedPoints: item.points,
      })),
    }).catch(async (e) => {
      await refresh()
      throw e
    })
    if (ship) Taro.setStorageSync('qiao.address', place)
    if (draft.fromCart)
      saveCart(
        cart()
          .map((r) => ({
            ...r,
            quantity: r.quantity - (draft.lines.find((l) => l.item.id === r.item.id)?.quantity || 0),
          }))
          .filter((r) => r.quantity > 0),
      )
    Taro.removeStorageSync('qiao.checkout')
    await Taro.redirectTo({ url: '/pages/order/index?id=' + id })
  }
  return (
    <View className="pad checkoutPage">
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
              <View key={k}>
                <Text className="fieldCaption">{label}</Text>
                <Input
                  className="field"
                  placeholder={label}
                  type={k === 'phone' ? 'number' : 'text'}
                  maxlength={k === 'phone' ? 11 : k === 'receiver' ? 50 : 240}
                  value={place[k]}
                  onInput={(e) => setPlace({ ...place, [k]: e.detail.value })}
                />
              </View>
            ))}
          </>
        ) : (
          <Picker
            mode="selector"
            range={data.stores.map((s) => s.city + ' · ' + s.name)}
            disabled={!data.stores.length}
            value={Math.max(
              0,
              data.stores.findIndex((entry) => entry.id === store?.id),
            )}
            onChange={(e) => {
              const selected = data.stores[Number(e.detail.value)]
              if (selected) setSid(selected.id)
            }}
          >
            <View className="line">
              {store?.name || (data.stores.length ? '请选择门店' : '无适用门店')}
              {!!data.stores.length && <Text className="small">▾</Text>}
            </View>
            {store && <Text className="small">{store.address}</Text>}
          </Picker>
        )}
        {!ship && sid && !store && data.stores.length > 0 && (
          <Text className="small">原选门店已无法领取，请重新选择。</Text>
        )}
      </View>
      {live.map((l) => (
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
      {changed && (
        <View className="block">
          <Text className="itemname">结算信息有更新</Text>
          {live.map((l, i) => (
            <View className="small" key={l.item.id}>
              {l.item.name}　{itemPrice(draft.lines[i].item)} → {itemPrice(l.item)}
            </View>
          ))}
        </View>
      )}
      {unavailable && <View className="block">部分商品已下架、库存不足或领取方式已变，请返回重新选择。</View>}
      <Text className="small">
        {gift
          ? '兑换不再参与分红，履约前取消可退分。'
          : data.config.local
            ? '本地联调订单，付款步骤使用测试支付。'
            : data.config.payment === 'UNCONFIGURED'
              ? '支付暂未开放，提交后订单将保留 30 分钟。'
              : '提交订单后可使用微信支付。'}
      </Text>
      {gift && total > (data.wallet?.balance ?? 0) && (
        <View className="inlineNote">
          可兑换积分还差 {(total - (data.wallet?.balance ?? 0)).toLocaleString()} 分。
        </View>
      )}
      <View className="sticky checkoutFoot">
        <View>
          <Text className="small">{gift ? '扣除积分' : '合计'}</Text>
          <View className={gift ? 'points' : 'price'}>
            {gift ? total.toLocaleString() + ' 分' : yuan(total)}
          </View>
        </View>
        <Button
          className="primary"
          loading={action.busy}
          disabled={
            action.busy || unavailable || (!ship && !store) || (gift && total > (data.wallet?.balance ?? 0))
          }
          onClick={() => action.run(submit)}
        >
          {changed ? '按新信息确认' : gift ? '确认兑换' : '提交订单'}
        </Button>
      </View>
    </View>
  )
}
