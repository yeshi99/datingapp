package com.dating.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.dating.app.data.api.WxPay
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dating.app.data.api.RetrofitClient
import com.dating.app.data.model.CreateOrderResponse
import com.dating.app.data.model.Message
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 功能 4（下）：聊天页 + 付费墙（真实微信支付）
 *
 * 后端接口：
 *   GET    /conversations/{conversationId}/messages   拉取历史消息
 *   POST   /conversations/{conversationId}/messages   发送消息（未付费 → HTTP 402）
 *   GET    /users/me/membership                       查询会员状态（isVip）
 *   POST   /pay/orders/                                创建微信支付订单（APP 一键拉起 / NATIVE 扫码）
 *   GET    /pay/orders/{orderId}/                      轮询订单支付状态
 *
 * 付费逻辑：
 *   1. 进入聊天页先查 membership.isVip
 *   2. 未付费时：发送请求返回 402 → 弹出付费墙 Dialog
 *   3. 选择套餐 → 后端调用微信支付 v3 下单：
 *      - 已配置开放平台 AppID：返回 appPayParams → OpenSDK 一键拉起微信支付
 *      - 未配置 AppID：降级返回 code_url → 展示二维码扫码支付
 *   4. 轮询订单状态为 PAID（并以微信回调结果触发查单）后解锁聊天
 */
@Composable
fun ChatScreen(
    conversationId: Long,
    peerName: String,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = LocalContext.current

    var messages by remember { mutableStateOf<List<Message>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var isVip by remember { mutableStateOf<Boolean?>(null) }
    var showPaywall by remember { mutableStateOf(false) }
    var paying by remember { mutableStateOf(false) }
    var qrPay by remember { mutableStateOf<CreateOrderResponse?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }
    var wxResultJob by remember { mutableStateOf<Job?>(null) }
    var checkingPayment by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // 拉取历史消息 + 会员状态
    LaunchedEffect(conversationId) {
        try {
            val resp = RetrofitClient.api.getMessages(conversationId)
            resp.body()?.data?.let { messages = it }
            val m = RetrofitClient.api.getMembership()
            isVip = m.body()?.data?.get("isVip") as? Boolean
        } catch (e: Exception) {
            errorMsg = "网络异常：${e.message}"
        }
    }

    // 消息变化时滚到底部
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty()) return
        scope.launch {
            try {
                val resp = RetrofitClient.api.sendMessage(conversationId, mapOf("content" to text))
                if (resp.isSuccessful) {
                    // 立即本地追加 + 重新拉取保持一致
                    val respMsgs = RetrofitClient.api.getMessages(conversationId)
                    respMsgs.body()?.data?.let { messages = it }
                    input = ""
                } else if (resp.code() == 402) {
                    // 未付费 → 弹出付费墙
                    showPaywall = true
                } else {
                    errorMsg = "发送失败(${resp.code()})"
                }
            } catch (e: Exception) {
                errorMsg = "网络异常：${e.message}"
            }
        }
    }

    /** 查询后端订单状态；PAID 时解锁聊天并刷新消息 */
    suspend fun checkOrderPaid(orderId: String): Boolean {
        val resp = RetrofitClient.api.getPayOrder(orderId)
        val po = resp.body()?.data ?: return false
        if (po.status == "PAID") {
            isVip = true
            qrPay = null
            pollJob?.cancel()
            pollJob = null
            wxResultJob?.cancel()
            wxResultJob = null
            RetrofitClient.api.getMessages(conversationId).body()?.data?.let { messages = it }
            return true
        }
        return false
    }

    /** 启动订单状态轮询；APP 支付时同时监听微信回调结果触发查单 */
    fun watchOrder(orderId: String, isAppPay: Boolean) {
        pollJob?.cancel()
        wxResultJob?.cancel()
        pollJob = scope.launch pollLoop@ {
            for (i in 1..100) {
                if (!isActive) break
                delay(3000)
                if (checkOrderPaid(orderId)) return@pollLoop
            }
            if (isActive) errorMsg = if (isAppPay) "等待支付确认超时；如已付款请稍后重进聊天页"
                         else "等待支付超时；如已付款，请点击「我已完成支付」"
        }
        if (isAppPay) {
            wxResultJob = scope.launch {
                WxPay.result.take(1).collect { code ->
                    when (code) {
                        WxPay.ERR_SUCCESS -> {
                            // 客户端回调不可作为支付成功依据，立即向后端查单确认
                            delay(800)
                            try {
                                if (!checkOrderPaid(orderId)) {
                                    errorMsg = "支付已提交，正在与服务器确认结果..."
                                }
                            } catch (_: Exception) {
                                errorMsg = "支付已提交，正在与服务器确认结果..."
                            }
                        }
                        WxPay.ERR_CANCEL -> {
                            errorMsg = "已取消微信支付"
                            pollJob?.cancel(); pollJob = null
                        }
                        else -> {
                            errorMsg = "微信支付未完成($code)"
                            pollJob?.cancel(); pollJob = null
                        }
                    }
                    wxResultJob = null
                }
            }
        }
    }

    fun doPay(skuId: String) {
        if (paying) return
        paying = true
        errorMsg = null
        scope.launch {
            try {
                // 1. 创建真实微信支付订单
                //    配置开放平台 AppID → appPayParams（一键拉起）
                //    未配置 → payUrl（NATIVE 扫码降级）
                val orderResp = RetrofitClient.api.createPayOrder(mapOf("skuId" to skuId))
                val order = orderResp.body()?.data
                if (order == null || (order.appPayParams == null && order.payUrl.isNullOrBlank())) {
                    val detail = orderResp.errorBody()?.string()?.take(200).orEmpty()
                    errorMsg = "创建微信支付订单失败(${orderResp.code()})" +
                        if (detail.isNotEmpty()) "：$detail" else ""
                    return@launch
                }
                showPaywall = false
                val params = order.appPayParams
                if (params != null) {
                    // 2a. 一键拉起微信支付
                    val launched = try {
                        WxPay.isInstalled(context) && WxPay.launch(context, params)
                    } catch (_: Exception) {
                        false
                    }
                    if (!launched) {
                        errorMsg = "拉起微信支付失败，请确认已安装微信后重试"
                        return@launch
                    }
                    watchOrder(order.orderId, isAppPay = true)
                } else {
                    // 2b. 降级：展示微信扫码支付二维码并轮询支付结果
                    qrPay = order
                    watchOrder(order.orderId, isAppPay = false)
                }
            } catch (e: Exception) {
                errorMsg = "支付异常：${e.message}"
            } finally {
                paying = false
            }
        }
    }

    fun cancelQrPay() {
        pollJob?.cancel()
        pollJob = null
        wxResultJob?.cancel()
        wxResultJob = null
        qrPay = null
    }

    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Text(peerName, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                // 会员角标
                when (isVip) {
                    true -> AssistChip(onClick = {}, label = { Text("已解锁") })
                    false -> AssistChip(
                        onClick = { showPaywall = true },
                        label = { Text("付费解锁") },
                        colors = AssistChipDefaults.assistChipColors(
                            labelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    null -> {}
                }
            }
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(if (isVip == false) "付费后即可发送消息" else "说点什么...") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { send() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            errorMsg?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                )
            }
            if (messages.isEmpty()) {
                Text(
                    "开始你们的对话吧",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageBubble(msg)
                    }
                }
            }
        }
    }

    // ===== 付费墙 =====
    if (showPaywall) {
        PaywallDialog(
            paying = paying,
            onDismiss = { if (!paying) showPaywall = false },
            onPay = { doPay(it) }
        )
    }

    // ===== 真实微信支付二维码 =====
    qrPay?.let { order ->
        QrPayDialog(
            order = order,
            checking = checkingPayment,
            onDismiss = { cancelQrPay() },
            onOpenWechatFailed = { errorMsg = "未检测到微信，请用微信扫一扫二维码" },
            onCheckNow = {
                checkingPayment = true
                scope.launch {
                    val paid = try {
                        checkOrderPaid(order.orderId)
                    } catch (e: Exception) {
                        errorMsg = "查询支付状态失败：${e.message}"
                        false
                    }
                    if (!paid) errorMsg = "尚未检测到支付成功，请确认已用微信完成扫码付款"
                    checkingPayment = false
                }
            }
        )
    }
}

