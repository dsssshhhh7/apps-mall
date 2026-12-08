import { useState } from 'react'
import Taro from '@tarojs/taro'
import { Button, Input, Switch, Text, View } from '@tarojs/components'
import { member, tip, useAction, usePageData } from '../../api'
import { Empty, Notice } from '../../ui'
import type { Address } from '../../types'
const blank: Address = { id: '', receiver: '', phone: '', address: '', isDefault: false }
export default function Addresses() {
  const choose = Taro.useRouter().params.choose === '1'
  const { data, error, refresh } = usePageData(() => member<Address[]>('/me/addresses'))
  const [edit, set] = useState<Address>(),
    action = useAction()
  if (!data || error) return <Notice error={error} retry={refresh} />
  async function save() {
    if (!edit) return
    if (!edit.receiver.trim() || !edit.address.trim() || !/^1[0-9]{10}$/.test(edit.phone)) {
      tip('请检查收件人、手机号和详细地址')
      return
    }
    const { id } = await member<{ id: string }>(
      '/me/addresses' + (edit.id ? '/' + edit.id : ''),
      'POST',
      edit,
    )
    set(undefined)
    if (choose) {
      Taro.setStorageSync('qiao.selected-address', { ...edit, id })
      await Taro.navigateBack()
    } else await refresh()
  }
  if (edit)
    return (
      <View className="pad addressPage">
        <View className="block">
          {(
            [
              ['receiver', '收件人'],
              ['phone', '手机号'],
              ['address', '详细地址'],
            ] as const
          ).map(([k, label]) => (
            <View key={k}>
              <Text>{label}</Text>
              <Input
                className="field"
                value={edit[k]}
                type={k === 'phone' ? 'number' : 'text'}
                maxlength={k === 'phone' ? 11 : k === 'receiver' ? 50 : 240}
                onInput={(e) => set({ ...edit, [k]: e.detail.value })}
              />
            </View>
          ))}
          <View className="between">
            <Text>默认地址</Text>
            <Switch
              checked={edit.isDefault || !data.length}
              disabled={!data.length || !!data.find((x) => x.id === edit.id && x.isDefault)}
              onChange={(e) => set({ ...edit, isDefault: e.detail.value })}
            />
          </View>
        </View>
        <Button className="primary" disabled={action.busy} onClick={() => action.run(save)}>
          保存地址
        </Button>
        <Button className="ghost gap" onClick={() => set(undefined)}>
          返回地址簿
        </Button>
      </View>
    )
  return (
    <View className="pad addressPage">
      {!data.length && <Empty>暂无收货地址</Empty>}
      {data.map((a) => (
        <View className="block" key={a.id}>
          <View
            onClick={async () => {
              if (choose) {
                Taro.setStorageSync('qiao.selected-address', a)
                await Taro.navigateBack()
              } else set(a)
            }}
          >
            <View className="between">
              <Text className="itemname">
                {a.receiver}　{a.phone.replace(/^(\d{3})\d{4}(\d{4})$/, '$1****$2')}
              </Text>
              {a.isDefault && <Text className="badge">默认</Text>}
            </View>
            <View className="gap">{a.address}</View>
          </View>
          <View className="chips">
            <Button className="ghost" onClick={() => set(a)}>
              编辑
            </Button>
            <Button
              className="ghost"
              disabled={action.busy}
              onClick={() =>
                action.run(async () => {
                  if (
                    (
                      await Taro.showModal({
                        title: '删除地址',
                        content: '删除后，已提交订单的收货地址仍会保留。',
                      })
                    ).confirm
                  ) {
                    await member('/me/addresses/' + a.id + '/remove', 'POST', {})
                    await refresh()
                  }
                })
              }
            >
              删除
            </Button>
          </View>
        </View>
      ))}
      <Button className="primary" onClick={() => set({ ...blank, isDefault: !data.length })}>
        新增收货地址
      </Button>
    </View>
  )
}
