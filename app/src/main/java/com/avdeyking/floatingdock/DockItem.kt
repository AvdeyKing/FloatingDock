package com.avdeyking.floatingdock

/**
 * One slot in the dock. A slot is either a single app or a folder that opens a
 * little grid of apps.
 */
sealed class DockItem {

    abstract val id: String

    data class App(val entry: AppEntry) : DockItem() {
        override val id: String get() = "app:" + entry.pkg
    }

    data class Folder(
        val folderId: String,
        val name: String,
        val apps: List<AppEntry>
    ) : DockItem() {
        override val id: String get() = "folder:" + folderId
    }

    /** A shortcut back to the launcher, optionally appended to the dock. */
    object Home : DockItem() {
        override val id: String = "home"
    }
}
