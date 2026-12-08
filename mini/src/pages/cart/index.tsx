import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Text, View } from '@tarojs/components'
import { cart, checkout, go, media, request, saveCart, tab, tip } from '../../api'
import { Empty } from '../../ui'
import { yuan, type Item, type BuyLine } from '../../types'
export default function Cart() {
  const [list, set] = useState<BuyLine[]>([])
  Taro.useDidShow(() => {
    set(cart())
    request<Item[]>('/items?kind=SALE')
      .then((items) => {
        const fresh = cart().map((r) => ({
          ...r,
          item: items.find((i) => i.id === r.item.id) ?? { ...r.item, listed: false },
        }))
        saveCart(fresh)
        set(fresh)
      })
      .catch(tip)
  })
  function change(i: number, n: number) {
    const next = list.map((r, j) => (j === i ? { ...r, quantity: n } : r)).filter((r) => r.quantity > 0)
    saveCart(next)
    set(next)
  }
  return (
    <View className="pad cartPage">
      {list.length ? (
        list.map((r, i) => (
          <View className="block" key={r.item.id}>
            <View className="flex" onClick={() => go('item', { id: r.item.id })}>
              <Image className="thumb" src={media(r.item.image)} />
              <View className="grow">
                <Text className="itemname">{r.item.name}</Text>
                <View className="muted">{r.item.spec}</View>
              </View>
              <Text className="price">{yuan(r.item.priceFen)}</Text>
            </View>
            <View className="between gap">
              <Text className="textAction" onClick={() => change(i, 0)}>
                移除
              </Text>
              <View className="qty">
                <Button disabled={r.quantity <= 1} onClick={() => change(i, r.quantity - 1)}>
                  −
                </Button>
                <Text>{r.quantity}</Text>
                <Button
                  disabled={r.quantity >= Math.min(99, r.item.stock)}
                  onClick={() => change(i, r.quantity + 1)}
                >
                  ＋
                </Button>
              </View>
            </View>
            {(!r.item.listed || r.item.stock < r.quantity) && <View className="small">已下架或库存不足</View>}
          </View>
        ))
      ) : (
        <Empty>
          <View>购物车暂无商品</View>
          <Button className="ghost gap" onClick={() => tab('shop')}>
            去购物
          </Button>
        </Empty>
      )}
      {!!list.length && (
        <View className="sticky cartFoot"><View><Text className="small">合计</Text><View className="price">{yuan(list.reduce((s,r)=>s+r.quantity*r.item.priceFen,0))}</View></View><Button
          className="primary"
          disabled={list.some((r) => !r.item.listed || r.item.stock < r.quantity)}
          onClick={() => checkout(list, true)}
        >
          去结算
        </Button></View>
      )}
    </View>
  )
}
