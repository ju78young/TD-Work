package com.ju78young.tdworklog.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * 사진 파일 보관소. 사용자가 찍거나 고른 사진은 files/photos/ 에만 두고,
 * 기본 자료 사진은 assets/seed/img/ 에서 그대로 읽는다.
 */
object ImageStore {

    private const val PHOTO_DIR = "photos"
    private const val MAX_IMPORT_PX = 2400

    /** 같은 밀리초에 여러 장을 넣어도 이름이 겹치지 않게 하는 번호 */
    private val seq = AtomicInteger(0)

    fun photosDir(ctx: Context): File = File(ctx.filesDir, PHOTO_DIR).apply { mkdirs() }

    /** 사진 파일 경로 — 이름에 경로 구분자가 들어와도 사진 폴더 밖을 가리키지 않는다 */
    fun fileFor(ctx: Context, name: String): File = File(photosDir(ctx), File(name).name)

    /** 갤러리·카메라에서 받은 Uri 를 앱 사진 폴더로 복사하고 파일 이름을 돌려준다. */
    fun importUri(ctx: Context, uri: Uri): String? {
        val tmp = try {
            File.createTempFile("import_", ".bin", ctx.cacheDir)
        } catch (t: Throwable) {
            return null
        }
        return try {
            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            input.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            importFile(ctx, tmp)
        } catch (t: Throwable) {
            null
        } finally {
            tmp.delete()
        }
    }

    /** 이미 파일이 된 사진을 앱 사진 폴더로 옮겨 담는다(카메라 촬영본). */
    fun importFile(ctx: Context, src: File): String? {
        if (!src.exists() || src.length() == 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_IMPORT_PX)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = BitmapFactory.decodeFile(src.absolutePath, opts) ?: return null
            bmp = rotateByExif(src, bmp) ?: bmp
            bmp = shrink(bmp, MAX_IMPORT_PX)

            val name = newPhotoName(ctx)
            val out = File(photosDir(ctx), name)
            out.outputStream().use { stream ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, stream)
            }
            bmp.recycle()
            // 쓰다가 실패해 빈 파일이 남으면 사진으로 넣지 않는다
            if (!out.exists() || out.length() <= 0L) {
                out.delete()
                return null
            }
            name
        } catch (t: Throwable) {
            null
        }
    }

    private fun newPhotoName(ctx: Context): String {
        val dir = photosDir(ctx)
        while (true) {
            val name = "p_${System.currentTimeMillis()}_${seq.incrementAndGet()}_${(100..999).random()}.jpg"
            if (!File(dir, name).exists()) return name
        }
    }

    /**
     * 화면에 맞는 크기로 디코딩한다. maxPx 는 긴 변 기준.
     * 확대해서 읽어야 하는 도면은 3600px 정도로 읽는다.
     */
    fun loadBitmap(ctx: Context, isAsset: Boolean, path: String, maxPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // inJustDecodeBounds=true 이면 decodeStream 은 성공해도 항상 null 을 돌려준다.
            // 크기만 읽는 단계라 반환값을 보지 말고, 못 연 경우(outWidth 0)만 아래에서 걸러낸다.
            open(ctx, isAsset, path)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            // 여기서는 진짜 픽셀을 읽으므로 null 이면 열지 못한 것이다
            val bmp = open(ctx, isAsset, path)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            if (bmp.width <= 0 || bmp.height <= 0) {
                bmp.recycle()
                return null
            }
            shrink(bmp, maxPx)
        } catch (t: Throwable) {
            null
        }
    }

    /** 사진의 원본 가로·세로 픽셀 크기 — PDF 쪽 나눠 그리기 전에 비율만 알 때 쓴다 */
    fun bounds(ctx: Context, isAsset: Boolean, path: String): Pair<Int, Int>? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(ctx, isAsset, path)?.use { BitmapFactory.decodeStream(it, null, o) }
            if (o.outWidth <= 0 || o.outHeight <= 0) null else o.outWidth to o.outHeight
        } catch (t: Throwable) {
            null
        }
    }

    fun delete(ctx: Context, isAsset: Boolean, path: String) {
        if (isAsset || path.isBlank()) return
        runCatching { fileFor(ctx, path).delete() }
    }

    // ------------------------------------------------------------------ 내부

    private fun open(ctx: Context, isAsset: Boolean, path: String): InputStream? = try {
        if (isAsset) ctx.assets.open("seed/$path") else fileFor(ctx, path).inputStream()
    } catch (t: Throwable) {
        null
    }

    private fun sampleSize(w: Int, h: Int, maxPx: Int): Int {
        var sample = 1
        var longSide = max(w, h)
        while (longSide / sample > maxPx * 2) sample *= 2
        return sample
    }

    private fun shrink(bmp: Bitmap, maxPx: Int): Bitmap {
        val longSide = max(bmp.width, bmp.height)
        if (longSide <= maxPx) return bmp
        val ratio = maxPx.toFloat() / longSide
        val nb = Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
        if (nb !== bmp) bmp.recycle()
        return nb
    }

    private fun rotateByExif(src: File, bmp: Bitmap): Bitmap? {
        return try {
            val exif = ExifInterface(src.absolutePath)
            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) return null
            val m = Matrix().apply { postRotate(degrees) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            rotated
        } catch (t: Throwable) {
            null
        }
    }
}
