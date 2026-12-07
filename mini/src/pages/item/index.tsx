import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Picker, Text, View } from '@tarojs/components'
import { cart, checkout, go, media, member, request, saveCart, tip, usePageData } from '../../api'
import { delivery, itemPrice, type Item, type Store, type Wallet } from '../../types'
import { Notice } from '../../ui'
export default function Product() {
  const route = Taro.useRouter().params
  const { data, error, refresh } = usePageData(async () => {
    const detail = await request<{ item: Item; storeIds: string[] }>('/items/' + route.id)
    const shops = detail.storeIds.length
      ? (await request<Store[]>('/stores')).filter((s) => detail.storeIds.includes(s.id))
      : []
    const wallet =
      detail.item.kind === 'GIFT' ? await member<Wallet>('/me/wallet').catch(() => undefined) : undefined
    return { i: detail.item, shops, wallet }
  })
  const [count, set] = useState(1),
    [store, setStore] = useState(route.storeId || '')
  if (!data || error) return <Notice error={error} retry={refresh} />
  const { i, shops } = data,
    s = shops.find((v) => v.id === store) || shops[0],
    gift = i.kind === 'GIFT'
  const tooFew = gift && data.wallet !== undefined && data.wallet.balance < i.points * count
  function add() {
    const list = cart(),
      row = list.find((r) => r.item.id === i.id),
      qty = (row?.quantity || 0) + count
    if (qty > Math.min(i.stock, 99)) {
      tip('超出库存或单笔数量')
      return
    }
    if (row) {
      row.item = i
      row.quantity = qty
    } else list.push({ item: i, quantity: count })
    saveCart(list)
    tip('已加入购物车')
  }
  return (
    <View>
      <Image className="productHero" src={media(i.image)} mode="aspectFill" />
      <View className="pad">
        <Text className="badge">{gift ? delivery[i.method] : '公司自营'}</Text>
        <View className="heading gap">{i.name}</View>
        <Text className={gift ? 'points' : 'price'}>{itemPrice(i)}</Text>
        <View className="muted gap">{i.description}</View>
        <View className="block gap">
          <View className="between">
            <Text>{i.spec}</Text>
            <Text className="small">库存 {i.stock}</Text>
          </View>
          <View className="between gap">
            <Text>数量</Text>
            <View className="qty">
              <Button disabled={count <= 1} onClick={() => set(count - 1)}>
                −
              </Button>
              <Text>{count}</Text>
              <Button disabled={count >= Math.min(i.stock, 99)} onClick={() => set(count + 1)}>
                ＋
              </Button>
            </View>
          </View>
          {i.method !== 'SHIP' && (
            <Picker
              mode="selector"
              range={shops.map((x) => x.city + ' · ' + x.name)}
              onChange={(e) => setStore(shops[Number(e.detail.value)].id)}
            >
              <View className="line">适用门店　{s?.name || '暂无门店'} ▾</View>
            </Picker>
          )}
        </View>
        {gift && (
          <View className="small">
            兑换只使用可兑换积分，本单不参与分红。
            {data.wallet && (
              <View>
                可用 {data.wallet.balance.toLocaleString()} 积分
                {tooFew
                  ? '，还差 ' + (i.points * count - data.wallet.balance).toLocaleString() + ' 积分'
                  : ''}
              </View>
            )}
          </View>
        )}
      </View>
      <View className="sticky">
        {!gift && (
          <Button className="ghost" onClick={() => go('cart')}>
            购物车
          </Button>
        )}
        {!gift && i.priceFen > 0 && (
          <Button className="ghost rowbtn" disabled={!i.stock} onClick={add}>
            加入购物车
          </Button>
        )}
        <Button
          className="primary rowbtn"
          disabled={!i.stock || (!gift && !i.priceFen) || tooFew || (gift && i.method !== 'SHIP' && !s)}
          onClick={() => checkout([{ item: i, quantity: count }], false, s?.id)}
        >
          {tooFew
            ? '可兑换积分不足'
            : !i.stock
              ? '暂无库存'
              : gift
                ? '立即兑换'
                : i.priceFen
                  ? '立即购买'
                  : '仅供展示'}
        </Button>
      </View>
    </View>
  )
}
