package com.dating.app.data.api

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/** 后端配置：联调时替换成真实地址即可 */
object ApiConfig {
    // TODO: 换成你的后端地址，结尾必须带 "/"
    const val BASE_URL = "https://api.example-dating.com/v1/"

    // 本机模拟器联调可用：http://10.0.2.2:8080/v1/

    /**
     * Authorization 头的前缀，需与后端 SIMPLE_JWT.AUTH_HEADER_TYPES 一致：
     *  - 后端配了 AUTH_HEADER_TYPES = ('JWT',)  → 这里用 "JWT"
     *  - 后端用默认值 ('Bearer',)               → 这里用 "Bearer"（业界标准，推荐）
     *
     *  注意：即使这里配错，App 收到 401 后也会自动用另一种前缀重试一次，
     *  所以正常情况下无需手动改这里。
     */
    const val AUTH_HEADER_PREFIX = "JWT"
}

object RetrofitClient {

    private const val TAG = "DATING_AUTH"

    /** 明确的 token 失效错误：这些错误出现时必须清登录态，UI 才能回登录页 */
    private fun isInvalidTokenError(body: String): Boolean {
        val b = body.lowercase()
        return b.contains("token_not_valid") ||
            b.contains("token is invalid or expired") ||
            b.contains("user_not_found") ||
            b.contains("user not found")
    }

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // 鉴权头拦截器：按配置前缀发送；若 401 自动改用另一种前缀重试一次。
            //
            // ⚠️ 重要：这里【不要】在 401 时清除 token！
            // 原因：第一次 401 可能只是「前缀/后端配置」问题，若此时清掉 token，
            // 后续所有请求都会变成「无 Authorization 头」，后端统一返回
            // "Authentication credentials were not provided."，
            // 反而掩盖了第一次的真实错误，形成难以排查的恶性循环。
            // token 失效的处理交给业务层（登录页）根据用户主动操作决定。
            .addInterceptor { chain ->
                val request = chain.request()
                val token = TokenStore.token
                if (token.isBlank()) {
                    Log.w(TAG, "NO_TOKEN → ${request.method} ${request.url.encodedPath}")
                    chain.proceed(request)
                } else {
                    val path = request.url.encodedPath
                    val prefix = ApiConfig.AUTH_HEADER_PREFIX
                    val first = request.newBuilder()
                        .header("Authorization", "$prefix $token")
                        .build()
                    Log.d(TAG, "AUTH[$prefix] token=${token.take(12)}… → ${request.method} $path")
                    val resp1 = chain.proceed(first)

                    if (resp1.code != 401) {
                        Log.d(TAG, "result ${resp1.code} ← ${request.method} $path")
                        resp1
                    } else {
                        // 读取 401 响应体（peek 不消耗 body），区分两种 401：
                        //  a) "credentials were not provided" → 前缀没被 DRF 识别 → 换前缀重试
                        //  b) "Token is invalid or expired" 等 → 前缀对、token 真有问题 → 直接返回真实错误
                        // 旧逻辑无条件换成 Bearer 重试，会把 (b) 的真实错误覆盖成 (a) 的假象，导致误判。
                        val errBody = try {
                            resp1.peekBody(8192).string()
                        } catch (e: Exception) {
                            ""
                        }
                        val prefixNotRecognized =
                            errBody.contains("credentials were not provided", ignoreCase = true)
                        Log.w(TAG, "401 body=$errBody (prefixNotRecognized=$prefixNotRecognized)")

                        if (!prefixNotRecognized) {
                            // 真实错误：token 无效/过期/user_not_found 等。
                            // 这些错误说明 token 已彻底失效，必须清登录态，UI 才能回登录页重新拿 token。
                            if (isInvalidTokenError(errBody)) {
                                Log.w(TAG, "INVALID_TOKEN → clear login state → $path")
                                TokenStore.clear()
                            }
                            Log.e(TAG, "REAL 401 → keep original response → $path")
                            resp1
                        } else {
                            val alternate = if (prefix.equals("JWT", true)) "Bearer" else "JWT"
                            Log.w(TAG, "401 with $prefix → retry with $alternate → $path")
                            resp1.close()
                            val retry = request.newBuilder()
                                .header("Authorization", "$alternate $token")
                                .build()
                            val resp2 = chain.proceed(retry)
                            if (resp2.code == 401) {
                                val retryBody = try {
                                    resp2.peekBody(8192).string()
                                } catch (e: Exception) {
                                    ""
                                }
                                if (isInvalidTokenError(retryBody)) {
                                    Log.w(TAG, "INVALID_TOKEN on retry → clear login state → $path")
                                    TokenStore.clear()
                                }
                            }
                            Log.d(TAG, "retry($alternate) result: ${resp2.code} ← $path")
                            resp2
                        }
                    }
                }
            }
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BODY
            })
            .build()
    }

    val api: ApiService by lazy {
        Retrofit.Builder()
            .baseUrl(ApiConfig.BASE_URL)
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }
}

/** Token 存储已拆分到独立文件 TokenStore.kt（持久化 + 登录态管理） */
