package com.dating.app.wxapi

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.dating.app.data.api.WxPay
import com.tencent.mm.opensdk.modelbase.BaseReq
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler

/**
 * 微信支付结果回调入口。
 * 类名和包名固定为 <applicationId>.wxapi.WXPayEntryActivity，不可改动。
 * 注意：客户端回调仅用于提示/触发查单，支付结果以后端查单或微信回调通知为准。
 */
class WXPayEntryActivity : Activity(), IWXAPIEventHandler {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val wxApi = WxPay.getApi(this)
        if (wxApi == null) {
            finish()
            return
        }
        try {
            wxApi.handleIntent(intent, this)
        } catch (_: Exception) {
            finish()
        }
    }

    override fun onReq(req: BaseReq) {
        finish()
    }

    override fun onResp(resp: BaseResp) {
        WxPay.onResp(resp)
        finish()
    }
}
