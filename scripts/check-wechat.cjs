// Run with the official DevTools automation port open for this project.
const assert = require('node:assert/strict')
const automator = require('miniprogram-automator')

async function check() {
  const port = process.env.WECHAT_AUTOMATION_PORT || '9420'
  const mini = await automator.connect({ wsEndpoint: 'ws://127.0.0.1:' + port })
  try {
    const home = await mini.reLaunch('/pages/home/index')
    await home.waitFor('.links')
    for (const page of ['shop', 'redeem', 'stores', 'mine']) {
      const active = await mini.switchTab('/pages/' + page + '/index')
      await active.waitFor('.pad')
      assert.equal(active.path, 'pages/' + page + '/index')
    }
    await mini.reLaunch('/pages/home/index')
    console.log('五个微信小程序入口已通过')
  } finally {
    await mini.disconnect()
  }
}
check().catch((error) => {
  console.error(error.message)
  process.exitCode = 1
})
