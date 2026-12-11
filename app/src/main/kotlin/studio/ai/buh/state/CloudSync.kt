package studio.ai.buh.state

import android.app.Application
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import studio.ai.buh.BuildConfig
import studio.ai.buh.logic.CloudModel
import studio.ai.buh.logic.DriveNotes
import studio.ai.buh.notify.DeviceLog
import studio.ai.buh.logic.Lookup
import studio.ai.buh.model.LookupEntry
import studio.ai.buh.logic.TaskMerge
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.notify.Push
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import java.io.File
import java.time.LocalTime

/** buh. Cloud status shown in Settings → Sync & Backup. */
data class CloudStatus(
    val configured: Boolean = false,
    val signedIn: Boolean = false,
    val email: String? = null,
    val emailVerified: Boolean = false,
    val signingIn: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncedAt: String? = null,
    val error: String? = null,
    val tasks: Int = 0,
    val notes: Int = 0,
    val events: Int = 0,
)

/**
 * buh. Cloud sync — port of the Firestore flows in the web App.tsx:
 *  - real-time listeners for preferences/{notes,workspace}, notes, tasks and events (schedule blocks);
 *  - tasks: offline-priority 3-way merge backed by a persisted journal (buh_cloud_task_journal_v1);
 *  - notes, events, preferences: cloud wins except items with a pending local save;
 *  - outgoing: fingerprint diffs with the web's debounces (tasks 400ms / 120ms when journaled,
 *    events 400ms, notes + preferences 450ms), flushed immediately when the app goes to the background.
 * Everything runs on the main thread (Firestore delivers callbacks there), like the single-threaded web code.
 */
