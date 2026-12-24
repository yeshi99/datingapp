package com.dating.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavType
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.dating.app.data.api.RetrofitClient
import com.dating.app.data.api.TokenStore
import com.dating.app.ui.screens.ChatScreen
import com.dating.app.ui.screens.ConversationListScreen
import com.dating.app.ui.screens.EditProfileScreen
import com.dating.app.ui.screens.LoginScreen
import com.dating.app.ui.screens.PhotosScreen
import com.dating.app.ui.screens.ProfileScreen
import com.dating.app.ui.screens.SearchScreen
import com.dating.app.ui.theme.DatingAppTheme
import kotlinx.coroutines.CoroutineScope

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 恢复持久化登录态（token/userId/nickname）
        TokenStore.init(this)
        setContent {
            DatingAppTheme {
                AppScaffold()
            }
        }
    }
}

private data class BottomItem(val route: String, val label: String, val icon: () -> ImageVector)

private val bottomItems = listOf(
    BottomItem("discover", "发现", { Icons.Default.Search }),
    BottomItem("profile_me", "我的", { Icons.Default.Person }),
    BottomItem("photos", "照片", { Icons.Default.PhotoLibrary }),
    BottomItem("messages", "消息", { Icons.Default.ChatBubble }),
)

@Composable
fun AppScaffold() {
    // 可观察登录态：TokenStore.clear() 后自动变为 false，界面立即回登录页
    val isLoggedIn by TokenStore.loginState.collectAsState()

    if (!isLoggedIn) {
        LoginScreen(onLoginSuccess = {
            // TokenStore.save() 已把 loginState 更新为 true，Compose 会自动切换到主界面
        })
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // 编辑资料保存成功后 +1，触发"我的资料"页重新拉取
    var profileRefreshKey by remember { mutableStateOf(0) }

    // 登录页、聊天详情页、编辑资料页隐藏底部导航
    // 注意：currentRoute 是「实际路由」(如 chat/123/张三)，不能用带占位符的模板字符串匹配
    val showBottomBar = currentRoute != "login" &&
        currentRoute?.startsWith("chat/") != true &&
        currentRoute != "edit_profile"

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomItems.forEach { item ->
                        NavigationBarItem(
                            selected = currentRoute == item.route,
                            onClick = {
                                if (currentRoute != item.route) {
                                    navController.navigate(item.route) {
                                        // 不从 graph.startDestinationId 取（它在"登录后"仍是 login，
                                        // 会导致 popUpTo 行为异常）。直接弹回当前 tab 栈底即可。
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(item.icon(), contentDescription = item.label) },
                            label = { Text(item.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            // 已登录才进入主 NavHost；未登录由上面的 LoginScreen 全屏处理
            startDestination = "discover",
            modifier = Modifier.padding(padding)
        ) {
            // 功能 3：查询用户
            composable("discover") {
                SearchScreen(onOpenUser = { userId ->
                    navController.navigate("profile/$userId")
                })
            }
            // 功能 2：我的资料
            composable("profile_me") {
                ProfileScreen(
                    userId = null,
                    onChatWithPeer = { /* 自己不能跟自己聊 */ },
                    onEditProfile = { navController.navigate("edit_profile") },
                    refreshKey = profileRefreshKey
                )
            }
            // 填写/编辑我的资料
            composable("edit_profile") {
                EditProfileScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = {
                        profileRefreshKey++
                        navController.popBackStack()
                    }
                )
            }
            // 功能 1：照片管理
            composable("photos") {
                PhotosScreen()
            }
            // 功能 4：会话列表
            composable("messages") {
                ConversationListScreen(onOpenConversation = { conv ->
                    navController.navigate("chat/${conv.id}/${conv.peerNickname}")
                })
            }
            // 功能 2：他人资料详情
            composable(
                route = "profile/{userId}",
                arguments = listOf(navArgument("userId") { type = NavType.LongType })
            ) { entry ->
                val userId = entry.arguments?.getLong("userId") ?: 0L
                ProfileScreen(userId = userId, onChatWithPeer = { peerId ->
                    navController.navigate("chat_new/$peerId")
                })
            }
            // 与新对象发起会话再进入聊天页
            composable(
                route = "chat_new/{peerId}",
                arguments = listOf(navArgument("peerId") { type = NavType.LongType })
            ) { entry ->
                val peerId = entry.arguments?.getLong("peerId") ?: 0L
                CreateThenChat(peerId, navController)
            }
            // 聊天页
            composable(
                route = "chat/{conversationId}/{peerName}",
                arguments = listOf(
                    navArgument("conversationId") { type = NavType.LongType },
                    navArgument("peerName") { type = NavType.StringType }
                )
            ) { entry ->
                ChatScreen(
                    conversationId = entry.arguments?.getLong("conversationId") ?: 0L,
                    peerName = entry.arguments?.getString("peerName") ?: "聊天",
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}

/** 进入聊天前先调 POST /conversations 建立会话，然后跳到聊天页 */
@Composable
private fun CreateThenChat(peerId: Long, navController: NavController) {
    LaunchedEffect(peerId) {
        try {
            val resp = RetrofitClient.api.createConversation(mapOf("peerId" to peerId))
            val conv = resp.body()?.data
            if (conv != null) {
                navController.navigate("chat/${conv.id}/${conv.peerNickname ?: "用户${conv.peerId}"}") {
                    popUpTo("chat_new/{peerId}") { inclusive = true }
                }
            } else {
                navController.popBackStack()
            }
        } catch (e: Exception) {
            navController.popBackStack()
        }
    }
    Box {}
}
