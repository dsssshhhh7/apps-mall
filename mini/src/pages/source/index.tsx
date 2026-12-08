import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Text, View } from '@tarojs/components'
import { go, member, usePageData, useAction } from '../../api'
import { Empty, Notice } from '../../ui'
export default function Source() {
  const ref = Taro.useRouter().params.ref || '',
    [page, turn] = useState(0)
  const path = '/me/ledger/source?ref=' + encodeURIComponent(ref) + '&page='
  type Receipt = { reason: string; sources: { title: string; detail: string; orderId: string }[] }
  const [rows, set] = useState<Receipt | null>(null),
    a = useAction()
  async function load(n: number) {
    const detail = await member<Receipt>(path + n)
    set(detail)
    turn(n)
    return true
  }
  const r = usePageData(() => load(0))
  if (!rows || r.error) return <Notice error={r.error} retry={r.refresh} />
  return (
    <View className="pad sourcePage">
      <View className="block">
        <Text className="itemname">{rows.reason}</Text>
        {rows.sources.map((x, i) => (
          <View
            className="line"
            key={i}
            onClick={() => {
              if (x.orderId) go('order', { id: x.orderId })
            }}
          >
            <View className="grow">
              {x.title}
              <View className="small">{x.detail}</View>
            </View>
            {x.orderId && <Text className="points">原单 ›</Text>}
          </View>
        ))}
        {!rows.sources.length && <Empty>本笔账单已按所示依据登记</Empty>}
      </View>
      <View className="between">
        {page > 0 && (
          <Button
            className="ghost"
            disabled={a.busy}
            onClick={() =>
              a.run(async () => {
                await load(page - 1)
              })
            }
          >
            上一页
          </Button>
        )}
        {rows.sources.length === 40 && (
          <Button
            className="ghost"
            disabled={a.busy}
            onClick={() =>
              a.run(async () => {
                await load(page + 1)
              })
            }
          >
            下一页
          </Button>
        )}
      </View>
    </View>
  )
}
