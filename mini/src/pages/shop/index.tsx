import { useState } from 'react'
import { Button, Input, View } from '@tarojs/components'
import { go, request, usePageData } from '../../api'
import { Notice, Tiles } from '../../ui'
import type { Item } from '../../types'
export default function Shop() {
  const [q, setQ] = useState('')
  const { data, error, refresh } = usePageData(() => request<Item[]>('/items?kind=SALE'))
  return (
    <View className="pad">
      <View className="flex">
        <Input
          className="search"
          placeholder="搜索自营商品"
          value={q}
          onInput={(e) => setQ(e.detail.value)}
        />
        <Button className="ghost" onClick={() => go('cart')}>
          购物车
        </Button>
      </View>
      <View className="section">公司自营</View>
      {data && !error ? (
        <Tiles items={data.filter((i) => i.name.includes(q.trim()))} />
      ) : (
        <Notice error={error} retry={refresh} />
      )}
    </View>
  )
}
