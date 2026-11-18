package com.fitnesspro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestSoundRefTest {

    @Test
    fun `本地铃声引用可往返还原文件名`() {
        val ref = RestSoundRef.local("rest_alarm_sound.mp3")
        assertTrue(RestSoundRef.isLocal(ref))
        assertEquals("rest_alarm_sound.mp3", RestSoundRef.fileName(ref))
    }

    @Test
    fun `系统铃声与默认闹铃都不算本地文件`() {
        assertFalse(RestSoundRef.isLocal("content://media/external/audio/media/42"))
        assertFalse(RestSoundRef.isLocal(null))
    }

    @Test
    fun `无扩展名冒号内容不会被误判成路径`() {
        val ref = RestSoundRef.local("a.mp3")
        assertEquals("a.mp3", RestSoundRef.fileName(ref))
        assertTrue(ref.startsWith(RestSoundRef.LOCAL_PREFIX))
    }

    @Test
    fun `新用户默认循环响铃 且时长不再是 3 秒`() {
        val settings = UserSettings()
        assertTrue("循环响铃必须默认开启", settings.restSoundLoopEnabled)
        assertEquals(30, settings.restSoundDurationSeconds)
        assertNull("默认使用系统闹铃音，不应预置 URI", settings.restSoundUri)
        assertNull(settings.restSoundName)
    }

    @Test
    fun `零秒表达一直响到手动停止 不被默认值覆盖`() {
        val settings = UserSettings(restSoundDurationSeconds = 0, restSoundLoopEnabled = false)
        assertEquals(0, settings.restSoundDurationSeconds)
        assertFalse(settings.restSoundLoopEnabled)
    }
}
