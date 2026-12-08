import { useState } from 'react'
import { Button, Input, Text, View } from '@tarojs/components'
import { member, tip, useAction, usePageData } from '../../api'
import { Notice } from '../../ui'
export default function Legacy() {
  const { data, error, refresh } = usePageData(() => member<{ number: string }>('/me/legacy-member'))
  const [number, setNumber] = useState(''),
    [code, setCode] = useState(''),
    a = useAction()
  if (!data || error) return <Notice error={error} retry={refresh} />
  return (
    <View className="pad legacyPage">
      <View className="block">
        <Text className="itemname">{data.number ? '原会员已接入' : '认领历史会员'}</Text>
        {data.number ? (
          <View className="gap">原会员编号　{data.number}</View>
        ) : (
          <>
            <View className="small gap">
              填写原会员编号和运营人员核实身份后提供的认领码。历史可兑换积分仅登记一次。
            </View>
            <Text className="fieldCaption">原会员编号</Text><Input
              value={number}
              className="field"
              placeholder="原会员编号"
              maxlength={60}
              onInput={(e) => setNumber(e.detail.value)}
            />
            <Text className="fieldCaption">一次性认领码</Text><Input
              className="field"
              value={code}
              password
              placeholder="一次性认领码"
              maxlength={64}
              onInput={(e) => setCode(e.detail.value)}
            />
            <Button
              className="primary"
              disabled={a.busy || !number.trim() || !code.trim()}
              onClick={() =>
                a.run(async () => {
                  await member('/me/legacy-member', 'POST', { number: number.trim(), code: code.trim() })
                  setCode('')
                  await refresh()
                  tip('原会员已接入')
                })
              }
            >
              确认认领
            </Button>
          </>
        )}
      </View>
    </View>
  )
}
