import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Input, Picker, Text, View } from '@tarojs/components'
import { go, mapStore, media, request, usePageData, tip } from '../../api'
import { Notice, Empty } from '../../ui'
import type { Store } from '../../types'
function distance(lat: number, lon: number, s: Store) {
  const rad = Math.PI / 180
  const a =
    Math.sin(((lat - s.latitude) * rad) / 2) ** 2 +
    Math.cos(lat * rad) * Math.cos(s.latitude * rad) * Math.sin(((lon - s.longitude) * rad) / 2) ** 2
  return 12742 * Math.asin(Math.min(1, Math.sqrt(a)))
}
export default function Stores() {
  const { data, error, refresh } = usePageData(() => request<Store[]>('/stores'))
  const [q, setQ] = useState(''),
    [city, setCity] = useState('全国'),
    [pos, setPos] = useState<{ latitude: number; longitude: number }>()
  if (!data || error) return <Notice error={error} retry={refresh} />
  const cities = ['全国', ...new Set(data.map((s) => s.city))]
  const matches = data
    .filter((s) => (city === '全国' || city === s.city) && (s.name + s.address).includes(q.trim()))
    .map((s) => ({ s, km: pos ? distance(pos.latitude, pos.longitude, s) : undefined }))
    .sort((a, b) => (a.km ?? 0) - (b.km ?? 0))
  return (
    <View className="pad">
      <View className="flex">
        <Picker
          mode="selector"
          range={cities}
          value={cities.indexOf(city)}
          onChange={(e) => setCity(cities[Number(e.detail.value)])}
        >
          <Text>{city} ▾</Text>
        </Picker>
        <Input
          className="search"
          placeholder="门店名或地址"
          value={q}
          onInput={(e) => setQ(e.detail.value)}
        />
      </View>
      <View className="between section">
        <Text>{matches.length} 家门店</Text>
        <Text
          className="muted"
          onClick={() =>
            (process.env.TARO_ENV === 'h5'
              ? import('../../native.h5').then((n) => n.locationForStores())
              : Taro.getLocation({ type: 'gcj02' })
            )
              .then(setPos)
              .catch(() => tip('可手动选城查看门店'))
          }
        >
          {pos ? '按距离排序' : '使用定位'}
        </Text>
      </View>
      {matches.map(({ s, km }) => (
        <View className="store" key={s.id}>
          <View onClick={() => go('store', { id: s.id })}>
            <Image className="album" src={media(s.image)} mode="aspectFill" />
            <View className="between">
              <Text className="itemname">{s.name}</Text>
              <Text className="small">{km !== undefined ? km.toFixed(1) + ' km' : s.city}</Text>
            </View>
            <Text className="small">
              {s.city} · {s.address}
            </Text>
          </View>
          <View className="between gap">
            <Text className="points" onClick={() => go('store', { id: s.id })}>
              门店详情 ›
            </Text>
            <Button className="ghost" onClick={() => mapStore(s)}>
              导航到店
            </Button>
          </View>
        </View>
      ))}
      {!matches.length && <Empty>没有匹配的门店</Empty>}
    </View>
  )
}
