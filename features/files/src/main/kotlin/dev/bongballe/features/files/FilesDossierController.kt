package dev.bongballe.features.files

import dev.bongballe.data.index.DossierRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.asLog
import logcat.logcat

/** Owns dossier mutations and sheet state transitions for [FilesViewModel]. */
internal class FilesDossierController(
  private val dossierRepository: DossierRepository,
  private val uiState: MutableStateFlow<FilesUiState>,
  private val viewModelScope: CoroutineScope,
  private val appScope: CoroutineScope,
  private val showMessage: (String) -> Unit,
  private val onTrashItems: (List<FileEntryItem>) -> Unit,
) {
  fun openDossier(dossierId: String) {
    logcat(LogPriority.DEBUG) { "Opened dossier detail: id=$dossierId" }
    uiState.update {
      it.copy(
        activeDossierId = dossierId,
        activeDossierFilter = DossierFilter.All,
        selectedPaths = emptySet(),
      )
    }
  }

  fun closeDossier() {
    logcat(LogPriority.DEBUG) { "Closed dossier detail" }
    uiState.update {
      it.copy(activeDossierId = null, activeDossierFilter = DossierFilter.All, selectedPaths = emptySet())
    }
  }

  fun selectDossierFilter(filter: DossierFilter) {
    logcat(LogPriority.DEBUG) { "Selected dossier filter: $filter" }
    uiState.update { it.copy(activeDossierFilter = filter, selectedPaths = emptySet()) }
  }

  fun togglePinDossier(dossierId: String) {
    val current = uiState.value.dossiers.firstOrNull { it.id == dossierId } ?: return
    val targetPinned = !current.isPinned
    appScope.launch {
      dossierRepository.setPinned(dossierId, targetPinned)
      logcat(LogPriority.INFO) { "Dossier pin committed: id=$dossierId, pinned=$targetPinned" }
    }
  }

  fun openRenameDossierDialog(dossier: DossierCardUiModel) {
    uiState.update { it.copy(renameDossierTarget = dossier) }
  }

  fun dismissRenameDossierDialog() {
    uiState.update { it.copy(renameDossierTarget = null) }
  }

  fun openDeleteDossierDialog(dossier: DossierCardUiModel) {
    uiState.update { it.copy(deleteDossierTarget = dossier) }
  }

  fun dismissDeleteDossierDialog() {
    uiState.update { it.copy(deleteDossierTarget = null) }
  }

  fun confirmDeleteDossier(dossierId: String) {
    val state = uiState.value
    val target = state.deleteDossierTarget?.takeIf { it.id == dossierId }
      ?: state.dossiers.firstOrNull { it.id == dossierId }
    uiState.update { it.copy(deleteDossierTarget = null) }
    if (target == null) return
    val eligible = target.files.filter { it.documentId != null }
    if (eligible.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Ignored collection trash with zero eligible files: id=$dossierId" }
      showMessage("Only items inside storage can be moved to Trash")
      return
    }
    onTrashItems(eligible)
  }

  fun confirmRenameDossier(dossierId: String, newName: String) {
    val trimmed = newName.trim()
    uiState.update { it.copy(renameDossierTarget = null) }
    if (trimmed.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank dossier rename for id=$dossierId" }
      showMessage("Collection name cannot be empty")
      return
    }
    viewModelScope.launch {
      appScope.async {
        dossierRepository.renameDossier(dossierId, trimmed)
        logcat(LogPriority.INFO) { "Dossier rename committed: id=$dossierId" }
      }.await()
      showMessage("Renamed to $trimmed")
    }
  }

  fun openMergeDossiersSheet(initialDossierId: String? = null) {
    val state = uiState.value
    if (state.dossiers.size < 2) return
    val anchor = initialDossierId?.let { id -> state.dossiers.firstOrNull { it.id == id } }
    uiState.update {
      it.copy(
        mergeDossiers = MergeDossiersState(
          anchorDossierId = anchor?.id,
          selectedIds = anchor?.let { listOf(it.id) }.orEmpty(),
          targetName = anchor?.name.orEmpty(),
          hasEditedName = false,
        ),
      )
    }
  }

  fun toggleMergeDossierSelection(dossierId: String) {
    uiState.update { state ->
      val merge = state.mergeDossiers ?: return@update state
      val liveById = state.dossiers.associateBy { it.id }
      if (dossierId !in liveById) return@update state
      val nextSelected = if (dossierId in merge.selectedIds) {
        merge.selectedIds - dossierId
      } else {
        merge.selectedIds + dossierId
      }
      val nextName = if (!merge.hasEditedName) {
        nextSelected.firstOrNull()?.let { liveById[it]?.name }.orEmpty()
      } else {
        merge.targetName
      }
      state.copy(
        mergeDossiers = merge.copy(
          selectedIds = nextSelected,
          targetName = nextName,
        ),
      )
    }
  }

  fun updateMergeDossiersName(name: String) {
    uiState.update { state ->
      val merge = state.mergeDossiers ?: return@update state
      state.copy(mergeDossiers = merge.copy(targetName = name, hasEditedName = true))
    }
  }

  fun dismissMergeDossiersSheet() {
    uiState.update { it.copy(mergeDossiers = null) }
  }

  fun confirmMergeDossiers() {
    val state = uiState.value
    val merge = state.mergeDossiers ?: return
    val dossiersById = state.dossiers.associateBy { it.id }
    val validIds = merge.selectedIds.distinct().filter { it in dossiersById }
    val trimmedName = merge.targetName.trim()
    if (validIds.size < 2) {
      logcat(LogPriority.DEBUG) { "Rejected dossier merge: selected=${validIds.size}" }
      uiState.update { it.copy(mergeDossiers = null) }
      showMessage("Select at least 2 collections to merge")
      return
    }
    if (trimmedName.isEmpty()) {
      logcat(LogPriority.DEBUG) { "Rejected blank dossier merge name" }
      uiState.update { it.copy(mergeDossiers = null) }
      showMessage("Collection name cannot be empty")
      return
    }
    val activeId = state.activeDossierId
    val mergingActiveDossier = activeId != null && activeId in validIds
    val orderedSourceIds = if (mergingActiveDossier) {
      listOf(activeId) + validIds.filterNot { it == activeId }
    } else {
      validIds
    }
    uiState.update { it.copy(mergeDossiers = null) }
    viewModelScope.launch {
      val merged = appScope.async {
        try {
          val result = dossierRepository.mergeDossiers(orderedSourceIds, trimmedName)
          logcat(LogPriority.INFO) {
            "Dossier merge committed: sources=$orderedSourceIds, targetId=${result.id}"
          }
          result
        } catch (e: CancellationException) {
          throw e
        } catch (e: IllegalArgumentException) {
          logcat(LogPriority.WARN) { "Dossier merge rejected for sources=$orderedSourceIds: ${e.asLog()}" }
          null
        }
      }.await()
      if (merged == null) {
        showMessage("Could not merge selected collections")
        return@launch
      }
      if (mergingActiveDossier) {
        uiState.update { current ->
          if (current.activeDossierId == activeId || current.activeDossierId == merged.id) {
            current.copy(
              activeDossierId = merged.id,
              activeDossierFilter = DossierFilter.All,
              selectedPaths = emptySet(),
            )
          } else {
            current
          }
        }
      }
      showMessage("Merged ${orderedSourceIds.size} collections into $trimmedName")
    }
  }

  fun openAddToDossierSheet(item: FileEntryItem) {
    uiState.update { it.copy(actionSheetItem = null, addToDossierTarget = item) }
  }

  fun dismissAddToDossierSheet() {
    uiState.update { it.copy(addToDossierTarget = null) }
  }

  fun addDocumentToExistingDossier(dossierId: String, item: FileEntryItem) {
    val docId = item.documentId
    uiState.update { it.copy(addToDossierTarget = null) }
    if (item.isDirectory || docId == null) {
      logcat(LogPriority.WARN) { "Rejected add-to-dossier for non-storage item: name=${item.name}" }
      showMessage("Only files on your device can be added to collections")
      return
    }
    val dossierName = uiState.value.dossiers.firstOrNull { it.id == dossierId }?.name ?: "collection"
    viewModelScope.launch {
      appScope.async {
        dossierRepository.addDocumentToDossier(dossierId, docId)
        logcat(LogPriority.INFO) { "Dossier add committed: id=$dossierId, path=${docId.relativePath}" }
      }.await()
      showMessage("Added to $dossierName")
    }
  }

  fun createDossierWithDocument(name: String, item: FileEntryItem) {
    val trimmed = name.trim()
    val docId = item.documentId
    uiState.update { it.copy(addToDossierTarget = null) }
    if (trimmed.isEmpty() || item.isDirectory || docId == null) {
      logcat(LogPriority.DEBUG) {
        "Rejected dossier creation: blankName=${trimmed.isEmpty()}, isDir=${item.isDirectory}, " +
          "hasDocId=${docId != null}"
      }
      showMessage("Enter a collection name")
      return
    }
    viewModelScope.launch {
      appScope.async {
        val created = dossierRepository.createDossier(trimmed, listOf(docId))
        logcat(LogPriority.INFO) { "Dossier create committed: id=${created.id}, path=${docId.relativePath}" }
        created
      }.await()
      showMessage("Created collection $trimmed")
    }
  }

  fun removeDocumentFromActiveDossier(item: FileEntryItem) {
    val activeDossier = uiState.value.activeDossier ?: return
    if (item.isDirectory) return
    val docId = item.documentId ?: return
    uiState.update { it.copy(actionSheetItem = null) }
    viewModelScope.launch {
      appScope.async {
        dossierRepository.removeDocumentFromDossier(activeDossier.id, docId)
        logcat(LogPriority.INFO) {
          "Dossier remove committed: id=${activeDossier.id}, path=${docId.relativePath}"
        }
      }.await()
      if (activeDossier.fileCount <= 1) {
        closeDossier()
      }
      showMessage("Removed from ${activeDossier.name}")
    }
  }
}
