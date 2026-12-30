package com.marco.tracker

import android.app.Activity
import android.content.Context

class RemoteListPager<T>(
    private val activity: Activity,
    private val deviceId: String,
    private val load: (Context, String, RemoteQuery) -> RemoteResult<RemotePage<T>>,
    private val onFirstLoading: () -> Unit,
    private val onFirstSuccess: (RemotePage<T>) -> Unit,
    private val onFirstError: (String) -> Unit,
    private val onMoreLoading: () -> Unit,
    private val onMoreSuccess: (RemotePage<T>) -> Unit,
    private val onMoreError: (String) -> Unit
) {
    private var generation = 0
    private var loadingFirst = false
    private var loadingMore = false
    private var hasMore = false
    private var cursor: RemoteCursor? = null
    private var range: Pair<Long, Long>? = null

    fun reload(range: Pair<Long, Long>?) {
        this.range = range
        generation++
        val gen = generation
        loadingFirst = true
        loadingMore = false
        hasMore = false
        cursor = null
        onFirstLoading()
        start(gen, buildQuery(), first = true)
    }

    fun loadMore() {
        if (loadingFirst || loadingMore || !hasMore) return
        val next = cursor ?: return
        loadingMore = true
        onMoreLoading()
        start(generation, buildQuery(cursor = next), first = false)
    }

    private fun buildQuery(cursor: RemoteCursor? = null): RemoteQuery = RemoteQuery(
        from = range?.first,
        to = range?.second,
        cursor = cursor,
        limit = RemoteQuery.DEFAULT_PAGE_SIZE
    )

    private fun start(gen: Int, query: RemoteQuery, first: Boolean) {
        val appContext = activity.applicationContext
        Thread {
            val result = load(appContext, deviceId, query)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || gen != generation) return@runOnUiThread
                if (first) {
                    loadingFirst = false
                } else {
                    loadingMore = false
                }
                when (result) {
                    is RemoteResult.Success -> {
                        val page = result.value
                        hasMore = page.hasMore
                        cursor = page.nextCursor
                        if (first) onFirstSuccess(page) else onMoreSuccess(page)
                    }
                    is RemoteResult.Error -> {
                        if (first) onFirstError(result.message) else onMoreError(result.message)
                    }
                }
            }
        }.start()
    }
}
