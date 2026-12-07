import { Button, Image, Text, View } from '@tarojs/components'
import type { PropsWithChildren } from 'react'
import { go, media } from './api'
import { itemPrice, delivery, type Item } from './types'
export function Notice({ error, retry }: { error?: string; retry?: () => void }) {
  return (
    <View className="notice">
      <Text>{error || '正在加载…'}</Text>
      {error && retry && (
        <Button className="ghost" onClick={retry}>
          重新加载
        </Button>
      )}
      {error?.includes('登录') && (
        <Button className="primary gap" onClick={() => go('account', { after: 'back' })}>
          账号登录
        </Button>
      )}
      {process.env.TARO_ENV === 'h5' && error && (
        <Button className="ghost gap" onClick={() => go('account', { settings: 'service' })}>
          设置服务地址
        </Button>
      )}
    </View>
  )
}
export function Empty({ children }: PropsWithChildren) {
  return <View className="notice">{children}</View>
}
export function Tiles({ items, storeId = '' }: { items: Item[]; storeId?: string }) {
  if (!items.length) return <Empty>暂无可展示的商品</Empty>
  return (
    <View className="grid">
      {items.map((i) => (
        <View className="tile" key={i.id} onClick={() => go('item', { id: i.id, storeId })}>
          <Image className="tilepic" src={media(i.image)} mode="aspectFill" />
          <View className="tilebody">
            <Text className="small">{i.kind === 'GIFT' ? delivery[i.method] : '公司自营'}</Text>
            <Text className="itemname">{i.name}</Text>
            <Text className={i.kind === 'GIFT' ? 'points' : 'price'}>{itemPrice(i)}</Text>
          </View>
        </View>
      ))}
    </View>
  )
}
export function Row({ title, end, onClick }: { title: string; end?: string; onClick?: () => void }) {
  return (
    <View className="line" onClick={onClick}>
      <Text>{title}</Text>
      <Text className="muted">
        {end}
        {onClick ? ' ›' : ''}
      </Text>
    </View>
  )
}
