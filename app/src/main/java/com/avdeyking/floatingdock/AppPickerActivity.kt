package com.avdeyking.floatingdock

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

class AppPickerActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var listView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private lateinit var tabAll: TextView
    private lateinit var tabSelected: TextView
    private lateinit var tabFolders: TextView
    private lateinit var btnNewFolder: TextView
    private lateinit var search: EditText

    private var allApps: List<AppEntry> = emptyList()
    private val selected = ArrayList<String>()
    private val folders = ArrayList<FolderDef>()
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
        folders.addAll(prefs.folders)

        listView = findViewById(R.id.appList)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        tabAll = findViewById(R.id.tabAll)
        tabSelected = findViewById(R.id.tabSelected)
        tabFolders = findViewById(R.id.tabFolders)
        btnNewFolder = findViewById(R.id.btnNewFolder)
        search = findViewById(R.id.search)

        adapter = AppAdapter()
        listView.adapter = adapter

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.btnDone).setOnClickListener { finish() }

        tabAll.setOnClickListener { switchMode(MODE_ALL) }
        tabSelected.setOnClickListener { switchMode(MODE_SELECTED) }
        tabFolders.setOnClickListener { switchMode(MODE_FOLDERS) }
        btnNewFolder.setOnClickListener { editFolder(null) }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                refresh()
            }
        })

        switchMode(intent.getIntExtra(EXTRA_MODE, MODE_ALL))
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
                loading = false
                progress.visibility = View.GONE
                refresh()
            }
        }
    }

    private fun switchMode(newMode: Int) {
        mode = newMode
        listView.setSelection(0)
        btnNewFolder.visibility = if (mode == MODE_FOLDERS) View.VISIBLE else View.GONE
        search.visibility = if (mode == MODE_FOLDERS) View.GONE else View.VISIBLE
        refresh()
    }

    private fun refresh() {
        val needle = query.trim()
        val source = when (mode) {
            MODE_ALL -> allApps
            MODE_SELECTED -> {
                val byPackage = allApps.associateBy { it.pkg }
                selected.mapNotNull { byPackage[it] }
            }
            else -> emptyList()
        }
        visible = if (needle.isEmpty()) {
            source
        } else {
            source.filter { it.label.contains(needle, ignoreCase = true) }
        }

        styleTab(tabAll, mode == MODE_ALL)
        styleTab(tabSelected, mode == MODE_SELECTED)
        styleTab(tabFolders, mode == MODE_FOLDERS)
        tabSelected.text = getString(R.string.tab_selected, selected.size)

        adapter?.notifyDataSetChanged()

        val noContent = if (mode == MODE_FOLDERS) folders.isEmpty() else visible.isEmpty()
        if (!loading && noContent) {
            empty.visibility = View.VISIBLE
            empty.text = when (mode) {
                MODE_ALL -> getString(R.string.picker_empty_all)
                MODE_SELECTED -> getString(R.string.picker_empty_selected)
                else -> getString(R.string.folders_empty)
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

    private fun moveFolder(position: Int, delta: Int) {
        val to = position + delta
        if (to !in folders.indices) return
        val moved = folders.removeAt(position)
        folders.add(to, moved)
        persistFolders()
    }

    private fun removeFolder(id: String) {
        folders.removeAll { it.id == id }
        persistFolders()
    }

    private fun persistFolders() {
        prefs.setFolders(folders)
        refresh()
    }

    private fun newFolderId(): String = "f" + System.currentTimeMillis().toString(36)

    private fun editFolder(folder: FolderDef?) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }

        val name = EditText(this).apply {
            hint = getString(R.string.folder_name_hint)
            setText(folder?.name.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = true
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_tertiary))
        }
        container.addView(
            name,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val boxes = LinkedHashMap<String, CheckBox>()
        allApps.forEach { entry ->
            val box = CheckBox(this).apply {
                text = entry.label
                textSize = 15f
                setTextColor(getColor(R.color.text_primary))
                buttonTintList = ColorStateList.valueOf(getColor(R.color.accent))
                isChecked = folder?.apps?.contains(entry.pkg) == true
                setPadding(0, dp(4), 0, dp(4))
            }
            boxes[entry.pkg] = box
            list.addView(
                box,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        scroll.addView(list)
        container.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300))
        )

        val builder = AlertDialog.Builder(this)
            .setTitle(if (folder == null) R.string.new_folder else R.string.edit_folder)
            .setView(container)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
        if (folder != null) builder.setNeutralButton(R.string.delete, null)
        val dialog = builder.create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val folderName = name.text.toString().trim()
                if (folderName.isEmpty()) {
                    toast(getString(R.string.folder_needs_name))
                    return@setOnClickListener
                }
                val chosen = boxes.filterValues { it.isChecked }.keys.toList()
                if (chosen.isEmpty()) {
                    toast(getString(R.string.folder_needs_apps))
                    return@setOnClickListener
                }
                if (folder == null) {
                    folders.add(FolderDef(newFolderId(), folderName, chosen))
                } else {
                    val index = folders.indexOfFirst { it.id == folder.id }
                    if (index >= 0) {
                        folders[index] = folder.copy(name = folderName, apps = chosen)
                    }
                }
                persistFolders()
                dialog.dismiss()
            }

            if (folder != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    folders.removeAll { it.id == folder.id }
                    persistFolders()
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun bindIcon(icon: ImageView, entry: AppEntry) {
        icon.tag = entry.pkg
        icon.setImageDrawable(null)
        icon.roundIcon(13f)
        IconLoader.load(this, entry.pkg) { bitmap ->
            if (bitmap != null && icon.tag == entry.pkg) icon.setImageBitmap(bitmap)
        }
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount(): Int =
            if (mode == MODE_FOLDERS) folders.size else visible.size

        override fun getItem(position: Int): Any =
            if (mode == MODE_FOLDERS) folders[position] else visible[position]

        override fun getItemId(position: Int): Long =
            if (mode == MODE_FOLDERS) {
                folders[position].id.hashCode().toLong()
            } else {
                visible[position].pkg.hashCode().toLong()
            }

        override fun getItemViewType(position: Int): Int = mode

        override fun getViewTypeCount(): Int = 3

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            return when (mode) {
                MODE_ALL -> bindAll(position, convertView, parent)
                MODE_SELECTED -> bindSelected(position, convertView, parent)
                else -> bindFolder(position, convertView, parent)
            }
        }

        private fun bindAll(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = visible[position]
            val view = convertView ?: layoutInflater.inflate(R.layout.item_app_all, parent, false)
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
            return view
        }

        private fun bindSelected(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = visible[position]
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
            return view
        }

        private fun bindFolder(position: Int, convertView: View?, parent: ViewGroup): View {
            val folder = folders[position]
            val view = convertView ?: layoutInflater.inflate(R.layout.item_folder, parent, false)
            view.findViewById<TextView>(R.id.name).text = folder.name
            val count = folder.apps.size
            view.findViewById<TextView>(R.id.subtitle).text =
                resources.getQuantityString(R.plurals.folder_apps_count, count, count)

            val up = view.findViewById<ImageButton>(R.id.btnUp)
            val down = view.findViewById<ImageButton>(R.id.btnDown)
            val remove = view.findViewById<ImageButton>(R.id.btnRemove)

            up.isEnabled = position > 0
            up.alpha = if (up.isEnabled) 1f else 0.3f
            down.isEnabled = position < folders.lastIndex
            down.alpha = if (down.isEnabled) 1f else 0.3f
            remove.alpha = 0.85f

            up.setOnClickListener { moveFolder(position, -1) }
            down.setOnClickListener { moveFolder(position, 1) }
            remove.contentDescription = getString(R.string.delete)
            remove.setOnClickListener { removeFolder(folder.id) }
            view.setOnClickListener { editFolder(folder) }
            view.contentDescription = folder.name
            return view
        }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_MODE = "mode"

        const val MODE_ALL = 0
        const val MODE_SELECTED = 1
        const val MODE_FOLDERS = 2
    }
}
