import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Image, Text, Video, View } from '@tarojs/components'
import { go, media, request, tab, usePageData } from '../../api'
import { Notice, Tiles } from '../../ui'
import type { Home as Content } from '../../types'

export default function Home() {
  const { data, error, refresh } = usePageData(() => request<Content>('/home'))
  const [visible, setVisible] = useState(true)
  Taro.useDidShow(() => setVisible(true))
  Taro.useDidHide(() => setVisible(false))
  if (!data || error) return <Notice error={error} retry={refresh} />
  const b = data.banner
  return (
    <View className="pad">
      {b.enabled && (
        <>
          <View className="hero">
            {visible ? (
              <Video
                id="showcase"
                src={media(b.video)}
                poster={media(b.poster)}
                objectFit="cover"
                autoplay
                muted
                loop
                controls
                showMuteBtn
              />
            ) : (
              <Image src={media(b.poster)} mode="aspectFill" />
            )}
          </View>
          <View className="between gap">
            <Text className="itemname">{b.title}</Text>
            <Text className="points" onClick={() => go('item', { id: b.itemId })}>
              查看商品 ›
            </Text>
          </View>
        </>
      )}
      <View className="links">
        <View onClick={() => tab('redeem')}>
          <Image className="shortcut" src="/assets/gift-on.png" />
          积分兑换
        </View>
        <View onClick={() => tab('stores')}>
          <Image className="shortcut" src="/assets/store-on.png" />
          社区店
        </View>
      </View>
      <View className="between section">
        <Text>精选商品</Text>
        <Text className="muted" onClick={() => tab('shop')}>
          全部商品 ›
        </Text>
      </View>
      <Tiles items={data.featured} />
    </View>
  )
}
