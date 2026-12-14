import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Picker, Text, View } from '@tarojs/components'
import { cart, checkout, go, media, member, request, saveCart, tip, usePageData } from '../../api'
import { delivery, itemPrice, type Item, type Store, type Wallet, type ItemOptions } from '../../types'
import { Icon, Notice } from '../../ui'
export default function Product() {
  const route = Taro.useRouter().params
  const { data, error, refresh } = usePageData(async () => {
    const detail = await request<{
      item: Item
      storeIds: string[]
      options: ItemOptions
      variants: { id: string; spec: string }[]
      fulfiller: string
    }>('/items/' + route.id)
    const shops = detail.storeIds.length
      ? (await request<Store[]>('/stores')).filter((s) => detail.storeIds.includes(s.id))
      : []
    const wallet =
      detail.item.kind === 'GIFT' ? await member<Wallet>('/me/wallet').catch(() => undefined) : undefined
    return {
      i: detail.item,
      shops,
      wallet,
      options: detail.options,
      variants: detail.variants,
      fulfiller: detail.fulfiller,
    }
  })
  const [count, set] = useState(1),
    [store, setStore] = useState(route.storeId || '')
  if (!data || error) return <Notice error={error} retry={refresh} />
  const { i, shops } = data,
    s = store ? shops.find((entry) => entry.id === store) : shops[0],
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
    <View className="itemPage">
      <Image className="productHero" src={media(i.image)} mode="aspectFill" />
      <View className="pad productBody">
        <Text className="small">{gift ? delivery[i.method] : '自营商品'}</Text>
        <View className="heading gap">{i.name}</View>
        <Text className={gift ? 'points' : 'price'}>{itemPrice(i)}</Text>
        <View className="muted gap">{i.description}</View>
        {data.options.packList && (
          <View className="block">
            <Text className="itemname">每套装箱清单</Text>
            <View className="gap">{data.options.packList}</View>
          </View>
        )}
        <View className="block gap">
          <View className="between">
            {data.variants.length > 1 ? (
              <Picker
                mode="selector"
                range={data.variants.map((v) => v.spec)}
                value={data.variants.findIndex((v) => v.id === i.id)}
                onChange={(e) => {
                  const v = data.variants[Number(e.detail.value)]
                  if (v && v.id !== i.id)
                    Taro.redirectTo({
                      url:
                        '/pages/item/index?id=' +
                        encodeURIComponent(v.id) +
                        (route.storeId ? '&storeId=' + encodeURIComponent(route.storeId) : ''),
                    })
                }}
              >
                <Text className="points">规格　{i.spec} ▾</Text>
              </Picker>
            ) : (
              <Text>{i.spec}</Text>
            )}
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
              disabled={!shops.length}
              value={Math.max(
                0,
                shops.findIndex((entry) => entry.id === s?.id),
              )}
              onChange={(e) => {
                const selected = shops[Number(e.detail.value)]
                if (selected) setStore(selected.id)
              }}
            >
              <View className="line">
                适用门店　{s?.name || (shops.length ? '请选择门店' : '暂无门店')}
                {!!shops.length && <Text className="small">▾</Text>}
              </View>
            </Picker>
          )}
        </View>
        {(i.method !== 'SHIP' || data.fulfiller) && (
          <View className="small gap">
            履约方　{i.method === 'SHIP' ? data.fulfiller : s?.name || '所选门店'}
          </View>
        )}
        {!!data.options.validDays && (
          <View className="small">凭证有效期　兑换后 {data.options.validDays} 天，到期未使用退分</View>
        )}
        {data.options.certificateNo && (
          <View className="small gap">注册或备案信息　{data.options.certificateNo}</View>
        )}
        {data.options.certificateImage && (
          <Image
            className="album"
            src={media(data.options.certificateImage)}
            mode="aspectFit"
            onClick={() => Taro.previewImage({ urls: [media(data.options.certificateImage)] })}
          />
        )}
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
          <Button className="ghost cartShortcut" onClick={() => go('cart')}>
            <Icon name="ShoppingBag" small />
            购物车
          </Button>
        )}
        {!gift && i.priceFen > 0 && (
          <Button className="ghost rowbtn addItem" disabled={!i.stock} onClick={add}>
            加入购物车
          </Button>
        )}
        <Button
          className="primary rowbtn"
          disabled={count > i.stock || (!gift && !i.priceFen) || tooFew || (i.method !== 'SHIP' && !s)}
          onClick={() => checkout([{ item: i, quantity: count }], false, s?.id)}
        >
          {tooFew
            ? '可兑换积分不足'
            : count > i.stock
              ? i.stock
                ? '库存不足'
                : '暂无库存'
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
