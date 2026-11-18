package com.fitnesspro.feature.workout.timer

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.fitnesspro.core.media.sound.RestSoundStore
import com.fitnesspro.core.model.RestSoundRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RestAlarmSoundTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `本地引用只解析到 filesDir 内的文件`() {
        assertEquals(
            File(context.filesDir, "rest_alarm_sound.mp3"),
            RestSoundStore.fileFor(context, RestSoundRef.local("rest_alarm_sound.mp3")),
        )
        assertNull(RestSoundStore.fileFor(context, "content://media/external/audio/media/1"))
    }

    @Test
    fun `构造相对路径的引用不能逃出 filesDir`() {
        assertNull(RestSoundStore.fileFor(context, RestSoundRef.local("../secret.db")))
        assertNull(RestSoundStore.fileFor(context, RestSoundRef.local("sub/../secret.db")))
    }

    @Test
    fun `导入音频会复制进内部存储并返回 local 引用`() {
        val uri = Uri.parse("content://test/audio/song.mp3")
        val bytes = ByteArray(128) { (it % 7).toByte() }
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

        val (ref, _) = RestSoundStore.import(context, uri).getOrThrow()
        assertTrue("导入后应写成本地引用", RestSoundRef.isLocal(ref))

        val file = RestSoundStore.fileFor(context, ref)
        checkNotNull(file)
        assertTrue(file.exists())
        assertEquals(bytes.size.toLong(), file.length())
    }

    @Test
    fun `导入空文件应失败而不是写入一个空铃声`() {
        val uri = Uri.parse("content://test/audio/empty.mp3")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(ByteArray(0)))
        assertTrue(RestSoundStore.import(context, uri).isFailure)
    }
}
