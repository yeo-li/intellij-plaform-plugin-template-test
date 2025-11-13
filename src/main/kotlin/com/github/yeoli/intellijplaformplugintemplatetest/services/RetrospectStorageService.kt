package com.github.yeoli.intellijplaformplugintemplatetest.services

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.project.Project
import com.intellij.util.messages.Topic
import java.util.UUID

@Service(Service.Level.PROJECT)
@State(
    name = "YeoliRetrospectStorage",
    storages = [Storage("yeoli_retrospect.xml")]
)
class RetrospectStorageService(private val project: Project) : PersistentStateComponent<RetrospectStorageService.State> {

    data class State(
        var records: MutableList<RetrospectRecord> = mutableListOf(),
        var sharedNotes: String = ""
    )

    private var myState = State()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        state.records.forEach { ensureRecordId(it) }
        myState = state
    }

    fun addRecord(record: RetrospectRecord) {
        myState.records.add(record.copy(id = record.id.ifBlank { UUID.randomUUID().toString() }))
        notifyChange()
    }

    fun removeRecordAt(index: Int) {
        if (index in myState.records.indices) {
            myState.records.removeAt(index)
            notifyChange()
        }
    }

    fun removeRecordsByIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        val removed = myState.records.removeIf { it.id in ids }
        if (removed) {
            notifyChange()
        }
    }

    fun replaceRecord(index: Int, updated: RetrospectRecord) {
        if (index in myState.records.indices) {
            val currentId = myState.records[index].id
            val replacement = updated.copy(id = updated.id.ifBlank { currentId })
            myState.records[index] = replacement
            notifyChange()
        }
    }

    fun getRecords(): List<RetrospectRecord> = myState.records

    fun getSharedNotes(): String = myState.sharedNotes

    fun updateSharedNotes(notes: String) {
        myState.sharedNotes = notes
        notifyChange()
    }

    companion object {
        val TOPIC: Topic<RetrospectListener> = Topic.create(
            "YeoliRetrospectTopic",
            RetrospectListener::class.java
        )

        fun getInstance(project: Project): RetrospectStorageService =
            project.getService(RetrospectStorageService::class.java)
    }

    private fun notifyChange() {
        project.messageBus.syncPublisher(TOPIC).onRecordsChanged(myState.records)
    }

    private fun ensureRecordId(record: RetrospectRecord) {
        if (record.id.isBlank()) {
            record.id = UUID.randomUUID().toString()
        }
    }

    init {
        myState.records.forEach { ensureRecordId(it) }
    }

    fun interface RetrospectListener {
        fun onRecordsChanged(records: List<RetrospectRecord>)
    }
}
