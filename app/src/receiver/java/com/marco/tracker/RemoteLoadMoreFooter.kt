package com.marco.tracker

import android.view.View
import android.widget.Button
import android.widget.TextView

class RemoteLoadMoreFooter(
    root: View,
    private val onLoadMore: () -> Unit
) {
    private val footer: View = root
    private val button: Button = root.findViewById(R.id.loadMoreButton)
    private val error: TextView = root.findViewById(R.id.loadMoreError)

    init {
        button.setOnClickListener { onLoadMore() }
    }

    fun hide() {
        footer.visibility = View.GONE
        error.visibility = View.GONE
    }

    fun showReady() {
        footer.visibility = View.VISIBLE
        button.isEnabled = true
        button.text = button.context.getString(R.string.remote_load_more)
        error.visibility = View.GONE
    }

    fun showLoading() {
        footer.visibility = View.VISIBLE
        button.isEnabled = false
        button.text = button.context.getString(R.string.remote_loading_more)
        error.visibility = View.GONE
    }

    fun showError(message: String) {
        footer.visibility = View.VISIBLE
        button.isEnabled = true
        button.text = button.context.getString(R.string.remote_load_more_retry)
        error.text = button.context.getString(R.string.remote_load_more_failed, message)
        error.visibility = View.VISIBLE
    }
}
