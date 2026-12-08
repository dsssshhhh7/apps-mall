import {useState} from 'react'
import {Text,View} from '@tarojs/components'
import {go,member,request,usePageData} from '../../api'
import {Empty,Icon,Notice,Tiles} from '../../ui'
import type {Item,Wallet} from '../../types'
export default function Redeem(){
 const [filter,choose]=useState(0),[affordable,only]=useState(false)
 const {data,error,refresh}=usePageData(()=>request<Item[]>('/items?kind=GIFT&grouped=true'))
 const wallet=usePageData(()=>member<Wallet>('/me/wallet'))
 const shown=(data||[]).filter(i=>(filter===0||i.method===['','SHIP','PICKUP','SERVICE'][filter])&&(!affordable||!!wallet.data&&i.stock>0&&i.points<=wallet.data.balance))
 return <View className="pad redeemPage"><View className="pageMast"><Text className="pageTitle">积分兑换</Text><Icon name="Gift"/></View>
 <View className="wallet redeemPass" onClick={()=>go('wallet')}><View><Text className="passLabel">可兑换积分</Text><Text className="balance">{wallet.data?wallet.data.balance.toLocaleString():'—'}</Text></View><Text className="passLink">{wallet.data?'积分明细':'登录查看'} ›</Text></View>
 <View className="chips">{['全部','快递到家','到店自提','到店体验'].map((v,i)=><Text key={v} className={'chip '+(filter===i?'on':'')} onClick={()=>choose(i)}>{v}</Text>)}</View>
 {wallet.data&&<View className="filterBar compact"><Text className="small">{shown.length} 项权益</Text><Text className={'checkFilter '+(affordable?'checked':'')} onClick={()=>only(!affordable)}>{affordable?'☑':'□'} 只看可兑换</Text></View>}
 {!data||error?<Notice error={error} retry={refresh}/>:shown.length?<Tiles items={shown}/>:<Empty>当前条件下暂无可兑换项目<Text className="textAction" onClick={()=>{choose(0);only(false)}}>查看全部</Text></Empty>}</View>
}
