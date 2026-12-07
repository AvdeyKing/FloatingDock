package com.avdeyking.floatingdock

import android.app.Activity
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.Executors

class AppPickerActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var listView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private lateinit var tabAll: TextView
    private lateinit var tabSelected: TextView
    private lateinit var search: EditText

    private var allApps: List<AppEntry> = emptyList()
    private val selected = ArrayList<String>()
    private var visible: List<AppEntry> = emptyList()
    private var mode = MODE_ALL
    private var query = ""
    private var loading = true
    private var adapter: AppAdapter? = null

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "app-list-loader").apply { isDaemon = true }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_picker)

        prefs = Prefs(this)
        selected.addAll(prefs.apps)

        listView = findViewById(R.id.appList)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        tabAll = findViewById(R.id.tabAll)
        tabSelected = findViewById(R.id.tabSelected)
        search = findViewById(R.id.search)

        adapter = AppAdapter()
        listView.adapter = adapter

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.btnDone).setOnClickListener { finish() }

        tabAll.setOnClickListener { switchMode(MODE_ALL) }
        tabSelected.setOnClickListener { switchMode(MODE_SELECTED) }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                refresh()
            }
        })

        switchMode(MODE_ALL)
        loadApps()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        IconLoader.trim()
        super.onDestroy()
    }

    private fun loadApps() {
        progress.visibility = View.VISIBLE
        empty.visibility = View.GONE

        executor.execute {
            val loaded = AppRepository.loadLaunchable(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                val available = loaded.mapTo(HashSet()) { it.pkg }
                selected.removeAll { it !in available }
                prefs.setApps(selected)
                loading = false
                progress.visibility = View.GONE
                refresh()
            }
        }
    }

    private fun switchMode(newMode: Int) {
        mode = newMode
        listView.setSelection(0)
        refresh()
    }

    private fun refresh() {
        val needle = query.trim()
        val source = if (mode == MODE_ALL) {
            allApps
        } else {
            val byPackage = allApps.associateBy { it.pkg }
            selected.mapNotNull { byPackage[it] }
        }
        visible = if (needle.isEmpty()) {
            source
        } else {
            source.filter { it.label.contains(needle, ignoreCase = true) }
        }

        styleTab(tabAll, mode == MODE_ALL)
        styleTab(tabSelected, mode == MODE_SELECTED)
        tabSelected.text = getString(R.string.tab_selected, selected.size)

        adapter?.notifyDataSetChanged()

        if (!loading && visible.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.text = if (mode == MODE_ALL) {
                getString(R.string.picker_empty_all)
            } else {
                getString(R.string.picker_empty_selected)
            }
        } else {
            empty.visibility = View.GONE
        }
    }

    private fun styleTab(view: TextView, selectedTab: Boolean) {
        view.setBackgroundResource(
            if (selectedTab) R.drawable.bg_segment_selected else 0
        )
        view.setTextColor(
            getColor(if (selectedTab) R.color.accent else R.color.text_secondary)
        )
    }

    private fun toggle(entry: AppEntry) {
        if (!selected.remove(entry.pkg)) selected.add(entry.pkg)
        persistAndRefresh()
    }

    private fun removeSelected(packageName: String) {
        selected.remove(packageName)
        persistAndRefresh()
    }

    private fun moveSelected(packageName: String, delta: Int) {
        val from = selected.indexOf(packageName)
        val to = from + delta
        if (from < 0 || to !in selected.indices) return
        val moved = selected[from]
        selected[from] = selected[to]
        selected[to] = moved
        persistAndRefresh()
    }

    private fun persistAndRefresh() {
        prefs.setApps(selected)
        refresh()
    }

    private fun bindIcon(icon: ImageView, entry: AppEntry) {
        icon.tag = entry.pkg
        icon.setImageDrawable(null)
        icon.roundIcon(13f)
        IconLoader.load(this, entry.pkg) { bitmap ->
            if (bitmap != null && icon.tag == entry.pkg) icon.setImageBitmap(bitmap)
        }
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount(): Int = visible.size

        override fun getItem(position: Int): Any = visible[position]

        override fun getItemId(position: Int): Long = visible[position].pkg.hashCode().toLong()

        override fun getItemViewType(position: Int): Int = mode

        override fun getViewTypeCount(): Int = 2

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = visible[position]
            return if (mode == MODE_ALL) {
                val view = convertView
                    ?: layoutInflater.inflate(R.layout.item_app_all, parent, false)
                val icon = view.findViewById<ImageView>(R.id.icon)
                bindIcon(icon, entry)
                view.findViewById<TextView>(R.id.label).text = entry.label

                val chosen = entry.pkg in selected
                view.findViewById<ImageView>(R.id.check).visibility =
                    if (chosen) View.VISIBLE else View.INVISIBLE
                view.contentDescription = getString(
                    if (chosen) R.string.remove_app else R.string.add_app,
                    entry.label
                )
                view.setOnClickListener { toggle(entry) }
                view
            } else {
                val view = convertView
                    ?: layoutInflater.inflate(R.layout.item_app_selected, parent, false)
                val icon = view.findViewById<ImageView>(R.id.icon)
                bindIcon(icon, entry)
                view.findViewById<TextView>(R.id.label).text = entry.label

                val index = selected.indexOf(entry.pkg)
                val up = view.findViewById<ImageButton>(R.id.btnUp)
                val down = view.findViewById<ImageButton>(R.id.btnDown)
                val remove = view.findViewById<ImageButton>(R.id.btnRemove)

                up.isEnabled = index > 0
                up.alpha = if (up.isEnabled) 1f else 0.3f
                down.isEnabled = index in 0 until selected.lastIndex
                down.alpha = if (down.isEnabled) 1f else 0.3f
                remove.alpha = 0.85f

                up.setOnClickListener { moveSelected(entry.pkg, -1) }
                down.setOnClickListener { moveSelected(entry.pkg, 1) }
                remove.contentDescription = getString(R.string.remove_app, entry.label)
                remove.setOnClickListener { removeSelected(entry.pkg) }
                view
            }
        }
    }

    companion object {
        private const val MODE_ALL = 0
        private const val MODE_SELECTED = 1
    }
}
