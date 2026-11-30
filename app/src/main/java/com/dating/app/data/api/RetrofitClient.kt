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

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // ① 401 兜底（放在最外层）：下面鉴权拦截器已尝试过两种前缀，
            //    到这里仍是 401 才说明 token 真的失效，清除登录态
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.code == 401 && TokenStore.isLogin) {
                    Log.e(TAG, "FINAL 401 → clear token")
                    TokenStore.clear()
                }
                response
            }
            // ② 鉴权头拦截器：按配置前缀发送；若 401 自动改用另一种前缀重试一次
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
                        .header("Authorization", "$prefix $token").build()
                    Log.d(TAG, "AUTH[$prefix] token=${token.take(12)}... → ${request.method} $path")
                    val response = chain.proceed(first)

                    if (response.code == 401) {
                        // 前缀不匹配时 DRF 返回 401 "credentials were not provided"，
                        // 自动换另一种前缀重试，避免来回改配置
                        response.close()
                        val alternate = if (prefix.equals("JWT", true)) "Bearer" else "JWT"
                        val retry = request.newBuilder()
                            .header("Authorization", "$alternate $token").build()
                        Log.w(TAG, "401 with $prefix → retry with $alternate → $path")
                        val retryResp = chain.proceed(retry)
                        Log.d(TAG, "retry result: ${retryResp.code}")
                        retryResp
                    } else {
                        response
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
