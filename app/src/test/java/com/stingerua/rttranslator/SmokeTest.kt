package com.stingerua.rttranslator
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlinx.coroutines.flow.MutableStateFlow
import com.stingerua.rttranslator.net.PeerLink

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SmokeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private fun shot(a: MainActivity, name: String) {
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        java.io.FileOutputStream("/tmp/shot-$name.png").use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(o: Any, f: String) = o.javaClass.getDeclaredField(f).apply { isAccessible = true }.get(o) as MutableStateFlow<T>
    @Test fun launches() {
        com.google.mlkit.common.MlKit.initialize(org.robolectric.RuntimeEnvironment.getApplication())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val vm = ViewModelProvider(a)[TranslatorViewModel::class.java]
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(500)
        println("INITIAL " + vm.ui.value + " " + vm.linkState.value)
        shot(a, "start")
        val ui = flow<UiState>(vm, "_ui")
        val link = flow<PeerLink.State>(vm.javaClass.getDeclaredField("link").apply { isAccessible = true }.get(vm)!!, "_state")
        a.runOnUiThread {
            link.value = PeerLink.State("192.168.1.20", "192.168.1.25")
            ui.value = UiState(model = ModelState.READY, recording = true, myLive = "и захвати с собой", phrases = listOf(
                Phrase(1, false, "Доброе утро, во сколько ты сегодня", "Günaydın, bugün saat kaçta"),
                Phrase(2, true, "Доброе утро, буду через двадцать минут", "Günaydın, yirmi dakika sonra orada olacağım")))
        }
        rule.mainClock.advanceTimeBy(1200)
        shot(a, "rec")
        a.runOnUiThread { ui.value = ui.value.copy(recording = false, myLive = "") }
        rule.mainClock.advanceTimeBy(1200)
        shot(a, "idle")
    }
}
