export type Kind = 'SALE' | 'GIFT'
export type Method = 'SHIP' | 'PICKUP' | 'SERVICE'
export interface Item {
  id: string
  kind: Kind
  name: string
  spec: string
  description: string
  image: string
  priceFen: number
  points: number
  stock: number
  method: Method
  listed: boolean
  tierYuan: number
}
export interface Store {
  id: string
  name: string
  city: string
  address: string
  hours: string
  latitude: number
  longitude: number
  image: string
}
export interface Home {
  banner: { itemId: string; video: string; title: string; poster: string; enabled: boolean }
  featured: Item[]
}
export interface BuyLine {
  item: Item
  quantity: number
}
export interface Order {
  id: string
  kind: Kind
  status: string
  method: Method
  amountFen: number
  points: number
  storeId: string
  storeName: string
  receiver: string
  phone: string
  address: string
  tracking: string
  redeemCode: string
  createdAt: number
  paidAt: number | null
  eligibleAt: number | null
}
export interface Line {
  itemId: string
  name: string
  spec: string
  image: string
  priceFen: number
  points: number
  quantity: number
  capPoints: number
}
export interface OrderDetail {
  order: Order
  lines: Line[]
  events: { status: string; actor: string; occurredAt: number }[]
}
export interface Summary {
  id: string
  kind: Kind
  status: string
  amountFen: number
  points: number
  itemName: string
  image: string
  quantity: number
  createdAt: number
}
export interface Wallet {
  balance: number
  capPoints: number
  entries: { changePoints: number; balance: number; reason: string; referenceId: string; createdAt: number }[]
}
export const labels: Record<string, string> = {
  WAIT_PAY: '待付款',
  PAID: '待发货',
  SHIPPED: '待收货',
  WAIT_VERIFY: '待核销',
  DONE: '已完成',
  CANCELED: '已取消',
  REFUND_REQUESTED: '退款申请中',
  REFUNDING: '退款处理中',
  REFUNDED: '已退款',
}
export const delivery = { SHIP: '快递到家', PICKUP: '到店自提', SERVICE: '到店体验' }
export const yuan = (fen: number) => '¥' + (fen / 100).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
export const amount = (o: { kind: Kind; amountFen: number; points: number }) =>
  o.kind === 'SALE' ? yuan(o.amountFen) : o.points.toLocaleString() + ' 积分'
export const itemPrice = (i: Item) =>
  i.kind === 'GIFT' ? i.points.toLocaleString() + ' 积分' : i.priceFen ? yuan(i.priceFen) : '展示商品'
export function dateTime(time: number) {
  const d = new Date(time)
  const n = (x: number) => String(x).padStart(2, '0')
  return (
    d.getFullYear() +
    '-' +
    n(d.getMonth() + 1) +
    '-' +
    n(d.getDate()) +
    ' ' +
    n(d.getHours()) +
    ':' +
    n(d.getMinutes())
  )
}
