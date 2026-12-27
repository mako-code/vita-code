package dev.mako.vita.code.update

import android.content.Intent
import android.provider.MediaStore
import dev.mako.vita.code.Phone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutsideScreenTest {
    @Test fun aPickerOrCameraStillOwnsTheScreenUntilWeResume() = with(Phone()) {
        try {
            for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, MediaStore.ACTION_IMAGE_CAPTURE)) {
                activity.startActivityForResult(Intent(action), 42)
                leave()
                assertTrue(action, app.outside)
                come()
                assertFalse(app.outside)
            }
        } finally {
            end()
        }
    }
}
