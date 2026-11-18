package com.fitnesspro.core.datastore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsDataStoreTest {

    private lateinit var store: SettingsDataStore

    @Before
    fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        store = SettingsDataStore(context)
    }

    @Test
    fun `首次启动使用系统闹铃音 30 秒循环`() = runTest {
        val s = store.current()
        assertNull(s.restSoundUri)
        assertNull(s.restSoundName)
        assertEquals(30, s.restSoundDurationSeconds)
        assertTrue(s.restSoundLoopEnabled)
    }

    @Test
    fun `选择手机自带铃声后可从 Flow 读回`() = runTest {
        val uri = "content://media/external/audio/media/7"
        store.setRestSound(uri, "晨间闹钟")
        val s = store.settings.first()
        assertEquals(uri, s.restSoundUri)
        assertEquals("晨间闹钟", s.restSoundName)
    }

    @Test
    fun `选择本地 mp3 后引用与文件名可持久化`() = runTest {
        val ref = "local:rest_alarm_sound.mp3"
        store.setRestSound(ref, "我的铃声.mp3")
        val s = store.current()
        assertEquals(ref, s.restSoundUri)
        assertEquals("我的铃声.mp3", s.restSoundName)
    }

    @Test
    fun `恢复默认会清掉 URI 与名称 不留空字符串中间态`() = runTest {
        store.setRestSound("local:rest_alarm_sound.mp3", "我的铃声.mp3")
        store.setRestSound(null, null)
        val s = store.current()
        assertNull(s.restSoundUri)
        assertNull(s.restSoundName)
    }

    @Test
    fun `零秒是合法的无限响铃 不能被 coerceIn 吞掉`() = runTest {
        store.setRestSoundDurationSeconds(0)
        assertEquals(0, store.current().restSoundDurationSeconds)
    }

    @Test
    fun `响铃时长上限 600 秒`() = runTest {
        store.setRestSoundDurationSeconds(120)
        assertEquals(120, store.current().restSoundDurationSeconds)
        store.setRestSoundDurationSeconds(9999)
        assertEquals(600, store.current().restSoundDurationSeconds)
    }

    @Test
    fun `关闭循环后仍可读回`() = runTest {
        store.setRestSoundLoopEnabled(false)
        assertFalse(store.current().restSoundLoopEnabled)
    }

    @Test
    fun `重置偏好会恢复默认铃声设置`() = runTest {
        store.setRestSound("local:rest_alarm_sound.ogg", "x.ogg")
        store.setRestSoundDurationSeconds(75)
        store.setRestSoundLoopEnabled(false)
        store.resetToDefaults()
        val s = store.current()
        assertNull(s.restSoundUri)
        assertEquals(30, s.restSoundDurationSeconds)
        assertTrue(s.restSoundLoopEnabled)
    }

    @Test
    fun `语音教练默认关闭 分项默认开启`() = runTest {
        val s = store.current()
        assertFalse(s.voiceCoachEnabled)
        assertTrue(s.voiceCoachExerciseIntro)
        assertTrue(s.voiceCoachSetIntro)
        assertTrue(s.voiceCoachRestCue)
        assertTrue(s.voiceCoachDuckMusic)
    }

    @Test
    fun `五个语音教练开关都能独立持久化`() = runTest {
        store.setVoiceCoachEnabled(true)
        store.setVoiceCoachExerciseIntro(false)
        store.setVoiceCoachSetIntro(false)
        store.setVoiceCoachRestCue(false)
        store.setVoiceCoachDuckMusic(false)

        val s = store.current()
        assertTrue(s.voiceCoachEnabled)
        assertFalse(s.voiceCoachExerciseIntro)
        assertFalse(s.voiceCoachSetIntro)
        assertFalse(s.voiceCoachRestCue)
        assertFalse(s.voiceCoachDuckMusic)

        // 与老开关互不干扰：关掉分项不会顺手改掉休息结束播报
        assertFalse(s.restTtsEnabled)
    }

    @Test
    fun `重置偏好会把语音教练恢复成默认全关`() = runTest {
        store.setVoiceCoachEnabled(true)
        store.setVoiceCoachDuckMusic(false)
        store.resetToDefaults()
        assertFalse(store.current().voiceCoachEnabled)
        assertTrue(store.current().voiceCoachDuckMusic)
    }
}
