import { useState } from 'react'
import { Button, Input, View } from '@tarojs/components'
import { request, usePageData } from '../../api'
import { Notice, Tiles } from '../../ui'
import type { Item } from '../../types'
export default function Search() {
  const [query, set] = useState('')
  const { data, error, refresh } = usePageData(() =>
    request<Item[]>('/items?kind=SALE&q=' + encodeURIComponent(query.trim())),
  )
  return (
    <View className="pad">
      <View className="flex">
        <Input
          className="search"
          focus
          confirmType="search"
          placeholder="商品名称"
          value={query}
          onInput={(e) => set(e.detail.value)}
          onConfirm={() => refresh()}
        />
        <Button className="ghost" onClick={refresh}>
          搜索
        </Button>
      </View>
      <View className="gap">
        {data && !error ? <Tiles items={data} /> : <Notice error={error} retry={refresh} />}
      </View>
    </View>
  )
}
