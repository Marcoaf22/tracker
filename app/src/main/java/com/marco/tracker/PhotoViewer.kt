package com.marco.tracker

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.Window

class PhotoViewer private constructor(
    private val dialog: Dialog,
    private val imageView: ZoomablePhotoView
) {

    val isShowing: Boolean get() = dialog.isShowing

    fun setBitmap(bitmap: Bitmap) {
        imageView.setBitmap(bitmap)
    }

    fun dismiss() {
        if (dialog.isShowing) dialog.dismiss()
    }

    companion object {
        fun show(activity: Activity): PhotoViewer {
            val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val content = LayoutInflater.from(activity)
                .inflate(R.layout.view_photo_viewer, null, false)
            val imageView = content.findViewById<ZoomablePhotoView>(R.id.photoViewerImage)
            content.findViewById<View>(R.id.photoViewerRotate).setOnClickListener {
                imageView.rotate90()
            }
            content.findViewById<View>(R.id.photoViewerClose).setOnClickListener {
                dialog.dismiss()
            }
            dialog.setContentView(content)
            dialog.show()
            return PhotoViewer(dialog, imageView)
        }
    }
}
