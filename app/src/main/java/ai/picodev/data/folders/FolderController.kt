package ai.picodev.data.folders

import ai.picodev.data.agent.agy.AgyProvider
import ai.picodev.data.preferences.AuthPreferences
import ai.picodev.data.remote.AgyAccounts
import ai.picodev.domain.model.*
import ai.picodev.i18n.L
import ai.picodev.ui.chat.ChatViewModel
import ai.picodev.ui.components.AppToastHelper
import ai.picodev.ui.components.ChatToastType
import android.app.Application
import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class FolderBook(
    val owners: FolderOwners? = null,
    val index: ChatFolderIndex = ChatFolderIndex.Empty,
    val failed: Boolean = false
)

/** All windows observe the same SQLite revisions. Only identity changes and edits reload the index. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class FolderController(private val vm: ChatViewModel, private val scope: CoroutineScope) {
    val db = FolderDatabase.get(vm.getApplication<Application>())
    private val auth = vm.authPreferences
    val grouping = auth.chatGrouping.stateIn(scope, SharingStarted.WhileSubscribed(5000), ChatGrouping.DATE)
    private val retry = MutableStateFlow(0)
    fun retry() { retry.value++ }

    private suspend fun capture(): FolderOwners {
        val target = captureAccessTarget(auth)
        val keys = AgentKind.entries.associateWith { agent ->
            val account = when (agent) {
                AgentKind.AGY -> vm.agyAuthInfo.value.email.ifBlank { AgyAccounts.state.value?.current?.email.orEmpty() }
                AgentKind.CLAUDE -> vm.claudeAccount.status.value?.auth?.email.orEmpty()
                AgentKind.CODEX -> vm.codexBackend.account.value?.email.orEmpty()
                else -> ""
            }
            if (agent == AgentKind.LOCAL) sha256("local-device")
            else target.ownerKey(account.trim().lowercase())
        }
        return FolderOwners(keys)
    }

    private data class AccessTarget(private val environment: String) {
        fun ownerKey(profile: String): String = sha256("$environment\u0000$profile")
    }

    private suspend fun captureAccessTarget(auth: AuthPreferences): AccessTarget {
        check(!AgyAccounts.busy.value && !AgyProvider.state.value.busy) { L.folders.failed }
        val hub = AuthPreferences.currentHubUrl.trimEnd('/')
        val bridge = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
        val place = ai.picodev.data.context.GlobalContext.runPlace
        val (environment, _) = when (place) {
            ai.picodev.data.context.GlobalContext.RunPlace.PICODEV -> "termux/$hub" to "Termux"
            ai.picodev.data.context.GlobalContext.RunPlace.CHROOT -> {
                val root = checkNotNull(ai.picodev.data.local.chroot.ChrootManager.activeInstallNow()) { L.folders.failed }
                "chroot/${root.path}/${root.user}/$hub" to "${root.name} · ${root.user}"
            }
            ai.picodev.data.context.GlobalContext.RunPlace.PC -> {
                val pc = checkNotNull(AuthPreferences.pcOverride) { L.folders.failed }
                "pc/${pc.pcId}/${pc.user}" to pc.pcName.ifBlank { pc.host }
            }
            ai.picodev.data.context.GlobalContext.RunPlace.SERVER -> {
                val host = auth.termuxSshHost.first()
                val user = auth.termuxSshUser.first()
                val port = auth.termuxSshPort.first()
                val display = if (AuthPreferences.currentRemoteTunnel) "$user@$host" else AuthPreferences.hostOf(hub)
                "server/$user@$host:$port/$bridge/$hub" to display
            }
        }
        return AccessTarget(environment)
    }

    private fun sha256(text: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private val owners = merge(
        vm.systemConnectionState, vm.agyAuthInfo.map { it.email }.distinctUntilChanged(),
        AgyAccounts.state, AgyAccounts.busy, AgyProvider.state, retry,
        vm.claudeAccount.status.map { it?.auth?.email }.distinctUntilChanged(),
        vm.codexBackend.account.map { it?.email }.distinctUntilChanged(),
        auth.termuxSshHost.distinctUntilChanged(), auth.termuxSshUser.distinctUntilChanged(),
        auth.termuxSshPort.distinctUntilChanged()
    ).conflate().mapLatest {
        try { capture() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }.distinctUntilChanged()

    val book = combine(owners, db.revision, retry) { owner, _, _ -> owner }
        .mapLatest { owner ->
            if (owner == null) FolderBook(failed = true)
            else try { FolderBook(owner, db.read(owner)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { FolderBook(failed = true) }
        }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Eagerly, FolderBook())

    suspend fun requireCurrent(expected: FolderOwners) {
        check(expected == book.value.owners && expected == withContext(Dispatchers.IO) { capture() }) { L.folders.changed }
    }

    fun group(mode: ChatGrouping) = scope.launch {
        try { auth.saveChatGrouping(mode) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { AppToastHelper.showToast(L.folders.failed, ChatToastType.ERROR) }
    }

    fun adopted(agent: AgentKind, old: String, new: String, nextAgent: AgentKind) {
        scope.launch { beforePublish(agent, old, new, nextAgent) }
    }

    suspend fun beforePublish(agent: AgentKind, old: String, new: String, nextAgent: AgentKind = agent) {
        if (old == new && agent == nextAgent) return
        val current = book.value
        val origin = current.owners ?: return
        if (current.index.folders.isEmpty()) return
        // Do not let a folder issue cancel a successful agent operation. The connection owns the thread.
        try {
            withContext(NonCancellable) { db.adopt(origin.key(agent, old), origin.key(nextAgent, new)) }
        } catch (_: Exception) { AppToastHelper.showToast(L.folders.failed, ChatToastType.ERROR) }
    }
}

internal data class FolderStyle(
    val filter: Boolean = true,
    val icons: Boolean = true,
    val colors: Boolean = true,
    val counts: Boolean = true,
    val running: Boolean = true,
    val labels: Boolean = false,
    val drag: Boolean = true,
    val collapsed: Set<String> = emptySet()
)

internal class FolderPreferences private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("chat-folder-style", Context.MODE_PRIVATE)
    val style = MutableStateFlow(FolderStyle(
        prefs.getBoolean("filter", true), prefs.getBoolean("icons", true), prefs.getBoolean("colors", true),
        prefs.getBoolean("counts", true), prefs.getBoolean("running", true), prefs.getBoolean("labels", false),
        prefs.getBoolean("drag", true), prefs.getStringSet("collapsed", emptySet()).orEmpty().mapTo(mutableSetOf()) { if (it == "general") "\u0000general" else it }
    ))
    fun change(update: (FolderStyle) -> FolderStyle) {
        val s = update(style.value)
        prefs.edit().putBoolean("filter", s.filter).putBoolean("icons", s.icons)
            .putBoolean("colors", s.colors).putBoolean("counts", s.counts)
            .putBoolean("running", s.running).putBoolean("labels", s.labels)
            .putBoolean("drag", s.drag).putStringSet("collapsed", s.collapsed.mapTo(mutableSetOf()) { if (it == "\u0000general") "general" else it }).apply()
        style.value = s
    }

    companion object {
        @Volatile private var instance: FolderPreferences? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: FolderPreferences(context.applicationContext).also { instance = it }
        }
    }
}
