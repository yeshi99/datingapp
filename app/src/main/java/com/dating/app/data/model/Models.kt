package com.dating.app.data.model

import com.google.gson.annotations.SerializedName

/** 用户信息（资料页 / 搜索结果通用） */
data class User(
    val id: Long,
    val nickname: String,
    val gender: String,          // MALE / FEMALE / OTHER
    val age: Int,
    val city: String?,
    val bio: String?,            // 个人简介
    val job: String?,            // 职业
    val tags: List<String>? = null,   // 兴趣标签
    val avatarUrl: String?,      // 头像（取照片列表第一张，后端也可直接下发）
    val photos: List<String>? = null,
    val isVip: Boolean = false   // 是否已付费会员（决定能否聊天）
)

/** 单张照片 */
data class Photo(
    val id: Long,
    val url: String,
    val createdAt: String?
)

/** 会话（兼容后端 peerName / avatarUrl 等同义字段） */
data class Conversation(
    val id: Long,
    @SerializedName(value = "peerId", alternate = ["other_user_id", "peer_id"])
    val peerId: Long = 0,
    @SerializedName(value = "peerNickname", alternate = ["peerName", "peer_name", "other_nickname", "other_wxname", "nickname"])
    val peerNickname: String? = null,
    @SerializedName(value = "peerAvatarUrl", alternate = ["peerAvatar", "avatarUrl", "avatar", "other_avatar"])
    val peerAvatarUrl: String? = null,
    @SerializedName(value = "lastMessage")
    val lastMessage: String? = null,
    @SerializedName(value = "lastMessageTime", alternate = ["lastMessageAt"])
    val lastMessageTime: String? = null,
    val unreadCount: Int = 0
)

/** 聊天消息 */
data class Message(
    val id: Long,
    @SerializedName(value = "conversationId", alternate = ["conversation_id"])
    val conversationId: Long = 0,
    @SerializedName(value = "senderId", alternate = ["sender_id"])
    val senderId: Long = 0,
    val content: String = "",
    @SerializedName(value = "sentAt", alternate = ["createdAt", "created_at"])
    val sentAt: String? = null,
    @SerializedName(value = "isMine", alternate = ["is_mine"])
    val isMine: Boolean = false
)

/** 发送消息的响应（未付费时后端返回 402，前端据此弹出付费墙） */
data class SendMessageResponse(
    val id: Long? = null,
    val conversationId: Long? = null,
    val sentAt: String? = null,
    val needPayment: Boolean = false
)

/** 支付订单 */
data class PayOrder(
    val orderId: String,
    val amountFen: Int,          // 金额（分）
    val status: String           // CREATED / PAID / FAILED / EXPIRED
)

/** 微信 APP 支付调起参数（后端 /v3/pay/transactions/app 下单后 RSA 签名生成） */
data class AppPayParams(
    val appid: String = "",
    val partnerid: String = "",
    val prepayid: String = "",
    @com.google.gson.annotations.SerializedName("package")
    val packageValue: String = "Sign=WXPay",
    val noncestr: String = "",
    val timestamp: String = "",
    val sign: String = ""
)

/** 创建订单响应：APP 一键拉起返回 appPayParams，降级 NATIVE 返回 payUrl */
data class CreateOrderResponse(
    @com.google.gson.annotations.SerializedName(value = "orderId", alternate = ["id", "order_id"])
    val orderId: String = "",
    val amount: String? = null,
    val amountFen: Int? = null,
    @com.google.gson.annotations.SerializedName(value = "payUrl", alternate = ["code_url", "codeUrl", "pay_url"])
    val payUrl: String? = null,   // 微信支付二维码链接 weixin://wxpay/bizpayurl?pr=...
    val payType: String? = null,
    val appPayParams: AppPayParams? = null
)

/** 注册/登录响应 */
data class AuthResponse(
    val token: String,
    val userId: Long,
    val nickname: String? = null
)

/**
 * 更新我的资料请求体：PATCH /users/me/
 * 字段与 GET /users/me/ 返回的 User 对齐，采用部分更新（只传修改过的字段）。
 * gender 约定为 M=男 / F=女（与注册接口 /auth/register/ 一致）；
 * 若后端期望 MALE/FEMALE，只需在 EditProfileScreen 的 genderValue() 调整即可。
 */
data class UpdateProfileRequest(
    val nickname: String? = null,
    val gender: String? = null,
    val age: Int? = null,
    val city: String? = null,
    val bio: String? = null,
    val job: String? = null,
    val tags: List<String>? = null
)

/** 通用响应包装（后端统一格式） */
data class ApiResponse<T>(
    val code: Int,
    val message: String?,
    val data: T?
)

/** 分页响应 */
data class PageData<T>(
    val list: List<T>,
    val total: Long,
    val page: Int,
    val size: Int
)
