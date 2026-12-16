import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Input, Text, View } from '@tarojs/components'
import { member, tip, useAction, usePageData } from '../../api'
import { Notice, Row } from '../../ui'
import { yuan } from '../../types'
interface Referral {
  code: string
  referrer: string
  sales: { units: number; referredFen: number }
}
export default function Referrals() {
  const { data, error, refresh } = usePageData(() => member<Referral>('/me/referral'))
  const [input, setInput] = useState(Taro.getStorageSync<string>('qiao.invitation') || ''),
    action = useAction()
  Taro.useShareAppMessage(() => ({
    title: '一起逛旭恒鸿域商城',
    path: '/pages/home/index?ref=' + encodeURIComponent(data?.code || ''),
  }))
  if (!data || error) return <Notice error={error} retry={refresh} />
  return (
    <View className="pad referralPage">
      <View className="wallet">
        <Text>推荐产生的有效销售额</Text>
        <Text className="balance">{yuan(data.sales.referredFen)}</Text>
        <Text>其中有效套餐 {data.sales.units} 份</Text>
      </View>
      <View className="block">
        <Text className="itemname">邀请朋友</Text>
        <Row title="复制我的推荐码" end="复制" onClick={() => Taro.setClipboardData({ data: data.code })} />
        {process.env.TARO_ENV === 'weapp' && (
          <Button className="primary gap" openType="share">
            分享给微信好友
          </Button>
        )}
      </View>
      <View className="block">
        <Text className="itemname">我的推荐人</Text>
        {data.referrer ? (
          <View className="gap">{data.referrer}</View>
        ) : (
          <>
            <Input
              className="field"
              value={input}
              placeholder="填写朋友的推荐码"
              onInput={(e) => setInput(e.detail.value)}
            />
            <Button
              className="ghost"
              disabled={action.busy || !input.trim()}
              onClick={() =>
                action.run(async () => {
                  await member('/me/referral', 'POST', { code: input.trim() })
                  Taro.removeStorageSync('qiao.invitation')
                  await refresh()
                  tip('已关联推荐人')
                })
              }
            >
              确认推荐人
            </Button>
          </>
        )}
      </View>
    </View>
  )
}
