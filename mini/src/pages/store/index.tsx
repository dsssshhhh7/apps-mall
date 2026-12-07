import Taro from '@tarojs/taro'
import { Button, Image, Text, View } from '@tarojs/components'
import { mapStore, media, request, usePageData } from '../../api'
import { Notice, Tiles } from '../../ui'
import type { Store, Item } from '../../types'
export default function StorePage() {
  const id = Taro.useRouter().params.id || ''
  const { data, error, refresh } = usePageData(() =>
    request<{ store: Store; items: Item[] }>('/stores/' + id),
  )
  if (!data || error) return <Notice error={error} retry={refresh} />
  const s = data.store
  return (
    <View className="pad">
      <Image className="album" src={media(s.image)} mode="aspectFill" />
      <Text className="heading">{s.name}</Text>
      <View className="muted gap">
        {s.hours}　{s.city}
      </View>
      <View className="gap">{s.address}</View>
      <Button className="primary gap" onClick={() => mapStore(s)}>
        导航到店
      </Button>
      <View className="section">本店可兑换</View>
      <Tiles items={data.items} storeId={s.id} />
    </View>
  )
}