/** 微信 NATIVE 扫码支付弹窗：展示真实 code_url 生成的二维码 */
@Composable
private fun QrPayDialog(
    order: CreateOrderResponse,
    checking: Boolean,
    onDismiss: () -> Unit,
    onCheckNow: () -> Unit,
    onOpenWechatFailed: () -> Unit
) {
    val context = LocalContext.current
    val qrBitmap = remember(order.payUrl) { generateQrBitmap(order.payUrl.orEmpty(), 512) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("微信扫码支付") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                order.amount?.let {
                    Text(
                        "应付金额：¥$it",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (qrBitmap != null) {
                    Surface(shape = RoundedCornerShape(12.dp), color = androidx.compose.ui.graphics.Color.White) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "微信支付二维码",
                            modifier = Modifier.size(220.dp).padding(8.dp)
                        )
                    }
                } else {
                    Text("二维码生成失败，请点击下方按钮打开微信支付",
                        color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "请使用微信「扫一扫」完成支付，支付成功后自动解锁聊天",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(order.payUrl)))
                    } catch (_: ActivityNotFoundException) {
                        onOpenWechatFailed()
                    }
                }) { Text("在微信中打开支付链接") }
            }
        },
        confirmButton = {
            TextButton(onClick = onCheckNow, enabled = !checking) {
                Text(if (checking) "查询中..." else "我已完成支付")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消支付") }
        }
    )
}

/** 用 ZXing 将微信 code_url 编码为二维码 Bitmap */
private fun generateQrBitmap(content: String, size: Int): Bitmap? {
    if (content.isBlank()) return null
    return try {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
        val bits = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bitmap.setPixel(x, y, if (bits[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bitmap
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun MessageBubble(msg: Message) {
    val isMine = msg.isMine
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp, topEnd = 16.dp,
                bottomStart = if (isMine) 16.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 16.dp
            ),
            color = if (isMine) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 1.dp
        ) {
            Text(
                msg.content,
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (isMine) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PaywallDialog(
    paying: Boolean,
    onDismiss: () -> Unit,
    onPay: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("解锁聊天") },
        text = {
            Column {
                Text("开通会员后即可与心动对象畅聊", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                // 会员 SKU（对应后端 skuId）
                PaySkuRow("月度会员", "¥30 / 月", "vip_month", paying, onPay)
                Spacer(Modifier.height(8.dp))
                PaySkuRow("季度会员", "¥68 / 季", "vip_quarter", paying, onPay)
                Spacer(Modifier.height(8.dp))
                PaySkuRow("年度会员", "¥198 / 年", "vip_year", paying, onPay)
                if (paying) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("支付中，请稍候...")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !paying) { Text("暂不需要") }
        }
    )
}

@Composable
private fun PaySkuRow(name: String, price: String, skuId: String, paying: Boolean, onPay: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            Text(price, color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(12.dp))
            Button(onClick = { onPay(skuId) }, enabled = !paying) { Text("购买") }
        }
    }
}
