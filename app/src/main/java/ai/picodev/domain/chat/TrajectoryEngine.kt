package ai.picodev.domain.chat

import ai.picodev.data.files.AttachedFiles
import ai.picodev.data.files.FileKinds
import ai.picodev.data.media.InlineMediaStore
import ai.picodev.data.remote.services.AgyModelService
import ai.picodev.domain.model.ChatAttachment

/** Bind trajectory processing to the current bridge and the app's live model registry. */
class TrajectoryEngine(toolPreviews: Boolean = false) : TrajectoryProcessor(toolPreviews, InlineMediaStore) {
    override fun resolveCloudModel(name: String) = AgyModelService.modelEnumForCloudName(name)
    override fun formatSize(bytes: Long) = FileKinds.formatSize(bytes)
    override fun attachedFiles(text: String, idPrefix: String) = extractAttachedFiles(text, idPrefix)
}

internal fun extractAttachedFiles(text: String, idPrefix: String): List<ChatAttachment> =
    AttachedFiles.extract(text, idPrefix).second
