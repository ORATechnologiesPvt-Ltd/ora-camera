package com.zyvo.oracamera.gallery

import android.content.Context
import android.content.Intent
import android.provider.MediaStore

object GalleryHelper {
    fun openGallery(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            type = "image/*"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
