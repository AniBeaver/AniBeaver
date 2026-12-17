package org.anibeaver.anibeaver.core.datastructures

data class Reference(
    val note: String,
    val alId: String,
    val name: String = "",
    val isPriority: Boolean = false,
    val progress: Int? = null,
    val total: Int? = null,
    val status: Status? = null,
    internal val editorKey: String = java.util.UUID.randomUUID().toString(),
    internal val persistedId: Long = 0,
    // A replacement or unlink invalidates cached metadata, even if the same ID is linked again.
    internal val linkRevision: Int = 0,
)