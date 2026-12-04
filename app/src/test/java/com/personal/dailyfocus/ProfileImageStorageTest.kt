package com.personal.dailyfocus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProfileImageStorageTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun largeImageIsDownsampledAndPersistedLocally() {
        val source = File(context.cacheDir, "large-profile-source.jpg")
        val bitmap = Bitmap.createBitmap(1800, 1200, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(source).use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
            }
        } finally {
            bitmap.recycle()
        }

        val savedPath = ProfileImageStorage.save(context, Uri.fromFile(source))
        val savedImage = File(savedPath)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(savedPath, bounds)

        assertTrue(savedImage.exists())
        assertTrue(maxOf(bounds.outWidth, bounds.outHeight) <= 1024)
        val preview = ProfileImageStorage.loadForDisplay(savedImage)
        assertTrue(preview != null)
        preview?.recycle()

        val replacement = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(source).use { output ->
                assertTrue(replacement.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally {
            replacement.recycle()
        }
        assertTrue(ProfileImageStorage.save(context, Uri.fromFile(source)) == savedPath)
        val replacementBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(savedPath, replacementBounds)
        assertTrue(replacementBounds.outWidth <= 320)
        assertTrue(replacementBounds.outHeight <= 180)
        source.delete()
        savedImage.delete()
    }

    @Test
    fun unsupportedImageFailsWithoutCrashingOrSaving() {
        val source = File(context.cacheDir, "unsupported-profile-image.txt")
        source.writeText("not an image")

        try {
            ProfileImageStorage.save(context, Uri.fromFile(source))
            fail("Unsupported image data should be rejected.")
        } catch (_: IOException) {
            assertTrue(source.delete())
        }
    }
}
