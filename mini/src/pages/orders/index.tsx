import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Image, Text, View } from '@tarojs/components'
import { go, media, member, useAction, usePageData } from '../../api'
import { amount, dateTime, labels, type Summary } from '../../types'
import { Empty, Notice } from '../../ui'
export default function Orders() {
  const [filter, setFilter] = useState(Taro.useRouter().params.status || '')
  const [rows, setRows] = useState<Summary[]>([]),
    [page, setPage] = useState(0),
    [more, setMore] = useState(false)
  const action = useAction()
  async function fetchPage(s: string, p: number) {
    const list = await member<Summary[]>('/me/orders?status=' + s + '&page=' + p)
    setRows((old) => (p ? [...old, ...list] : list))
    setPage(p)
    setMore(list.length === 30)
    setFilter(s)
    return true
  }
  const { data, error, refresh } = usePageData(() => fetchPage(filter, 0))
  return (
    <View className="pad ordersPage">
      <View className="chips">
        {['', 'WAIT_PAY', 'PAID', 'SHIPPED', 'WAIT_VERIFY', 'DONE', 'AFTERSALE', 'CANCELED'].map((s) => (
          <Text
            key={s}
            className={'chip ' + (s === filter ? 'on' : '')}
            onClick={() =>
              action.run(async () => {
                await fetchPage(s, 0)
              })
            }
          >
            {s === 'AFTERSALE' ? '售后退款' : labels[s] || '全部'}
          </Text>
        ))}
      </View>
      {!data || error ? (
        <Notice error={error} retry={refresh} />
      ) : rows.length ? (
        rows.map((o) => (
          <View className="block orderCard" key={o.id} onClick={() => go('order', { id: o.id })}>
            <View className="between small">
              <Text>{o.kind === 'SALE' ? '公司自营' : '积分兑换'}</Text>
              <Text className={'statusText state'+o.status}>{labels[o.status]}</Text>
            </View>
            <View className="flex gap">
              <Image className="thumb" src={media(o.image)} />
              <View className="grow">
                <View>{o.itemName}</View>
                <Text className="small">
                  共 {o.quantity} 件 · {dateTime(o.createdAt)}
                </Text>
              </View>
            </View>
            <View className="between gap orderFoot">
              <Text className="small">查看详情 ›</Text>
              <Text>{amount(o)}</Text>
            </View>
          </View>
        ))
      ) : (
        <Empty>暂无相关订单</Empty>
      )}
      {more && (
        <Button
          className="ghost"
          loading={action.busy}
          onClick={() =>
            action.run(async () => {
              await fetchPage(filter, page + 1)
            })
          }
        >
          加载更多
        </Button>
      )}
    </View>
  )
}
