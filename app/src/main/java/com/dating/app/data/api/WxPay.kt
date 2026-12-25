package com.dating.app.data.api

import android.content.Context
import com.dating.app.data.model.AppPayParams
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.modelpay.PayReq
import com.tencent.mm.opensdk.openapi.IWXAPI
import com.tencent.mm.opensdk.openapi.WXAPIFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 微信支付一键拉起（开放平台移动应用 App 支付）
 *
 * AppID 不在客户端硬编码：由后端 /pay/orders/ 返回 appPayParams.appid，
 * 首次拉起时缓存在本地，供 WXPayEntryActivity 在进程重启后恢复 IWXAPI。
 * 因此只需在后端 settings.APP_PAY_APPID 配置一次即可。
 */
object WxPay {
    const val ERR_SUCCESS = 0
    const val ERR_CANCEL = -2

    private const val PREF_NAME = "dating_wxpay"
    private const val KEY_APP_ID = "wx_open_appid"

    private var api: IWXAPI? = null
    private val _result = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val result: SharedFlow<Int> = _result.asSharedFlow()

    private fun savedAppId(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_ID, "").orEmpty()

    fun getApi(context: Context, appId: String = savedAppId(context)): IWXAPI? {
        if (appId.isBlank()) return null
        api?.let { return it }
        return WXAPIFactory.createWXAPI(context.applicationContext, appId, true).apply {
            registerApp(appId)
            api = this
        }
    }

    /** 检测微信是否已安装 */
    fun isInstalled(context: Context): Boolean =
        getApi(context)?.isWXAppInstalled == true

    /** 用后端签好的参数一键拉起微信支付收银台 */
    fun launch(context: Context, p: AppPayParams): Boolean {
        if (p.appid.isBlank() || p.prepayid.isBlank() || p.sign.isBlank()) return false
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_APP_ID, p.appid).apply()
        val wxApi = getApi(context, p.appid) ?: return false
        if (!wxApi.isWXAppInstalled) return false

        val req = PayReq().apply {
            appId = p.appid
            partnerId = p.partnerid
            prepayId = p.prepayid
            packageValue = if (p.packageValue.isBlank()) "Sign=WXPay" else p.packageValue
            nonceStr = p.noncestr
            timeStamp = p.timestamp
            sign = p.sign
        }
        return wxApi.sendReq(req)
    }

    /** 由 WXPayEntryActivity 回调，通知正在等待支付结果的页面 */
    fun onResp(resp: BaseResp) {
        _result.tryEmit(resp.errCode)
    }
}
