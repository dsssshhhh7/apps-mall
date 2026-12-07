import { useState } from 'react'
import { Text, View } from '@tarojs/components'
import { go, member, request, usePageData } from '../../api'
import { Notice, Tiles } from '../../ui'
import type { Item, Wallet } from '../../types'
export default function Redeem() {
  const [filter, setFilter] = useState(0)
  const { data, error, refresh } = usePageData(() => request<Item[]>('/items?kind=GIFT'))
  const balance = usePageData(() => member<Wallet>('/me/wallet'))
  return (
    <View className="pad">
      <View className="wallet" onClick={() => go('wallet')}>
        <Text>可兑换积分</Text>
        <Text className="balance">{balance.data ? balance.data.balance.toLocaleString() : '—'}</Text>
        <Text>积分明细 ›</Text>
      </View>
      <View className="chips">
        {['全部', '快递到家', '到店兑换'].map((s, i) => (
          <Text key={s} className={'chip ' + (i === filter ? 'on' : '')} onClick={() => setFilter(i)}>
            {s}
          </Text>
        ))}
      </View>
      {data && !error ? (
        <Tiles
          items={data.filter(
            (i) => filter === 0 || (filter === 1 ? i.method === 'SHIP' : i.method !== 'SHIP'),
          )}
        />
      ) : (
        <Notice error={error} retry={refresh} />
      )}
    </View>
  )
}
