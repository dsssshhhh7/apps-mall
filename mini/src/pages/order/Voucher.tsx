import { useMemo } from 'react'
import { Image, Text, View } from '@tarojs/components'
import qr from 'qrcode-generator'
import { dateTime } from '../../types'
export function Voucher({ code, expires }: { code: string; expires: number | null }) {
  const src = useMemo(() => {
    const q = qr(0, 'M')
    q.addData(code, 'Alphanumeric')
    q.make()
    return q.createDataURL(6, 24)
  }, [code])
  return (
    <View className="block voucher">
      <Text className="small">向所选门店出示凭证</Text>
      <Image src={src} className="voucherQr" mode="aspectFit" />
      <Text className="code" selectable>
        {code}
      </Text>
      <Text className="small">
        {expires ? '有效至 ' + dateTime(expires) + '，到期未使用将退回积分。' : '核销或取消前有效'}
      </Text>
    </View>
  )
}
