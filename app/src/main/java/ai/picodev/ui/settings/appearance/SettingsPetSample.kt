package ai.picodev.ui.settings.appearance

import ai.picodev.i18n.L
import ai.picodev.ui.components.PetPreview
import ai.picodev.ui.components.PetPreviewController
import ai.picodev.ui.components.rememberPetPreviewController
import ai.picodev.ui.components.pet.PetKind
import ai.picodev.ui.components.pet.PetLook
import ai.picodev.ui.components.pet.pack.PackLook
import ai.picodev.ui.components.pet.pack.PetPacks
import ai.picodev.ui.settings.LocalSettingsReady
import ai.picodev.ui.settings.homeValue
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Warm the existing pack cache off the UI thread. Never display a fallback pet as the selected pack. */
@Composable
internal fun SettingsPetSample(
    kind: PetKind, look: PetLook, modifier: Modifier = Modifier, zoom: Float,
    interactive: Boolean = true, haptics: Boolean = true,
    packId: String?, packLook: PackLook, workAnim: Int, live: Boolean,
    settings: ai.picodev.ui.components.pet.PetSettings? = null,
    attempt: Int = 0, onReady: (suspend (PetPreviewController) -> Unit)? = null
) {
    var placed by remember { mutableStateOf(false) }
    Box(modifier.onGloballyPositioned { placed = !it.boundsInWindow().isEmpty }) {
        if (kind == PetKind.PACK) {
            val version = PetPacks.version.homeValue()
            val ready = LocalSettingsReady.current
            var loaded by remember(packId, version) { mutableStateOf<Boolean?>(null) }
            if (placed && ready && loaded == null) LaunchedEffect(packId, version) {
                loaded = withContext(Dispatchers.IO) { packId != null && PetPacks.load(packId) != null }
            }
            if (loaded != true) {
                Text(if (loaded == false) L.pets.packs.missing else L.common.loading)
                return@Box
            }
        }
        key(attempt) {
            val controller = rememberPetPreviewController()
            PetPreview(kind, look, Modifier, zoom, controller, previewSettings = settings?.copy(haptics = false), interactive = interactive, haptics = haptics,
                packId = packId, packLook = packLook, workAnim = workAnim, live = live && placed && LocalSettingsReady.current)
            if (onReady != null && placed && LocalSettingsReady.current) LaunchedEffect(controller) { onReady(controller) }
        }
    }
}
