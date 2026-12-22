package com.example.tail.data.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Every item on the phone, newest change available as a flow, persisted
 * whole on every change. There is no separate queue: an item's [DevItemStatus]
 * is the queue.
 *
 * Pure — the persistence is a function, so the store is unit-tested on the
 * JVM with a list.
 */
class DevItemStore(
    initial: List<DevItem>,
    private val persist: (List<DevItem>) -> Unit
) {
    private val _items = MutableStateFlow(initial)
    val items: StateFlow<List<DevItem>> = _items.asStateFlow()

    /** One project's items, most recently changed first. */
    fun forProject(project: String): List<DevItem> =
        _items.value.filter { it.project == project }.sortedByDescending { it.updatedAt }

    operator fun get(id: String): DevItem? = _items.value.firstOrNull { it.id == id }

    /** Add the item, or replace the one with its id. */
    @Synchronized
    fun put(item: DevItem): DevItem {
        val current = _items.value
        _items.value = if (current.any { it.id == item.id }) {
            current.map { if (it.id == item.id) item else it }
        } else {
            current + item
        }
        persist(_items.value)
        return item
    }

    /**
     * Change one item under the same lock every other change takes.
     * [change] sees the item as it is now — which may differ from the copy
     * the caller read earlier — and may return it unchanged.
     */
    @Synchronized
    fun update(id: String, change: (DevItem) -> DevItem): DevItem? {
        val current = this[id] ?: return null
        val next = change(current)
        if (next !== current) put(next)
        return next
    }

    /** Change every item at once; [change] may return an item unchanged. */
    @Synchronized
    fun updateAll(change: (DevItem) -> DevItem) {
        val current = _items.value
        val next = current.map(change)
        if (next.indices.any { next[it] !== current[it] }) {
            _items.value = next
            persist(next)
        }
    }

    @Synchronized
    fun remove(id: String) {
        if (_items.value.none { it.id == id }) return
        _items.value = _items.value.filterNot { it.id == id }
        persist(_items.value)
    }

    @Synchronized
    fun retain(keep: (DevItem) -> Boolean) {
        val next = _items.value.filter(keep)
        if (next.size != _items.value.size) {
            _items.value = next
            persist(next)
        }
    }
}
