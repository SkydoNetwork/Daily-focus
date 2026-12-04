package com.personal.dailyfocus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object ProfileImageStorage {
    private const val MAX_IMAGE_DIMENSION = 1024

    fun save(context: Context, uri: Uri): String {
        if (!hasSupportedImageSignature(context, uri)) {
            throw IOException("The selected file is not a supported image format.")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInput(context, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("The selected file is not a supported image.")
        }

        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_IMAGE_DIMENSION) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = openInput(context, uri).use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IOException("The selected image could not be decoded.")

        try {
            val directory = File(context.filesDir, "profile")
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("The profile image directory could not be created.")
            }
            val destination = File(directory, "profile_photo.jpg")
            val atomicFile = AtomicFile(destination)
            var output: FileOutputStream? = null
            try {
                output = atomicFile.startWrite()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)) {
                    throw IOException("The selected image could not be saved.")
                }
                atomicFile.finishWrite(output)
                output = null
            } catch (exception: IOException) {
                output?.let(atomicFile::failWrite)
                throw exception
            }
            return destination.absolutePath
        } finally {
            bitmap.recycle()
        }
    }

    fun loadForDisplay(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_IMAGE_DIMENSION) {
            sampleSize *= 2
        }
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        )
    }

    private fun openInput(context: Context, uri: Uri) =
        context.contentResolver.openInputStream(uri)
            ?: throw IOException("The selected image is no longer accessible.")

    private fun hasSupportedImageSignature(context: Context, uri: Uri): Boolean {
        val header = ByteArray(12)
        var bytesRead = 0
        openInput(context, uri).use { input ->
            while (bytesRead < header.size) {
                val count = input.read(header, bytesRead, header.size - bytesRead)
                if (count < 0) break
                bytesRead += count
            }
        }
        if (bytesRead < 2) return false
        return (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) ||
            (bytesRead >= 8 &&
                header.copyOfRange(0, 8).contentEquals(
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
                )
                ) ||
            (bytesRead >= 6 &&
                String(header, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a")
                ) ||
            (bytesRead >= 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WEBP"
                ) ||
            (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) ||
            (bytesRead >= 12 &&
                String(header, 4, 4, Charsets.US_ASCII) == "ftyp" &&
                String(header, 8, 4, Charsets.US_ASCII) in setOf("avif", "heic", "heix", "mif1")
                )
    }
}
