package com.marco.tracker

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhotosActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var subtitle: TextView
    private val bitmapCache = object : LruCache<Long, Bitmap>(24) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).text = getString(R.string.title_photos)
        subtitle = findViewById(R.id.toolbarSubtitle)
        listView = findViewById(R.id.listView)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        listView.selector = ColorDrawable(Color.TRANSPARENT)
        findViewById<View>(R.id.filterPanel)?.visibility = View.GONE
        listView.setOnItemClickListener { _, _, position, _ ->
            @Suppress("UNCHECKED_CAST")
            val item = listView.adapter?.getItem(position) as? Pair<PhotoRow, Boolean>
                ?: return@setOnItemClickListener
            showFullScreen(item.first, item.second)
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        bitmapCache.evictAll()
        super.onDestroy()
    }

    private fun reload() {
        val appContext = applicationContext
        Thread {
            val rows = DbHelper.get(appContext).allPhotos()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                subtitle.text = resources.getQuantityString(
                    R.plurals.photos_count,
                    rows.size,
                    rows.size
                )
                emptyTitle.text = getString(R.string.empty_photos)
                emptySubtitle.text = getString(R.string.empty_photos_local)
                listView.adapter = LocalPhotoAdapter(this, rows)
                listView.emptyView = emptyView
            }
        }.start()
    }

    private fun loadLocalBitmap(photo: PhotoRow): Bitmap? {
        bitmapCache.get(photo.id)?.let { return it }
        val file = File(photo.filePath)
        if (!file.exists()) return null
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        bitmapCache.put(photo.id, bitmap)
        return bitmap
    }

    private fun showFullScreen(photo: PhotoRow, synced: Boolean) {
        val bitmap = loadLocalBitmap(photo)
        if (bitmap == null) {
            val msg = if (synced) "Ya se subió y se eliminó del móvil" else getString(R.string.photo_load_error)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val imageView = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
            setOnClickListener { dialog.dismiss() }
        }
        dialog.setContentView(imageView)
        dialog.show()
    }

    private inner class LocalPhotoAdapter(
        private val context: Context,
        private val items: List<Pair<PhotoRow, Boolean>>
    ) : BaseAdapter() {

        private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.getDefault())

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): Pair<PhotoRow, Boolean> = items[position]

        override fun getItemId(position: Int): Long = items[position].first.id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_photo, parent, false)
            val (photo, synced) = items[position]
            val cameraLabel = getString(
                if (photo.camera == SyncSettingsStore.CAMERA_FRONT) {
                    R.string.photo_camera_front
                } else {
                    R.string.photo_camera_back
                }
            )
            val kb = (photo.sizeBytes / 1024).coerceAtLeast(1)
            view.findViewById<TextView>(R.id.photoTime).text =
                timeFormat.format(Date(photo.ts))
            view.findViewById<TextView>(R.id.photoMeta).text =
                if (photo.width != null && photo.height != null) {
                    getString(
                        R.string.photo_meta_format,
                        cameraLabel,
                        "${photo.width}x${photo.height}",
                        kb
                    )
                } else {
                    getString(R.string.photo_meta_no_dim_format, cameraLabel, kb)
                }
            val statusView = view.findViewById<TextView>(R.id.photoStatus)
            statusView.visibility = View.VISIBLE
            val bitmap = loadLocalBitmap(photo)
            val missingAfterSync = bitmap == null && synced
            if (photo.isDark) {
                val luma = photo.luma ?: 0f
                val darkLabel = String.format(
                    Locale.getDefault(),
                    getString(R.string.photo_status_dark_mark),
                    luma
                )
                statusView.text = if (missingAfterSync) "$darkLabel · eliminada local" else darkLabel
                statusView.setTextColor(context.getColor(R.color.warning_text))
            } else {
                statusView.text = when {
                    missingAfterSync -> "Subida · eliminada del móvil"
                    synced -> getString(R.string.photo_status_synced)
                    else -> getString(R.string.photo_status_pending)
                }
                statusView.setTextColor(
                    context.getColor(if (missingAfterSync) R.color.text_muted else R.color.primary)
                )
            }
            val thumb = view.findViewById<ImageView>(R.id.photoThumb)
            thumb.setImageBitmap(bitmap)
            return view
        }
    }
}
