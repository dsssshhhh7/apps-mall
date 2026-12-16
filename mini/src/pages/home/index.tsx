import { useCallback, useEffect, useRef, useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Text, Video, View } from '@tarojs/components'
import { go, media, request, tab, usePageData } from '../../api'
import { Icon, Notice, Tiles } from '../../ui'
import type { Home as Content } from '../../types'

function HomeVideo({ banner, visible }: { banner: Content['banner']; visible: boolean }) {
  const [onScreen, setOnScreen] = useState(true)
  const [playback, setPlayback] = useState<'poster' | 'playing' | 'paused' | 'failed'>('poster')
  const pausedByMember = useRef(false)
  const context = useRef<Taro.VideoContext>()
  const active = visible && onScreen
  const control = useCallback((play: boolean) => {
    if (process.env.TARO_ENV === 'h5') {
      const video = document.querySelector<HTMLVideoElement>('#showcase video')
      if (play) void video?.play().catch(() => {})
      else video?.pause()
      return
    }
    const player = (context.current ??= Taro.createVideoContext(
      'showcase',
      Taro.getCurrentInstance().page ?? undefined,
    ))
    if (play) player.play()
    else player.pause()
  }, [])

  useEffect(() => {
    if (!visible) return
    if (process.env.TARO_ENV === 'h5') {
      const hero = document.querySelector('.hero')
      if (!hero || typeof IntersectionObserver === 'undefined') return
      const observer = new IntersectionObserver(([entry]) => setOnScreen(entry.isIntersecting))
      observer.observe(hero)
      return () => observer.disconnect()
    }
    const page = Taro.getCurrentInstance().page
    if (!page) return
    const observer = Taro.createIntersectionObserver(page)
    observer.relativeToViewport().observe('.hero', (entry) => setOnScreen((entry.intersectionRatio ?? 0) > 0))
    return () => observer.disconnect()
  }, [visible])

  const failed = playback === 'failed'
  useEffect(() => {
    if (!failed) control(active && !pausedByMember.current)
  }, [active, control, failed])

  return (
    <View className="homeFeature">
      <View className="hero">
        {!failed && (
          <Video
            id="showcase"
            src={media(banner.video)}
            poster={media(banner.poster)}
            objectFit="cover"
            autoplay={active && !pausedByMember.current}
            muted
            loop
            controls={false}
            showCenterPlayBtn={false}
            enableProgressGesture={false}
            onPlay={() => setPlayback('playing')}
            onPause={() => setPlayback((state) => (state === 'playing' ? 'paused' : state))}
            onError={() => setPlayback('failed')}
          />
        )}
        {(failed || playback === 'poster') && (
          <Image className="heroPoster" src={media(banner.poster)} mode="aspectFill" />
        )}
      </View>
      <View className="featureCaption">
        <View className="featureProduct" onClick={() => go('item', { id: banner.itemId })}>
          <Text className="featureName">{banner.title}</Text>
          <View className="textAction">
            <Text>查看商品</Text>
            <Icon name="ChevronRight" small />
          </View>
        </View>
        {!failed && (
          <Button
            className="videoToggle"
            onClick={() => {
              const play = playback !== 'playing'
              pausedByMember.current = !play
              control(play)
            }}
          >
            {playback === 'playing' ? '暂停视频' : '播放视频'}
          </Button>
        )}
      </View>
    </View>
  )
}

export default function Home() {
  const code = Taro.useRouter().params.ref
  Taro.useLoad(() => {
    if (code) {
      Taro.setStorageSync('qiao.invitation', code)
      go('referral')
    }
  })
  const { data, error, refresh } = usePageData(() => request<Content>('/home'))
  const [visible, setVisible] = useState(true)
  Taro.useDidShow(() => setVisible(true))
  Taro.useDidHide(() => setVisible(false))
  if (!data || error) return <Notice error={error} retry={refresh} />
  return (
    <View className="pad homePage">
      <View className="homeMast">
        <View className="wordmark">
          <Image src="/assets/system/mark.png" className="brandMark" />
          <Text>旭恒鸿域商城</Text>
        </View>
        <View className="search homesearch" onClick={() => go('search')}>
          <Icon name="Search" small />
          <Text>搜索商品</Text>
        </View>
      </View>
      {data.banner.enabled && <HomeVideo key={data.banner.video} banner={data.banner} visible={visible} />}
      <View className="links">
        <View className="quickLink" onClick={() => tab('redeem')}>
          <Icon name="Gift" />
          <Text>积分兑换</Text>
        </View>
        <View className="quickLink" onClick={() => tab('stores')}>
          <Icon name="Store" />
          <Text>附近门店</Text>
        </View>
        <View className="quickLink" onClick={() => go('orders')}>
          <Icon name="Package" />
          <Text>我的订单</Text>
        </View>
        <View className="quickLink" onClick={() => go('cart')}>
          <Icon name="ShoppingBag" />
          <Text>购物车</Text>
        </View>
      </View>
      <View className="between section">
        <Text>精选商品</Text>
        <Text className="textAction" onClick={() => tab('shop')}>
          全部商品 ›
        </Text>
      </View>
      <Tiles items={data.featured} />
    </View>
  )
}