class CloudSync(
    private val app: Application,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<UiState>,
    /** Called once per sign-in, after the first notes snapshot has been merged into [state]. */
    private val onNotesHydrated: () -> Unit = {},
) {
    private val configured = BuildConfig.FIREBASE_CONFIGURED && FirebaseApp.getApps(app).isNotEmpty()
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance(FirebaseApp.getInstance(), BuildConfig.FIRESTORE_DATABASE_ID) }
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private val journalFile = File(app.filesDir, "buh_cloud_task_journal_v1.json")
    private var journal = loadJournal()

    private var user: FirebaseUser? = null
    private var activeUid: String? = null
    private val online get() = state.value.online
    private val authListener = FirebaseAuth.AuthStateListener { fa -> onAuthChanged(fa.currentUser) }
    private val listeners = mutableListOf<ListenerRegistration>()

    private var hydratedTasks = false
    private var hydratedEvents = false
    private var hydratedNotes = false
    private var hydratedPrefs = false
    private var hydratedNotePrefs = false

    private var taskFp = HashMap<String, String>()
    private var eventFp = HashMap<String, String>()
    private var noteFp = HashMap<String, String>()
    private var prefsFp: String? = null
    private var notePrefsFp: String? = null
    private val cloudTaskBase = HashMap<String, TaskItem>()
    private val editVersion = HashMap<String, Int>()
    private val inFlightTasks = HashSet<String>()
    private val uploadingNotes = HashSet<String>()

    private val pendingTask = HashMap<String, Job>()
    private val pendingTaskSnap = HashMap<String, TaskItem>()
    private val pendingEvent = HashMap<String, Job>()
    private val pendingEventSnap = HashMap<String, CalendarEvent>()
    private val inFlightEvents = HashSet<String>()
    private val pendingNote = HashMap<String, Job>()
    private val pendingNoteSnap = HashMap<String, NoteItem>()
    private var pendingPrefs: Job? = null
    private var pendingPrefsPayload: CloudModel.WorkspacePrefs? = null
    private var pendingNotePrefs: Job? = null

    // Lookup history (users/{uid}/lookupEntries, last 30, ordered by orderMs).
    private var hydratedLookup = false
    private var lookupFp = HashMap<String, String>()
    private val pendingLookup = HashMap<String, Job>()
    private val pendingLookupSnap = HashMap<String, LookupEntry>()
    private val uploadingLookup = HashSet<String>()
    private val deletingTasks = HashSet<String>()

    // ---- lifecycle -----------------------------------------------------------------------------

    fun start() {
        status { it.copy(configured = configured) }
        if (!configured) return
        auth.addAuthStateListener(authListener)
    }

    /** The app is going away: stop listening (pending writes were flushed when it went to the background). */
    fun close() {
        if (!configured) return
        auth.removeAuthStateListener(authListener)
        teardown()
    }

    /** Called on every state change (debounced by the caller): turns listeners on/off and pushes local edits. */
    fun onStateChanged(s: UiState) {
        if (!configured) return
        evaluateSubscription()
        val uid = activeUid ?: return
        if (!online) return
        if (hydratedTasks) diffTasks(uid, s.tasks)
        if (hydratedEvents) diffEvents(uid, s.events)
        if (hydratedNotes) diffNotes(uid, s.notes, s.noteFolders)
        if (hydratedPrefs) diffPrefs(uid, workspaceOf(s))
        if (hydratedNotePrefs) diffNotePrefs(uid, s.noteFolders, s.collapsedFolders)
        if (hydratedLookup) diffLookups(uid, s.lookupEntries)
    }

    private fun onAuthChanged(u: FirebaseUser?) {
        user = u
        status {
            if (u == null) {
                CloudStatus(configured = true)
            } else {
                it.copy(signedIn = true, email = u.email ?: u.displayName ?: "Google Account", emailVerified = u.isEmailVerified, signingIn = false)
            }
        }
        // Reminders scheduled on other devices reach this phone through the buh. server (native FCM).
        if (u != null && u.isEmailVerified) Push.registerSoon(app)
        evaluateSubscription()
    }

    private fun evaluateSubscription() {
        val u = user
        val enabled = state.value.settings.buhCloudSync != false
        val desired = if (u != null && u.isEmailVerified && enabled) u.uid else null
        if (desired == activeUid) return
        teardown()
        if (desired != null) subscribe(desired)
    }

    private fun teardown() {
        listeners.forEach { it.remove() }
        listeners.clear()
        (pendingTask.values + pendingEvent.values + pendingNote.values + pendingLookup.values).forEach { it.cancel() }
        pendingLookup.clear(); pendingLookupSnap.clear(); uploadingLookup.clear()
        hydratedLookup = false; lookupFp = HashMap()
        pendingTask.clear(); pendingTaskSnap.clear()
        pendingEvent.clear(); pendingEventSnap.clear(); inFlightEvents.clear()
        pendingNote.clear(); pendingNoteSnap.clear()
        pendingPrefs?.cancel(); pendingPrefs = null; pendingPrefsPayload = null
        pendingNotePrefs?.cancel(); pendingNotePrefs = null
        hydratedTasks = false; hydratedEvents = false; hydratedNotes = false; hydratedPrefs = false; hydratedNotePrefs = false
        taskFp = HashMap(); eventFp = HashMap(); noteFp = HashMap(); prefsFp = null; notePrefsFp = null
        activeUid = null
    }

    /** Live updates for this user only; errors go to the status line. */
    private fun DocumentReference.listen(uid: String, handle: (DocumentSnapshot?) -> Unit) {
        listeners += addSnapshotListener { snap, err ->
            if (activeUid != uid) return@addSnapshotListener
            if (err != null) return@addSnapshotListener onError(err)
            handle(snap)
        }
    }

    // ---- sign-in -------------------------------------------------------------------------------

    /**
     * Google sign-in via Credential Manager → Firebase Auth (same Google provider as the web app).
     * Returns the signed-in Google account's email, or null if sign-in didn't complete.
     */
    suspend fun signIn(activity: Context): String? {
        if (!configured) return null
        status { it.copy(signingIn = true, error = null) }
        try {
            val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val credential = CredentialManager.create(activity).getCredential(activity, request).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val google = GoogleIdTokenCredential.createFrom(credential.data)
                val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
                return result.user?.email ?: google.id
            } else {
                status { it.copy(error = "Google sign-in returned an unexpected credential. Please try again.") }
            }
        } catch (e: GetCredentialCancellationException) {
            // User closed the account picker: no message.
        } catch (e: CancellationException) {
            throw e // the screen went away mid sign-in
        } catch (e: Exception) {
            status { it.copy(error = "Couldn't sign in with Google. Check your connection and try again.") }
        } finally {
            status { it.copy(signingIn = false) }
        }
        return null
    }

    fun signOut() {
        if (!configured) return
        teardown()
        user = null // so nothing re-subscribes before Firebase reports the sign-out
        Push.unregister(app)
        auth.signOut()
        scope.launch { runCatching { CredentialManager.create(app).clearCredentialState(ClearCredentialStateRequest()) } }
    }

    // ---- listeners (pull) ------------------------------------------------------------------------

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private fun subscribe(uid: String) {
        activeUid = uid
        status { it.copy(syncing = true, error = null) }
        // Debug demo data (web: DEMO_SEED_IDS) must never be uploaded to a real account.
        state.update { s ->
            s.copy(
                tasks = s.tasks.filterNot { it.id in DemoSeed.TASK_IDS },
                events = s.events.filterNot { it.id in DemoSeed.EVENT_IDS },
                notes = s.notes.filterNot { it.id in DemoSeed.NOTE_IDS },
            )
        }
        scope.launch {
            try {
                ensureUserWorkspace(uid)
            } catch (e: Exception) {
                onError(e)
            }
            if (activeUid != uid) return@launch

            userDoc(uid).collection("preferences").document("notes").listen(uid) { onNotePrefs(uid, it) }
            userDoc(uid).collection("preferences").document("workspace").listen(uid) { onWorkspacePrefs(uid, it) }
            for ((name, handle) in listOf<Pair<String, (QuerySnapshot) -> Unit>>(
                "notes" to { onNotes(uid, it) }, "tasks" to { onTasks(uid, it) },
                "events" to { onEvents(uid, it) }, "lookupEntries" to { onLookup(uid, it) },
            )) {
                listeners += userDoc(uid).collection(name).whereEqualTo("ownerId", uid).addSnapshotListener { snap, err ->
                    if (activeUid != uid) return@addSnapshotListener
                    if (err != null) return@addSnapshotListener onError(err)
                    if (snap != null) handle(snap)
                }
            }
        }
    }

    /** Lookup history: cloud wins except entries with a pending local save (QuickCheck cloud hydration). */
    private fun onLookup(uid: String, snap: QuerySnapshot) {
        val cloud = snap.documents
            .mapNotNull { d -> Lookup.fromCloud(d.data.orEmpty(), d.id, timestampMs(d, "createdAt", "updatedAt").takeIf { it > 0 }) }
            .sortedBy { it.second }
            .map { it.first }
            .takeLast(Lookup.MAX_ENTRIES)
        val cloudIds = cloud.map { it.id }.toSet()
        markSynced()

        if (!hydratedLookup) {
            hydratedLookup = true
            val localOnly = state.value.lookupEntries.filter { it.id !in cloudIds }
            for (e in localOnly) {
                uploadingLookup += e.id
                lookupFp[e.id] = Lookup.fingerprint(e)
                scope.launch {
                    runCatching { upsertLookup(uid, e) }.onFailure(::onError)
                    uploadingLookup -= e.id
                }
            }
        }
        val next = HashMap<String, String>()
        for (e in cloud) next[e.id] = Lookup.fingerprint(e)
        for (id in uploadingLookup) lookupFp[id]?.let { next[id] = it }
        for (id in pendingLookup.keys) lookupFp[id]?.let { next[id] = it }
        lookupFp = next

        state.update { s ->
            val prevById = s.lookupEntries.associateBy { it.id }
            val mergedCloud = cloud.map { ce ->
                if ((ce.id in pendingLookup || ce.id in uploadingLookup) && prevById.containsKey(ce.id)) prevById.getValue(ce.id) else ce
            }
            val localExtra = s.lookupEntries.filter { it.id !in cloudIds && (it.id in pendingLookup || it.id in uploadingLookup) }
            val merged = (mergedCloud + localExtra).sortedBy { Lookup.orderMsFromId(it.id) }.takeLast(Lookup.MAX_ENTRIES)
            val selected = s.lookupSelectedId?.takeIf { id -> merged.any { it.id == id } }
            s.copy(lookupEntries = merged, lookupSelectedId = selected)
        }
    }

    private fun notePrefsFingerprint(folders: List<String>, collapsed: Collection<String>): String {
        val f = CloudModel.sanitizeFolders(folders)
        return CloudModel.toJson(listOf(f, CloudModel.sanitizeCollapsedFolders(collapsed, f)))
    }

    private fun onNotePrefs(uid: String, snap: DocumentSnapshot?) {
        if (snap == null || !snap.exists()) {
            // Seed the cloud with local folders / collapse state on first sync.
            val s = state.value
            hydratedNotePrefs = true
            notePrefsFp = notePrefsFingerprint(s.noteFolders, s.collapsedFolders)
            scope.launch { runCatching { saveNotePrefs(uid, s.noteFolders, s.collapsedFolders) }.onFailure(::onError) }
            return
        }
        val data = snap.data.orEmpty()
        val folders = CloudModel.sanitizeFolders((data["folders"] as? List<*>).orEmpty().filterIsInstance<String>())
        val collapsed = CloudModel.sanitizeCollapsedFolders((data["collapsedFolders"] as? List<*>).orEmpty().filterIsInstance<String>(), folders)
        notePrefsFp = notePrefsFingerprint(folders, collapsed)
        hydratedNotePrefs = true
        state.update { it.copy(noteFolders = folders, collapsedFolders = collapsed.toSet()) }
        markSynced()
    }

    private fun workspaceOf(s: UiState) = CloudModel.WorkspacePrefs(s.taskLists, s.settings, s.decisions, s.recentColors, s.isDark)

    private fun onWorkspacePrefs(uid: String, snap: DocumentSnapshot?) {
        if (snap == null || !snap.exists()) {
            val local = workspaceOf(state.value)
            prefsFp = CloudModel.fingerprintWorkspace(local)
            hydratedPrefs = true
            scope.launch { runCatching { saveWorkspace(uid, local) }.onFailure(::onError) }
            return
        }
        val prefs = CloudModel.workspaceFromCloud(snap.data.orEmpty())
        prefsFp = CloudModel.fingerprintWorkspace(prefs)
        hydratedPrefs = true
        if (pendingPrefs == null) {
            state.update {
                it.copy(
                    taskLists = prefs.taskLists,
                    settings = prefs.settings,
                    decisions = prefs.decisions,
                    recentColors = prefs.recentColors.ifEmpty { it.recentColors },
                    isDark = prefs.darkMode,
                )
            }
        }
        markSynced()
    }

    private fun timestampMs(doc: DocumentSnapshot, first: String, second: String): Long {
        val b = DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        return (doc.getTimestamp(first, b) ?: doc.getTimestamp(second, b))?.toDate()?.time ?: 0L
    }

    private fun onNotes(uid: String, snap: QuerySnapshot) {
        val cloudNotes = CloudModel.sortNotes(
            snap.documents.mapNotNull { d -> CloudModel.noteFromCloud(d.data.orEmpty(), d.id)?.let { it to timestampMs(d, "updatedAt", "createdAt") } },
        )
        val cloudIds = cloudNotes.map { it.id }.toSet()
        status { it.copy(notes = cloudNotes.size, syncing = false, error = null) }
        markSynced()

        val firstSnapshot = !hydratedNotes
        if (!hydratedNotes) {
            hydratedNotes = true
            val fallback = state.value.noteFolders.firstOrNull() ?: "Work"
            val localOnly = state.value.notes.filter { it.id !in cloudIds && CloudModel.isNoteNonEmpty(it) }
            for (n in localOnly) {
                uploadingNotes += n.id
                noteFp[n.id] = CloudModel.fingerprintNote(n)
                scope.launch {
                    runCatching { upsertNote(uid, n, fallback) }.onFailure(::onError)
                    uploadingNotes -= n.id
                }
            }
        }
        // What was last uploaded or received per note: a local copy that no longer matches it has unsent edits.
        val known = HashMap(noteFp)
        val keptLocal = HashSet<String>()
        val blankChanges = ArrayList<String>()
        state.update { s ->
            keptLocal.clear()
            blankChanges.clear()
            val prevById = s.notes.associateBy { it.id }
            val mergedCloud = cloudNotes.map { cn ->
                val local = prevById[cn.id]
                val pending = cn.id in pendingNote || cn.id in uploadingNotes
                CloudModel.mergeIncomingNote(local, cn, known[cn.id], pending).also {
                    if (it === local) keptLocal += cn.id
                    else if (local != null) {
                        val before = DriveNotes.blankLines(local)
                        val after = DriveNotes.blankLines(it)
                        if (after != before) {
                            blankChanges += "${local.title.ifBlank { "Untitled" }.take(40)} · blank $before → $after · " +
                                "blocks ${local.blocks.size} → ${it.blocks.size}" + if (it !== cn) " (joined)" else ""
                        }
                    }
                }
            }
            val localExtra = s.notes.filter { ln ->
                ln.id !in cloudIds && (ln.id in pendingNote || ln.id in uploadingNotes || !CloudModel.isNoteNonEmpty(ln))
            }
            s.copy(notes = localExtra + mergedCloud)
        }
        // Where extra blank lines come from: a cloud copy (another device, or our own older write) replacing the one here.
        for (line in blankChanges) DeviceLog.add(app, "Note blank lines changed by cloud copy", line, source = "app")

        // Kept local copies keep their last known fingerprint, so diffNotes still sees (and sends) the edit.
        // Cloud notes joined back from split paragraphs keep the cloud's, so the joined version is sent once.
        val next = HashMap<String, String>()
        for (n in cloudNotes) next[n.id] = (if (n.id in keptLocal) known[n.id] else null) ?: CloudModel.fingerprintNote(n)
        for (id in uploadingNotes) known[id]?.let { next[id] = it }
        noteFp = next
        if (firstSnapshot) onNotesHydrated()
    }

    /** Signed in to buh. cloud (known at startup, before any snapshot arrives). */
    fun hasUser(): Boolean = configured && auth.currentUser != null

    private fun onTasks(uid: String, snap: QuerySnapshot) {
        val cloudTasks = snap.documents
            .mapNotNull { d -> CloudModel.taskFromCloud(d.data.orEmpty(), d.id)?.let { it to timestampMs(d, "createdAt", "updatedAt") } }
            .sortedByDescending { it.second }
            .map { it.first }
        status { it.copy(tasks = cloudTasks.size, syncing = false, error = null) }
        markSynced()

        val cloudIds = cloudTasks.map { it.id }.toSet()
        var journalMutated = false

        // 1. Reconcile deletion tombstones against the snapshot.
        for (deletedId in journal.deletes.keys.toList()) {
            if (deletedId !in cloudIds) {
                journal.deletes.remove(deletedId)
                cloudTaskBase.remove(deletedId)
                journalMutated = true
            } else if (online) {
                deleteTaskDoc(uid, deletedId)
            }
        }

        // 2. Remote copies become the latest known base; upload local-only tasks on first hydration.
        for (ct in cloudTasks) cloudTaskBase[ct.id] = ct
        val localNow = state.value.tasks
        if (!hydratedTasks) {
            val localOnly = localNow.filter { it.source != ItemSource.Google && it.id !in cloudIds && !journal.deletes.containsKey(it.id) }
            for (lt in localOnly) {
                if (!journal.upserts.containsKey(lt.id)) {
                    journal.upserts[lt.id] = TaskMerge.DirtyRecord(lt, null, System.currentTimeMillis())
                    journalMutated = true
                }
            }
        }

        // 3. Silent 3-way reconciliation of incoming tasks.
        val localById = localNow.filter { it.source != ItemSource.Google }.associateBy { it.id }
        val nextFp = HashMap<String, String>()
        val reconciled = HashMap<String, TaskItem>()
        for (ct in cloudTasks) {
            if (journal.deletes.containsKey(ct.id)) continue
            val ctFp = CloudModel.fingerprintTask(ct)
            val dirty = journal.upserts[ct.id]
            val protected = dirty != null || ct.id in pendingTask || ct.id in inFlightTasks
            if (protected) {
                val localCandidate = localById[ct.id] ?: dirty?.task
                if (localCandidate != null) {
                    val merged = TaskMerge.merge(localCandidate, ct, dirty?.baseTask)
                    reconciled[ct.id] = merged
                    if (CloudModel.fingerprintTask(merged) == ctFp && ct.id !in pendingTask && ct.id !in inFlightTasks) {
                        if (dirty != null) {
                            journal.upserts.remove(ct.id)
                            journalMutated = true
                        }
                    } else {
                        // Offline edit still ahead of the cloud: keep it journaled; the diff pass pushes it.
                        journal.upserts[ct.id] = TaskMerge.DirtyRecord(merged, ct, dirty?.editedAt ?: System.currentTimeMillis())
                        journalMutated = true
                    }
                    nextFp[ct.id] = ctFp
                    continue
                }
            }
            reconciled[ct.id] = ct
            nextFp[ct.id] = ctFp
        }

        // 4. Keep offline-created / offline-edited tasks that the cloud does not have.
        val extras = mutableListOf<TaskItem>()
        val seen = HashSet<String>()
        for (lt in localNow) {
            if (lt.source == ItemSource.Google || lt.id in cloudIds || journal.deletes.containsKey(lt.id)) continue
            if (journal.upserts.containsKey(lt.id) || lt.id in pendingTask || lt.id in inFlightTasks) {
                extras += lt
                seen += lt.id
            }
        }
        for ((id, rec) in journal.upserts) {
            if (id !in cloudIds && id !in seen && !journal.deletes.containsKey(id)) {
                extras += rec.task
                seen += id
            }
        }
        if (journalMutated) saveJournal()

        taskFp = nextFp
        val firstSync = !hydratedTasks
        hydratedTasks = true
        val googleTasks = localNow.filter { it.source == ItemSource.Google }
        state.update { s ->
            val mergedCloud = cloudTasks.filter { !journal.deletes.containsKey(it.id) }.map { reconciled[it.id] ?: it }
            s.copy(tasks = extras + mergedCloud + googleTasks)
        }
        // Upload local-only tasks now (journaled above) through the normal diff, so each is written once.
        if (firstSync && online) diffTasks(uid, state.value.tasks)
    }

    /** Deletes a task doc unless that delete is already on its way. */
    private fun deleteTaskDoc(uid: String, id: String) {
        if (!deletingTasks.add(id)) return
        scope.launch {
            runCatching { deleteDoc(userDoc(uid).collection("tasks").document(CloudModel.sanitizeCloudId(id, "t"))) }
                .onSuccess {
                    if (journal.deletes.remove(id) != null) saveJournal()
                    cloudTaskBase.remove(id)
                    taskFp.remove(id)
                    markSynced()
                }.onFailure(::onError)
            deletingTasks -= id
        }
    }

    private fun onEvents(uid: String, snap: QuerySnapshot) {
        val cloudEvents = snap.documents.mapNotNull { d -> CloudModel.eventFromCloud(d.data.orEmpty(), d.id) }
        status { it.copy(events = cloudEvents.size, syncing = false, error = null) }
        markSynced()
        val cloudIds = cloudEvents.map { it.id }.toSet()
        val localNow = state.value.events
        val localOnly = if (!hydratedEvents) localNow.filter { it.source != ItemSource.Google && it.id !in cloudIds } else emptyList()
        if (!hydratedEvents) {
            hydratedEvents = true
            for (e in localOnly) scope.launch { runCatching { upsertEvent(uid, e) }.onFailure(::onError) }
        }
        val next = HashMap<String, String>()
        for (ce in cloudEvents) next[ce.id] = CloudModel.fingerprintEvent(ce)
        for (le in localOnly) next[le.id] = CloudModel.fingerprintEvent(le)
        for (id in pendingEvent.keys + inFlightEvents) {
            localNow.firstOrNull { it.id == id && it.source != ItemSource.Google }?.let { next[id] = CloudModel.fingerprintEvent(it) }
        }
        eventFp = next

        val keepLocal = localOnly.map { it.id }.toSet()
        state.update { s ->
            val prevById = s.events.associateBy { it.id }
            val busy = { id: String -> id in pendingEvent || id in inFlightEvents }
            val mergedCloud = cloudEvents.map { ce -> if (busy(ce.id) && prevById.containsKey(ce.id)) prevById.getValue(ce.id) else ce }
            val localExtra = s.events.filter { le ->
                le.source != ItemSource.Google && le.id !in cloudIds && (busy(le.id) || le.id in keepLocal)
            }
            val google = s.events.filter { it.source == ItemSource.Google }
            s.copy(events = localExtra + mergedCloud + google)
        }
    }

    // ---- diffs (push) ----------------------------------------------------------------------------

    private fun diffTasks(uid: String, tasks: List<TaskItem>) {
        val local = tasks.filter { it.source != ItemSource.Google }
        val currentIds = HashSet<String>()

        // 1. Flush persisted offline deletes first.
        val localIds = local.mapTo(HashSet()) { it.id }
        for (deletedId in journal.deletes.keys.toList()) {
            if (deletedId in localIds) continue
            taskFp.remove(deletedId)
            deleteTaskDoc(uid, deletedId)
        }

        // 2. Push changed or journaled tasks (the journal is written once for the batch).
        var journalChanged = false
        for (task in local) {
            currentIds += task.id
            val fp = CloudModel.fingerprintTask(task)
            val journaled = journal.upserts.containsKey(task.id)
            if (taskFp[task.id] == fp && !journaled) continue
            val existing = journal.upserts[task.id]
            journal.upserts[task.id] = if (existing == null) {
                TaskMerge.DirtyRecord(task, cloudTaskBase[task.id], System.currentTimeMillis())
            } else {
                existing.copy(task = task)
            }
            journalChanged = true
            taskFp[task.id] = fp

            pendingTask.remove(task.id)?.cancel()
            val version = (editVersion[task.id] ?: 0) + 1
            editVersion[task.id] = version
            pendingTaskSnap[task.id] = task
            pendingTask[task.id] = scope.launch {
                delay(if (journaled) 120 else 400)
                writeTask(uid, task, fp, version)
            }
        }
        if (journalChanged) saveJournal()

        // 3. Delete tasks that were synced before and are gone locally.
        for (prevId in taskFp.keys.toList()) {
            if (prevId in currentIds) continue
            taskFp.remove(prevId)
            pendingTask.remove(prevId)?.cancel()
            pendingTaskSnap.remove(prevId)
            if (!journal.deletes.containsKey(prevId)) {
                journal.deletes[prevId] = System.currentTimeMillis()
                journal.upserts.remove(prevId)
                saveJournal()
            }
            deleteTaskDoc(uid, prevId)
        }
    }

    private suspend fun writeTask(uid: String, task: TaskItem, fp: String, version: Int) {
        pendingTask.remove(task.id)
        pendingTaskSnap.remove(task.id)
        if (activeUid != uid || !online) {
            taskFp.remove(task.id)
            return
        }
        inFlightTasks += task.id
        try {
            upsertTask(uid, task)
            if ((editVersion[task.id] ?: 0) == version) {
                if (journal.upserts.remove(task.id) != null) saveJournal()
                cloudTaskBase[task.id] = task
                taskFp[task.id] = fp
            }
            markSynced()
        } catch (e: Exception) {
            taskFp.remove(task.id)
            onError(e)
        } finally {
            inFlightTasks -= task.id
        }
    }

    private fun diffEvents(uid: String, events: List<CalendarEvent>) {
        val local = events.filter { it.source != ItemSource.Google }
        val currentIds = HashSet<String>()
        for (ev in local) {
            currentIds += ev.id
            val fp = CloudModel.fingerprintEvent(ev)
            if (eventFp[ev.id] == fp) continue
            eventFp[ev.id] = fp
            pendingEvent.remove(ev.id)?.cancel()
            pendingEventSnap[ev.id] = ev
            pendingEvent[ev.id] = scope.launch {
                delay(400)
                writeEvent(uid, ev)
            }
        }
        for (prevId in eventFp.keys.toList()) {
            if (prevId in currentIds) continue
            eventFp.remove(prevId)
            pendingEvent.remove(prevId)?.cancel()
            pendingEventSnap.remove(prevId)
            scope.launch {
                runCatching { deleteDoc(userDoc(uid).collection("events").document(CloudModel.sanitizeCloudId(prevId, "ev"))) }
                    .onSuccess { markSynced() }.onFailure(::onError)
            }
        }
    }

    private suspend fun writeEvent(uid: String, ev: CalendarEvent) {
        pendingEvent.remove(ev.id)
        pendingEventSnap.remove(ev.id)
        if (activeUid != uid || !online) {
            eventFp.remove(ev.id)
            return
        }
        inFlightEvents += ev.id
        try {
            upsertEvent(uid, ev)
            markSynced()
        } catch (e: Exception) {
            eventFp.remove(ev.id)
            onError(e)
        } finally {
            inFlightEvents -= ev.id
        }
    }

    private fun diffNotes(uid: String, notes: List<NoteItem>, folders: List<String>) {
        val fallback = folders.firstOrNull() ?: "Work"
        val currentIds = HashSet<String>()
        for (note in notes) {
            currentIds += note.id
            if (!CloudModel.isNoteNonEmpty(note)) continue // empty drafts are never uploaded
            val fp = CloudModel.fingerprintNote(note)
            if (noteFp[note.id] == fp) continue
            noteFp[note.id] = fp
            pendingNote.remove(note.id)?.cancel()
            pendingNoteSnap[note.id] = note
            pendingNote[note.id] = scope.launch {
                delay(450)
                writeNote(uid, note, fallback)
            }
        }
        for (prevId in noteFp.keys.toList()) {
            if (prevId in currentIds) continue
            noteFp.remove(prevId)
            pendingNote.remove(prevId)?.cancel()
            pendingNoteSnap.remove(prevId)
            scope.launch {
                runCatching { deleteDoc(userDoc(uid).collection("notes").document(CloudModel.sanitizeCloudId(prevId, "n"))) }
                    .onSuccess { markSynced() }.onFailure(::onError)
            }
        }
    }

    private suspend fun writeNote(uid: String, note: NoteItem, fallback: String) {
        pendingNote.remove(note.id)
        pendingNoteSnap.remove(note.id)
        if (activeUid != uid || !online) {
            noteFp.remove(note.id)
            return
        }
        // Still pending until the write lands: a snapshot during upsert()'s read would otherwise put the
        // older cloud copy back over this text.
        uploadingNotes += note.id
        try {
            upsertNote(uid, note, fallback)
            markSynced()
        } catch (e: Exception) {
            noteFp.remove(note.id)
            onError(e)
        } finally {
            uploadingNotes -= note.id
        }
    }

    private fun diffPrefs(uid: String, prefs: CloudModel.WorkspacePrefs) {
        val fp = CloudModel.fingerprintWorkspace(prefs)
        if (prefsFp == fp) return
        prefsFp = fp
        pendingPrefs?.cancel()
        pendingPrefsPayload = prefs
        pendingPrefs = scope.launch {
            delay(450)
            pendingPrefs = null
            val payload = pendingPrefsPayload ?: prefs
            pendingPrefsPayload = null
            if (activeUid != uid || !online) {
                prefsFp = null
                return@launch
            }
            runCatching { saveWorkspace(uid, payload) }.onSuccess { markSynced() }.onFailure {
                prefsFp = null
                onError(it)
            }
        }
    }

    private fun diffNotePrefs(uid: String, folders: List<String>, collapsed: Set<String>) {
        val fp = notePrefsFingerprint(folders, collapsed)
        if (notePrefsFp == fp) return
        notePrefsFp = fp
        pendingNotePrefs?.cancel()
        pendingNotePrefs = scope.launch {
            delay(450)
            pendingNotePrefs = null
            if (activeUid != uid || !online) {
                notePrefsFp = null
                return@launch
            }
            runCatching { saveNotePrefs(uid, folders, collapsed) }.onSuccess { markSynced() }.onFailure {
                notePrefsFp = null
                onError(it)
            }
        }
    }

    private fun diffLookups(uid: String, entries: List<LookupEntry>) {
        val currentIds = HashSet<String>()
        for (e in entries) {
            currentIds += e.id
            val fp = Lookup.fingerprint(e)
            if (lookupFp[e.id] == fp) continue
            lookupFp[e.id] = fp
            pendingLookup.remove(e.id)?.cancel()
            pendingLookupSnap[e.id] = e
            pendingLookup[e.id] = scope.launch {
                delay(400)
                writeLookup(uid, e)
            }
        }
        for (prevId in lookupFp.keys.toList()) {
            if (prevId in currentIds) continue
            lookupFp.remove(prevId)
            pendingLookup.remove(prevId)?.cancel()
            pendingLookupSnap.remove(prevId)
            scope.launch {
                runCatching { deleteDoc(userDoc(uid).collection("lookupEntries").document(CloudModel.sanitizeCloudId(prevId, "qc"))) }
                    .onSuccess { markSynced() }.onFailure(::onError)
            }
        }
    }

    private suspend fun writeLookup(uid: String, e: LookupEntry) {
        pendingLookup.remove(e.id)
        pendingLookupSnap.remove(e.id)
        if (activeUid != uid || !online) {
            lookupFp.remove(e.id)
            return
        }
        uploadingLookup += e.id
        try {
            upsertLookup(uid, e)
            markSynced()
        } catch (ex: Exception) {
            lookupFp.remove(e.id)
            onError(ex)
        } finally {
            uploadingLookup -= e.id
        }
    }

    /** Flush-on-hide: send every debounced write now (requirement 4.4). */
    fun flush() {
        val uid = activeUid ?: return
        for ((id, job) in pendingTask.toMap()) {
            job.cancel()
            val snap = pendingTaskSnap[id] ?: continue
            val version = editVersion[id] ?: 0
            scope.launch { writeTask(uid, snap, CloudModel.fingerprintTask(snap), version) }
        }
        for ((id, job) in pendingEvent.toMap()) {
            job.cancel()
            val snap = pendingEventSnap[id] ?: continue
            scope.launch { writeEvent(uid, snap) }
        }
        val fallback = state.value.noteFolders.firstOrNull() ?: "Work"
        for ((id, job) in pendingNote.toMap()) {
            job.cancel()
            val snap = pendingNoteSnap[id] ?: continue
            scope.launch { writeNote(uid, snap, fallback) }
        }
        for ((id, job) in pendingLookup.toMap()) {
            job.cancel()
            val snap = pendingLookupSnap[id] ?: continue
            scope.launch { writeLookup(uid, snap) }
        }
        pendingPrefs?.let { job ->
            job.cancel()
            pendingPrefs = null
            val payload = pendingPrefsPayload
            pendingPrefsPayload = null
            if (payload != null) scope.launch { runCatching { saveWorkspace(uid, payload) }.onFailure { prefsFp = null } }
        }
        pendingNotePrefs?.let { job ->
            job.cancel()
            pendingNotePrefs = null
            val s = state.value
            scope.launch { runCatching { saveNotePrefs(uid, s.noteFolders, s.collapsedFolders) }.onFailure { notePrefsFp = null } }
        }
    }

    // ---- Firestore writes (cloudWorkspaceSync.ts / cloudNotesSync.ts) -----------------------------

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.nonNull(): Map<String, Any> = filterValues { it != null } as Map<String, Any>

    private fun stamps(): Map<String, Any> = mapOf("createdAt" to FieldValue.serverTimestamp(), "updatedAt" to FieldValue.serverTimestamp())

    /** Read-then-update-or-set, exactly like the web, so createdAt is never rewritten (rules check it). */
    private suspend fun upsert(ref: DocumentReference, full: Map<String, Any?>, patch: Map<String, Any?>) {
        val snap = ref.get().await()
        if (snap.exists()) {
            ref.update(patch.nonNull() + ("updatedAt" to FieldValue.serverTimestamp())).await()
        } else {
            ref.set(full.nonNull() + stamps()).await()
        }
    }

    private suspend fun deleteDoc(ref: DocumentReference) {
        ref.delete().await()
    }

    private suspend fun ensureUserWorkspace(uid: String) {
        val ref = userDoc(uid)
        if (!ref.get().await().exists()) ref.set(mapOf<String, Any>("ownerId" to uid) + stamps()).await()
    }

    private fun orDelete(m: Map<String, Any?>, key: String): Any = m[key] ?: FieldValue.delete()

    private suspend fun upsertTask(uid: String, task: TaskItem) {
        if (task.source == ItemSource.Google) return
        val p = CloudModel.taskPayload(task, uid)
        val patch = mapOf(
            "title" to p["title"], "timeLabel" to p["timeLabel"], "dateKey" to p["dateKey"], "category" to p["category"],
            "priority" to p["priority"], "completed" to p["completed"], "completedAt" to orDelete(p, "completedAt"),
            "isInbox" to p["isInbox"], "notes" to p["notes"], "subtasks" to p["subtasks"], "reminders" to p["reminders"],
            "recurrence" to orDelete(p, "recurrence"), "recurrenceSeriesId" to orDelete(p, "recurrenceSeriesId"),
        )
        upsert(userDoc(uid).collection("tasks").document(p["id"] as String), p, patch)
    }

    private suspend fun upsertEvent(uid: String, ev: CalendarEvent) {
        if (ev.source == ItemSource.Google) return
        val p = CloudModel.eventPayload(ev, uid)
        val patch = mapOf(
            "title" to p["title"], "dateKey" to p["dateKey"], "endDateKey" to orDelete(p, "endDateKey"),
            "startTime" to p["startTime"], "endTime" to p["endTime"], "durationMinutes" to p["durationMinutes"],
            "calendarName" to p["calendarName"], "location" to orDelete(p, "location"),
            "linkedTaskId" to orDelete(p, "linkedTaskId"), "recurrence" to orDelete(p, "recurrence"),
        )
        upsert(userDoc(uid).collection("events").document(p["id"] as String), p, patch)
    }

    private suspend fun upsertNote(uid: String, note: NoteItem, fallbackFolder: String) {
        val p = CloudModel.notePayload(note, uid, fallbackFolder)
        val patch = mutableMapOf(
            "title" to p["title"], "folder" to p["folder"], "updatedAtLabel" to p["updatedAtLabel"],
            "pinned" to p["pinned"], "markdownEnabled" to p["markdownEnabled"], "blocks" to p["blocks"],
        )
        p["sortOrder"]?.let { patch["sortOrder"] = it }
        upsert(userDoc(uid).collection("notes").document(p["id"] as String), p, patch)
    }

    private suspend fun upsertLookup(uid: String, e: LookupEntry) {
        val p = Lookup.payload(e, uid)
        val patch = mapOf(
            "prompt" to p["prompt"], "answer" to p["answer"], "sources" to p["sources"], "media" to p["media"],
            "webSearchQueries" to p["webSearchQueries"], "timestamp" to p["timestamp"], "usedAgenda" to p["usedAgenda"],
            "savedTask" to orDelete(p, "savedTask"), "savedTaskId" to orDelete(p, "savedTaskId"),
            "savedNote" to orDelete(p, "savedNote"), "savedNoteId" to orDelete(p, "savedNoteId"),
            "orderMs" to p["orderMs"],
        )
        upsert(userDoc(uid).collection("lookupEntries").document(p["id"] as String), p, patch)
    }

    private suspend fun saveWorkspace(uid: String, prefs: CloudModel.WorkspacePrefs) {
        val m = CloudModel.workspaceToMap(prefs)
        upsert(userDoc(uid).collection("preferences").document("workspace"), mapOf("ownerId" to uid) + m, m)
    }

    private suspend fun saveNotePrefs(uid: String, folders: List<String>, collapsed: Collection<String>) {
        val f = CloudModel.sanitizeFolders(folders)
        val m = mapOf("folders" to f, "collapsedFolders" to CloudModel.sanitizeCollapsedFolders(collapsed, f))
        upsert(userDoc(uid).collection("preferences").document("notes"), mapOf("ownerId" to uid) + m, m)
    }

    // ---- status, errors, journal ------------------------------------------------------------------

    private fun status(f: (CloudStatus) -> CloudStatus) = state.update { it.copy(cloud = f(it.cloud)) }

    private fun markSynced() {
        val fmt = state.value.settings.timeFormat ?: TimeFormat.H24
        status { it.copy(lastSyncedAt = TimeFormats.formatClock(LocalTime.now(), fmt), error = null, syncing = false) }
    }

    /** formatFriendlyCloudSyncError: plain-language messages only (no raw errors in the UI). */
    private fun onError(e: Throwable) {
        val raw = e.message.orEmpty()
        val msg = when {
            raw.contains("Quota exceeded", ignoreCase = true) || raw.contains("RESOURCE_EXHAUSTED") ->
                "Cloud sync daily quota exceeded. Quota resets tomorrow."
            raw.contains("PERMISSION_DENIED") || raw.contains("permission", ignoreCase = true) ->
                "Cloud sync permission denied. Please verify your Google account email and sign in again."
            raw.contains("offline", ignoreCase = true) || raw.contains("UNAVAILABLE") ->
                "Offline — changes are saved locally and will sync automatically when online."
            else -> "Could not sync right now. Your changes remain saved locally."
        }
        status { it.copy(error = msg, syncing = false) }
    }

    private fun loadJournal(): TaskMerge.Journal =
        runCatching { if (journalFile.exists()) json.decodeFromString(TaskMerge.Journal.serializer(), journalFile.readText()) else null }
            .getOrNull() ?: TaskMerge.Journal()

    private fun saveJournal() {
        runCatching { journalFile.writeAtomic(json.encodeToString(TaskMerge.Journal.serializer(), journal)) }
    }
}
