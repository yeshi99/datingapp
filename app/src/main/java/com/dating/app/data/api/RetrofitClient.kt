package com.dating.app.data.api

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/** 后端配置：联调时替换成真实地址即可 */
object ApiConfig {
    // TODO: 换成你的后端地址，结尾必须带 "/"
    //const val BASE_URL = "https://api.example-dating.com/v1/"
    const val BASE_URL = "http://10.0.2.2:8000/v1/"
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

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // 鉴权拦截器：
            //  1) 有 token 时按配置前缀加 Authorization 头；
            //  2) 若 401 明确是「前缀没被识别」（credentials were not provided），换另一种前缀重试一次，
            //     兼容后端 JWT/Bearer 配置差异；
            //  3) 关键修复：业务接口只要最终仍是 401，就无条件清除登录态 → Compose 自动回登录页。
            //     不再依赖错误文案白名单匹配，避免后端返回其它文案/HTML 401 时卡在主界面。
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath

                // 登录/注册/短信等鉴权接口的 401 属于业务错误（如密码错误），
                // 不能清除登录态，也不做前缀重试。
                val isAuthEndpoint = path.contains("/auth/")

                val token = TokenStore.token
                if (token.isBlank()) {
                    Log.w(TAG, "NO_TOKEN → ${request.method} $path")
                    chain.proceed(request)
                } else {
                    val prefix = ApiConfig.AUTH_HEADER_PREFIX
                    val first = request.newBuilder()
                        .header("Authorization", "$prefix $token")
                        .build()
                    Log.d(TAG, "AUTH[$prefix] token=${token.take(12)}… → ${request.method} $path")

                    var resp: Response = chain.proceed(first)

                    if (resp.code == 401 && !isAuthEndpoint) {
                        // 读取 401 响应体（peek 不消耗 body），只有「前缀没被识别」才换前缀重试；
                        // 其余情况（token 无效/过期/user_not_found/未知文案/网关 HTML）直接视为 token 失效。
                        val errBody = try {
                            resp.peekBody(8192).string()
                        } catch (e: Exception) {
                            ""
                        }
                        val prefixNotRecognized =
                            errBody.contains("credentials were not provided", ignoreCase = true)
                        Log.w(TAG, "401 body=$errBody (prefixNotRecognized=$prefixNotRecognized)")

                        if (prefixNotRecognized) {
                            val alternate = if (prefix.equals("JWT", true)) "Bearer" else "JWT"
                            Log.w(TAG, "401 with $prefix → retry with $alternate → $path")
                            resp.close()
                            val retry = request.newBuilder()
                                .header("Authorization", "$alternate $token")
                                .build()
                            resp = chain.proceed(retry)
                            Log.d(TAG, "retry($alternate) result: ${resp.code} ← $path")
                        }
                    }

                    // 无论首次还是重试，业务接口最终仍是 401 → token 已失效，清除登录态。
                    // TokenStore.clear() 会把 loginState 置为 false，MainActivity 立即重组回登录页。
                    if (resp.code == 401 && !isAuthEndpoint) {
                        Log.w(TAG, "INVALID_TOKEN → clear login state → back to login → $path")
                        TokenStore.clear()
                    }

                    Log.d(TAG, "result ${resp.code} ← ${request.method} $path")
                    resp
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
