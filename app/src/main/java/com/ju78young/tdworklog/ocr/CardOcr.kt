package com.ju78young.tdworklog.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

/**
 * 명함 사진 글자 읽기 — ML Kit Text Recognition(한국어, 앱에 모델 내장).
 * 모델이 APK 안에 들어 있어 인터넷 없이 기기 안에서만 읽는다(사진이 밖으로 나가지 않음).
 */
object CardOcr {

    fun recognize(
        bitmap: Bitmap,
        onResult: (List<CardLine>) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { text ->
                val lines = ArrayList<CardLine>()
                for (block in text.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox
                        lines += CardLine(line.text, box?.height() ?: 0)
                    }
                }
                recognizer.close()
                onResult(lines)
            }
            .addOnFailureListener { e ->
                recognizer.close()
                onError(e)
            }
    }
}
