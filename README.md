# 奇奥商城

微信小程序、总部运营后台和门店核销系统。小程序采用 Taro 4、React 和 TypeScript，后台采用 React，服务端采用 Java 21、Spring Boot 和 MySQL。当前交付阶段为小程序联调，安卓端在小程序试用后接入同一服务。

## 本地运行

安装 Node.js 22、npm、JDK 21、Maven 3.9 和微信开发者工具，在仓库根目录用 PowerShell 7 执行：

```powershell
pwsh -File scripts/start-local.ps1
```

脚本编译两个前端并运行服务端测试，然后在当前窗口启动服务。已安装依赖时可加 `-SkipInstall`。首启的本地库会填入试用商品、三个门店和一个带 3,300 可兑换积分的会员。全新环境默认使用持久化 H2，文件在 `.local/`。如使用自己的 MySQL 8 实例，先建空库，设置 `MALL_DB_URL`、`MALL_DB_USER`、`MALL_DB_PASSWORD` 再启动。两种方式均由同一个 schema 建表。

- 微信开发者工具导入**仓库根目录**。根目录的 `project.config.json` 已指向 `mini/dist/weapp/`。本机联调时在项目本地设置中允许 localhost 请求，API 默认 `http://127.0.0.1:18326`。手机端测试须另配手机可访问的服务地址。
- 打开 [本地管理后台](http://127.0.0.1:18326/admin/)。账号 `admin` 是总部，`clerk` 是本地样例湖滨店员。初次自动生成的密码存于 `.local/admin-password`、`.local/clerk-password`，也可在首次建库前通过环境变量指定。总部可新建其他门店和店员。
- 修改小程序时运行 `npm run dev:mini`。后台开发可运行 `npm run dev --workspace admin`，Vite 会把请求转给 Java 服务。运行 `npm run typecheck` 和 `mvn -f server/pom.xml test` 检查代码。
- 微信模拟器验证可先用开发者工具 CLI 的 `auto --project <仓库绝对路径> --auto-port 9420`，再运行 `node scripts/check-wechat.cjs`。

## 首批功能

会员可看首页循环视频、浏览自营商品、加入购物车、按地址结算、付款、查询物流与退款。兑换区支持快递、自提和到店体验。门店支持按城市或地址查找、定位排序和地图导航。会员能查看可兑换余额、逐笔流水和有效套餐累计上限。

总部可维护商品与兑换项目、上传图片和 MP4、编排首页、配置适用门店、处理订单与退款、查询账本、登记有依据的可兑换积分并开设店员账号。店员只能查看和核销本店订单，核销必须输入会员出示的凭证。后台展示五档及多层提成的规则草案，编辑草案只用于核对。

## 订单和积分口径

- 下单由服务端重新核价并锁定库存，相同会员重试同一个下单请求返回原订单。待付订单保留 30 分钟。未支付取消或超时会释放库存。
- 已付订单以支付确认时间计满 24 小时后进入有效订单口径。24 小时内未发货的退单直接提交整单退款。已发货或其他售后进入运营退款流程。退款回调只处理一次。发货前退款自动恢复库存，已发货订单的库存须在实际退回后由运营核对。
- 积分兑换在同一事务内成单、扣库存、扣分并写流水。履约前取消只退一次积分。已核销凭证失效。兑换单不参与分配。
- 998 元配套每份累计上限 4,990 积分，两份 9,980 积分。复购新增额度。已付满 24 小时的有效配套额度和可兑换积分分别显示。其他档位按原表记录。未启用按日分池、代际提成自动发放、积分变现或提现；实际分配先核对个人份额与资金来源。
- 当前只支持整单售后和人工录入快递公司及单号。运费计入商品定价，本版结算无额外运费。

## 微信登录、支付与运行配置

本地 `local` 环境绑定回环地址，使用固定试用会员与独立的测试支付分支。测试付款不产生扣款。正式配置使用微信登录凭证换取 openid，通过微信支付 API v3 的 JSAPI、通知验签、查单和原路退款处理资金。待支付或退款中的订单可以刷新并主动查单，退款请求按固定退款单号重试。

| 变量 | 用途 |
| --- | --- |
| `MALL_API_BASE` | 编译小程序时指定可访问的 API 根地址，不带 /api |
| `MALL_DB_URL / MALL_DB_USER / MALL_DB_PASSWORD` | MySQL 连接信息 |
| `MALL_ADMIN_PASSWORD` | 首次初始化总部账号时使用，至少 10 位 |
| `MALL_BIND / MALL_PORT` | 服务端监听地址与端口，默认回环地址和 18326 |
| `MALL_UPLOAD_DIR` | 上传素材的持久目录 |
| `MALL_WX_APPID / MALL_WX_SECRET` | 与小程序项目匹配的微信应用身份 |
| `MALL_WX_MCHID / MALL_WX_CERT_SERIAL` | 微信支付商户号、商户证书序列号 |
| `MALL_WX_PRIVATE_KEY_PATH` | 商户私钥文件路径 |
| `MALL_WX_PUBLIC_KEY_PATH / MALL_WX_PUBLIC_KEY_ID` | 微信支付公钥文件路径和公钥 ID |
| `MALL_WX_APIV3_KEY / MALL_PUBLIC_URL` | 回调解密密钥及外部 HTTPS 站点地址 |

正式环境使用独立 MySQL 库并省略 local profile。微信通知地址为 `/api/payment/notify` 和 `/api/payment/refund-notify`。支付参数和回调验签使用[微信支付官方 Java SDK](https://github.com/wechatpay-apiv3/wechatpay-java)。商品与门店图片为试用素材，可由总部在后台替换。

## 旧商城参考

旧微信包是已编译的 Vue 2 小程序，存在分类、购物车、积分商品、提交订单、退款和打开地图等入口。新工程参考了旧 ASP.NET 管理端的 ShopOrder、ShopRefundOrder、StoreShop、MoneyBillRecord 页面，延续订单状态、门店地址与坐标、售后和流水的业务含义。提供的后台包包含 Razor 视图、DLL 与数据库备份，未发现 .csproj/.sln 或业务控制器源码。新接口、账号和数据库独立，当前未导入旧会员、订单、积分、证书或生产配置。
