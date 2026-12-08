import { useState } from 'react'
import { Button, Input, View } from '@tarojs/components'
import { request, usePageData } from '../../api'
import { Empty, Icon, Notice, Tiles } from '../../ui'
import type { Item } from '../../types'
export default function Search() {
  const [query, set] = useState('')
  const { data, error, refresh } = usePageData(() =>
    request<Item[]>('/items?kind=SALE&grouped=true&q=' + encodeURIComponent(query.trim())),
  )
  return (
    <View className="pad searchPage">
      <View className="inputSearch"><Icon name="Search" small/>
        <Input
          className="search"
          focus
          confirmType="search"
          placeholder="商品名称"
          value={query}
          onInput={(e) => set(e.detail.value)}
          onConfirm={() => refresh()}
        />
        <Button className="plainButton" onClick={refresh}>
          搜索
        </Button>
      </View>
      <View className="gap">
        {data && !error ? (data.length?<Tiles items={data} />:<Empty>没有找到相关商品，试试其他名称。</Empty>) : <Notice error={error} retry={refresh} />}
      </View>
    </View>
  )
}
