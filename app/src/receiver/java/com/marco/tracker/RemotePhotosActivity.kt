package com.marco.tracker

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class RemotePhotosActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<RemotePhoto>

    private val imageExecutor = Executors.newFixedThreadPool(3)
    private val bitmapCache = object : LruCache<Long, Bitmap>(24) {}
    private val rows = ArrayList<RemotePhoto>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote_list)
        val deviceId = DeviceDetailActivity.deviceId(intent)
        val displayName = DeviceDetailActivity.displayName(intent).ifBlank { deviceId }
        if (deviceId.isBlank()) {
            finish()
            return
        }
        listView = findViewById(R.id.remoteListView)
        toolbarSubtitle = findViewById(R.id.toolbarSubtitle)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_photos)
        toolbarSubtitle.text = displayName
        listView.setOnItemClickListener { _, _, position, _ ->
            val photo = listView.adapter?.getItem(position) as? RemotePhoto ?: return@setOnItemClickListener
            showFullScreen(photo)
        }

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadPhotos,
            onFirstLoading = {
                rows.clear()
                listView.adapter = null
                emptyView.visibility = View.GONE
                footer.hide()
                toolbarSubtitle.setText(R.string.count_loading)
            },
            onFirstSuccess = { page ->
                rows.clear()
                rows.addAll(page.items)
                if (rows.isEmpty()) {
                    listView.adapter = null
                    emptyTitle.setText(R.string.empty_photos)
                    emptySubtitle.setText(
                        if (dateFilter.isFiltered()) {
                            R.string.remote_empty_filtered_photos_sub
                        } else {
                            R.string.receiver_remote_empty_photos_sub
                        }
                    )
                    emptyView.visibility = View.VISIBLE
                    footer.hide()
                } else {
                    emptyView.visibility = View.GONE
                    listView.adapter = PhotoAdapter(this, rows)
                    if (page.hasMore) footer.showReady() else footer.hide()
                }
                updateCount()
            },
            onFirstError = { message ->
                listView.adapter = null
                toolbarSubtitle.setText(R.string.receiver_empty_error_title)
                emptyTitle.setText(R.string.receiver_empty_error_title)
                emptySubtitle.text = message
                emptyView.visibility = View.VISIBLE
                footer.hide()
            },
            onMoreLoading = { footer.showLoading() },
            onMoreSuccess = { page ->
                rows.addAll(page.items)
                (listView.adapter as? PhotoAdapter)?.notifyDataSetChanged()
                updateCount()
                if (page.hasMore) footer.showReady() else footer.hide()
            },
            onMoreError = { message -> footer.showError(message) }
        )
        dateFilter.onChanged = { pager.reload(dateFilter.currentRange()) }
        dateFilter.restore(savedInstanceState)
        pager.reload(dateFilter.currentRange())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dateFilter.save(outState)
    }

    override fun onDestroy() {
        imageExecutor.shutdownNow()
        bitmapCache.evictAll()
        super.onDestroy()
    }

    private fun updateCount() {
        toolbarSubtitle.text = resources.getQuantityString(
            R.plurals.receiver_photos_qty,
            rows.size,
            rows.size
        )
    }

    private fun loadBitmapAsync(photo: RemotePhoto, target: ImageView) {
        val cached = bitmapCache.get(photo.id)
        if (cached != null) {
            target.setImageBitmap(cached)
            return
        }
        target.setImageDrawable(null)
        target.tag = photo.id
        val url = photo.signedUrl ?: return
        imageExecutor.execute {
            val bitmap = fetchBitmap(url) ?: return@execute
            bitmapCache.put(photo.id, bitmap)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (target.tag == photo.id) {
                    target.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun fetchBitmap(rawUrl: String): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(rawUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 8_000
            connection.readTimeout = 15_000
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun showFullScreen(photo: RemotePhoto) {
        val cached = bitmapCache.get(photo.id)
        val url = photo.signedUrl
        if (cached == null && url == null) {
            Toast.makeText(this, R.string.photo_load_error, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val imageView = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { dialog.dismiss() }
        }
        dialog.setContentView(imageView)
        dialog.show()
        if (cached != null) {
            imageView.setImageBitmap(cached)
        } else if (url != null) {
            imageExecutor.execute {
                val bitmap = fetchBitmap(url)
                if (bitmap != null) bitmapCache.put(photo.id, bitmap)
                runOnUiThread {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                    if (bitmap != null) {
                        imageView.setImageBitmap(bitmap)
                    } else {
                        Toast.makeText(this, R.string.photo_load_error, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    private inner class PhotoAdapter(
        private val context: Context,
        private val items: List<RemotePhoto>
    ) : BaseAdapter() {

        private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.getDefault())

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): RemotePhoto = items[position]

        override fun getItemId(position: Int): Long = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_photo, parent, false)
            val photo = items[position]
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
            loadBitmapAsync(photo, view.findViewById(R.id.photoThumb))
            return view
        }
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemotePhotosActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
