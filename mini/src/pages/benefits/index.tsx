import { Text, View } from '@tarojs/components'
import { go } from '../../api'
import { Row } from '../../ui'
export default function Benefits() {
  return (
    <View className="pad">
      <View className="block">
        <Text className="itemname">积分怎么使用</Text>
        <View className="gap">
          可兑换积分可以换购商品或到店服务。在会员账本中可以查看每笔到账、兑换和退回记录。
        </View>
        <Row title="查看个人账本" onClick={() => go('wallet')} />
      </View>
      <View className="block">
        <Text className="itemname">分配规则说明</Text>
        <View className="gap">
          方案中，个人当日实际分得的积分按 50%、30%、20% 分别记账。其中 30%
          可用于兑换，另外两项的使用方式待定。
        </View>
        <View className="small gap">
          例如当日实际分得 1,000 积分，可兑换部分是 300
          分。套餐上限和可用余额分别记录，当前以实际积分流水为准。
        </View>
      </View>
      <View className="block">
        <Text className="itemname">福利与津贴</Text>
        <View className="small gap">具体资格和发放安排以公司后续说明为准。</View>
      </View>
    </View>
  )
}
