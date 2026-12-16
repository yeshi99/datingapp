package com.dating.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.dating.app.data.api.RetrofitClient
import com.dating.app.data.model.UpdateProfileRequest
import com.dating.app.data.model.User
import kotlinx.coroutines.launch

/**
 * 功能：填写 / 编辑我的资料
 *
 * 后端接口：
 *   GET  /users/me/  进入时回显当前资料
 *   PATCH /users/me/ 保存修改（部分更新）
 *
 * 字段：昵称、性别、年龄、城市、职业、个人简介、兴趣标签（逗号分隔）。
 * 保存成功后回调 onSaved，由外部刷新资料页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var nickname by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("F") }   // M=男 F=女，与注册/后端约定一致
    var age by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var job by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var tagsText by remember { mutableStateOf("") }   // 展示用，逗号分隔

    // 进入页面先加载现有资料回显
    LaunchedEffect(Unit) {
        try {
            val resp = RetrofitClient.api.getMe()
            val user = resp.body()?.data
            if (resp.isSuccessful && user != null) {
                nickname = user.nickname
                gender = normalizeGender(user.gender)
                age = if (user.age > 0) user.age.toString() else ""
                city = user.city ?: ""
                job = user.job ?: ""
                bio = user.bio ?: ""
                tagsText = user.tags?.joinToString("、") ?: ""
            } else {
                errorMsg = "加载资料失败(${resp.code()})"
            }
        } catch (e: Exception) {
            errorMsg = "网络异常：${e.message}"
        }
        loading = false
    }

    fun submit() {
        // 前端校验，避免后端 400
        if (nickname.isBlank()) { errorMsg = "请输入昵称"; return }
        if (nickname.length > 50) { errorMsg = "昵称不能超过 50 字"; return }
        val ageInt = age.toIntOrNull()
        if (age.isNotBlank() && (ageInt == null || ageInt !in 1..120)) {
            errorMsg = "年龄需为 1-120 之间的数字"; return
        }

        errorMsg = null
        saving = true
        scope.launch {
            try {
                val tags = tagsText.split("、", ",", "，", " ")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(10)
                val req = UpdateProfileRequest(
                    nickname = nickname.trim(),
                    gender = gender,
                    age = ageInt,
                    city = city.trim().ifBlank { null },
                    job = job.trim().ifBlank { null },
                    bio = bio.trim().ifBlank { null },
                    tags = tags.ifEmpty { null }
                )
                val resp = RetrofitClient.api.updateMe(req)
                if (resp.isSuccessful) {
                    onSaved()
                } else {
                    errorMsg = "保存失败(${resp.code()})${parseMsg(resp.errorBody()?.string())}"
                }
            } catch (e: Exception) {
                errorMsg = "网络异常：${e.message}"
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("填写资料") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("让大家更好地认识你", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.take(50) },
                label = { Text("昵称 *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            // 性别选择
            Text("性别", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = gender == "F",
                    onClick = { gender = "F" },
                    label = { Text("女生") }
                )
                FilterChip(
                    selected = gender == "M",
                    onClick = { gender = "M" },
                    label = { Text("男生") }
                )
            }

            OutlinedTextField(
                value = age,
                onValueChange = { age = it.filter { c -> c.isDigit() }.take(3) },
                label = { Text("年龄") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = city,
                onValueChange = { city = it.take(50) },
                label = { Text("城市") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = job,
                onValueChange = { job = it.take(50) },
                label = { Text("职业") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it.take(500) },
                label = { Text("个人简介") },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = tagsText,
                onValueChange = { tagsText = it },
                label = { Text("兴趣标签（用逗号或顿号分隔）") },
                placeholder = { Text("旅行、摄影、美食") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            errorMsg?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { submit() },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                }
                Text("保存资料")
            }
        }
    }
}

/** 把后端可能的 MALE/FEMALE/M/F 归一化为 M/F */
private fun normalizeGender(g: String): String = when (g.uppercase()) {
    "F", "FEMALE" -> "F"
    "M", "MALE" -> "M"
    else -> "F"
}

/** 简单提取后端错误 detail，避免展示整段 JSON */
private fun parseMsg(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        ?.let { "：$it" } ?: ""
}
