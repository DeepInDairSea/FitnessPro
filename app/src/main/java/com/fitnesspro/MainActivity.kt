package com.fitnesspro

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitnesspro.core.designsystem.theme.FitnessProTheme
import com.fitnesspro.core.designsystem.theme.customThemeFrom
import com.fitnesspro.core.domain.repository.SettingsRepository
import com.fitnesspro.core.domain.repository.WorkoutRepository
import com.fitnesspro.core.model.ThemeMode
import com.fitnesspro.core.model.ThemePreset
import com.fitnesspro.feature.workout.timer.RestTimerActions
import com.fitnesspro.navigation.FitnessProNavHost
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var workoutRepository: WorkoutRepository

    /**
     * 从休息/响铃通知点进来时要直接打开的训练会话。
     *
     * 为 null 表示"正常启动"（走首页）。这个值要等仓库查出进行中的会话才能确定，
     * 所以是 state 而不是构造参数。
     */
    private var startWorkoutSessionId by mutableStateOf<Long?>(null)

    /** 本次冷启动是不是"从通知点进来" */
    private var fromNotification by mutableStateOf(false)

    /** 通知场景下是否已查到进行中的会话（查完才放行界面，避免闪一下首页） */
    private var notificationSessionResolved by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // splash 与 Bento 画布同渐变，保持到首帧 ready 再移除（跳过退出动画）
        var contentDrawn = false
        installSplashScreen().apply {
            setKeepOnScreenCondition { !contentDrawn }
            setOnExitAnimationListener { it.remove() }
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        handleNotificationIntent(intent)

        setContent {
            // 品牌页先于主题内容：与系统启动画面（同色底+logo）无缝衔接，短暂停留后进主界面
            var showSplash by remember { mutableStateOf(true) }
            val versionName = remember {
                runCatching {
                    packageManager.getPackageInfo(packageName, 0).versionName
                }.getOrNull().orEmpty().ifBlank { "1.0" }
            }
            // 首帧（品牌页）绘制完成后释放系统启动画面：必须放在 return@setContent 之前，
            // 否则显示品牌页期间不会组合，系统画面会一直盖住品牌页直到主界面出现
            LaunchedEffect(Unit) { contentDrawn = true }
            // 通知冷启动时先别进主界面：会话 id 要查库，等查到了再一次性落到训练页，
            // 否则会先闪一下首页再跳走，反而更像"应用重启了"
            if (showSplash || (fromNotification && !notificationSessionResolved)) {
                SplashScreen(versionName = versionName, onFinished = { showSplash = false })
                return@setContent
            }

            val userSettings by settings.settings
                .collectAsStateWithLifecycle(initialValue = null)

            val wallpaper = userSettings?.wallpaperUri?.let { uri ->
                // 壁纸已复制到 filesDir（选图时完成），这里降采样解码避免大图 OOM
                val file = File(filesDir, uri)
                remember(uri) {
                    if (file.exists()) {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                    } else {
                        null
                    }
                }.also {
                    android.util.Log.w("FPWP", "uri=$uri file=${file.absolutePath} exists=${file.exists()} bitmap=${it != null}")
                }
            }

            FitnessProTheme(
                themeMode = userSettings?.themeMode ?: ThemeMode.SYSTEM,
                hasWallpaper = wallpaper != null,
                themePreset = userSettings?.themePreset ?: ThemePreset.BENTO_SOFT,
                customTheme = userSettings?.let(::customThemeFrom),
            ) {
                Box(Modifier.fillMaxSize()) {
                    wallpaper?.let { bitmap ->
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alpha = userSettings?.wallpaperOpacity ?: 0.35f,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // onboardingCompleted 为 false（首次启动）时进入引导；
                    // 设置未加载完（null）时不引导，避免误判
                    FitnessProNavHost(
                        showOnboarding = userSettings?.onboardingCompleted == false,
                        startWorkoutSessionId = startWorkoutSessionId,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 单 Activity + NEW_TASK|CLEAR_TOP 时通知很可能复用已有 Activity；
        // 不 setIntent / 不在这里重新解析，fromNotification 就永远读不到，点了通知像没反应。
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    /**
     * 从状态栏的休息/响铃通知点进来：用户意图是"接着练"，直接落到进行中的训练页。
     *
     * 这里的协程**必须吞掉异常**：之前只有 try/finally，仓库/数据库抛的任何异常
     * 都会变成未捕获的协程异常直接杀进程 —— 表现就是"点通知进 App 一闪就退"。
     * 查不到进行中会话时退回首页，绝不能让 id=0 流进训练页（那会加载一个不存在的会话）。
     */
    private fun handleNotificationIntent(incoming: Intent?) {
        fromNotification =
            incoming?.getBooleanExtra(RestTimerActions.EXTRA_OPEN_WORKOUT, false) == true
        if (!fromNotification) return

        notificationSessionResolved = false
        startWorkoutSessionId = null
        lifecycleScope.launch {
            // 必须有限时：数据库被锁/冷启动慢时，界面会因为
            // (fromNotification && !notificationSessionResolved) 一直停在品牌页，
            // 表现就是"点通知进不去"。1.5 秒还没查到就按没有会话处理，正常进首页。
            val sessionId = runCatching {
                withTimeout(1_500L) {
                    workoutRepository.observeActiveSessions()
                        .catch { emit(emptyList()) }
                        .first()
                        .firstOrNull()?.id
                }
            }.getOrNull()
            startWorkoutSessionId = sessionId?.takeIf { it > 0L }
            notificationSessionResolved = true
        }
    }
}
