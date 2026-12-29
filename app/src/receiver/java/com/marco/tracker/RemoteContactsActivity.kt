package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView

class RemoteContactsActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var searchField: EditText

    private var loading = false
    private var allContacts: List<ContactRow> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote_contacts)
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
        searchField = findViewById(R.id.contactSearch)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_contacts)
        toolbarSubtitle.text = displayName
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString().orEmpty())
            }
        })
        load(deviceId)
    }

    private fun load(deviceId: String) {
        if (loading) return
        loading = true
        toolbarSubtitle.setText(R.string.count_loading)
        val appContext = applicationContext
        Thread {
            val result = RemoteApi.loadContacts(appContext, deviceId)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading = false
                when (result) {
                    is RemoteResult.Success -> {
                        allContacts = result.value
                        if (allContacts.isEmpty()) {
                            toolbarSubtitle.text = resources.getQuantityString(
                                R.plurals.receiver_contacts_qty,
                                0,
                                0
                            )
                            listView.adapter = null
                            emptyTitle.setText(R.string.empty_contacts)
                            emptySubtitle.setText(R.string.receiver_remote_empty_contacts_sub)
                            emptyView.visibility = View.VISIBLE
                        } else {
                            applyFilter(searchField.text?.toString().orEmpty())
                        }
                    }
                    is RemoteResult.Error -> {
                        toolbarSubtitle.setText(R.string.receiver_empty_error_title)
                        listView.adapter = null
                        emptyTitle.setText(R.string.receiver_empty_error_title)
                        emptySubtitle.text = result.message
                        emptyView.visibility = View.VISIBLE
                    }
                }
            }
        }.start()
    }

    private fun applyFilter(rawQuery: String) {
        val query = rawQuery.trim().lowercase()
        val filtered = if (query.isEmpty()) {
            allContacts
        } else {
            allContacts.filter {
                it.displayName.lowercase().contains(query) || it.phone.lowercase().contains(query)
            }
        }
        if (query.isEmpty()) {
            toolbarSubtitle.text = resources.getQuantityString(
                R.plurals.receiver_contacts_qty,
                allContacts.size,
                allContacts.size
            )
        } else {
            toolbarSubtitle.text = getString(
                R.string.contacts_filtered_count,
                filtered.size,
                allContacts.size
            )
        }
        if (filtered.isEmpty()) {
            listView.adapter = null
            emptyTitle.setText(R.string.empty_filtered_title)
            emptySubtitle.text = ""
            emptyView.visibility = View.VISIBLE
        } else {
            emptyView.visibility = View.GONE
            listView.adapter = ContactAdapter(filtered)
        }
    }

    private inner class ContactAdapter(
        private val items: List<ContactRow>
    ) : BaseAdapter() {

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): ContactRow = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@RemoteContactsActivity)
                    .inflate(R.layout.item_contact, parent, false)
            val contact = items[position]
            view.findViewById<TextView>(R.id.contactName).text = contact.displayName
            view.findViewById<TextView>(R.id.contactPhone).text = contact.phone
            return view
        }
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteContactsActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
