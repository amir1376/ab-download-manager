package com.abdownloadmanager.shared.pages.adddownload.multiple

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import arrow.core.Some
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadInputs
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadInputsUniqueIdType
import com.abdownloadmanager.shared.downloaderinui.add.TANewDownloadInputs
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadComponent
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.FolderChangeResult
import com.abdownloadmanager.shared.repository.BaseAppRepository
import com.abdownloadmanager.shared.storage.ILastSavedLocationsStorage
import com.abdownloadmanager.shared.storage.ISelectQueueStorage
import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.FileIconProvider
import com.abdownloadmanager.shared.util.category.Category
import com.abdownloadmanager.shared.util.category.CategoryItem
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.category.CategorySelectionMode
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.perhostsettings.getSettingsForURL
import com.arkivanov.decompose.ComponentContext
import ir.amirab.SelectionUtil
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.utils.OnDuplicateStrategy
import ir.amirab.util.compose.StringSource
import ir.amirab.util.ifThen
import ir.amirab.util.wildcardMatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

abstract class BaseAddMultiDownloadComponent(
    ctx: ComponentContext,
    id: String,
    private val onRequestClose: () -> Unit,
    private val onRequestAddMultipleItem: OnRequestAddMultipleItem,
    private val onRequestDownloadMultipleItem: OnRequestDownloadMultipleItem,
    appRepository: BaseAppRepository,
    private val perHostSettingsManager: PerHostSettingsManager,
    val downloadSystem: DownloadSystem,
    val fileIconProvider: FileIconProvider,
    categoryManager: CategoryManager,
    val downloaderInUiRegistry: DownloaderInUiRegistry,
    queueManager: QueueManager,
    lastSavedLocationsStorage: ILastSavedLocationsStorage,
    selectQueueStorage: ISelectQueueStorage,
) : AddDownloadComponent(
    ctx = ctx,
    id = id,
    lastSavedLocationsStorage = lastSavedLocationsStorage,
    queueManager = queueManager,
    selectQueueStorage = selectQueueStorage,
    appRepository = appRepository,
    categoryManager = categoryManager,
) {
    override val shouldShowWindow: StateFlow<Boolean> = MutableStateFlow(true)

    private val _folder = MutableStateFlow(appRepository.saveLocation.value)
    val folder = _folder.asStateFlow()
    fun setFolder(folder: String) {
        this._folder.update { folder }
        totalList.forEach {
            it.folder.update { folder }
        }
    }

    // when we select all files in one location let user option to auto categorize items
    private val _alsoAutoCategorize = MutableStateFlow(true)
    val alsoAutoCategorize = _alsoAutoCategorize.asStateFlow()
    fun setAlsoAutoCategorize(value: Boolean) {
        _alsoAutoCategorize.update { value }
    }

    val categories = categoryManager.categoriesFlow
    private val _selectedCategory = MutableStateFlow<Category?>(null)
    val selectedCategory = _selectedCategory.asStateFlow()

    fun setSelectedCategory(category: Category?) {
        _selectedCategory.update {
            category
        }
    }

    private val _allInSameLocation = MutableStateFlow(false)
    val allInSameLocation = _allInSameLocation.asStateFlow()

    fun setAllItemsInSameLocation(sameLocation: Boolean) {
        _allInSameLocation.update { sameLocation }
    }

    private val _filterText = MutableStateFlow("")
    val filterText = _filterText.asStateFlow()
    fun setFilterText(text: String) {
        _filterText.update { text }
    }

    override val isFolderChangedResult: StateFlow<FolderChangeResult> = combine(
        folder,
        selectedCategory,
        categories,
        appRepository.saveLocation,
        allInSameLocation,
    ) { newSelectedFolder, selectedCat, allCategories, defaultLocation, allInSameLocation ->
        val category = selectedCat?.let { cat -> allCategories.find { it.id == cat.id } ?: cat }
        val categoryOrDefaultFolder = category?.getDownloadPath() ?: defaultLocation
        if (!allInSameLocation) {
            return@combine FolderChangeResult.of(
                changed = false,
                category = category,
            )
        }
        FolderChangeResult.of(
            category = category,
            userSelectedFolder = newSelectedFolder,
            currentFolder = categoryOrDefaultFolder,
        )
    }.stateIn(scope, SharingStarted.Eagerly, FolderChangeResult.default())

    private fun newCheckerWithInputs(
        addDownloadCredentialsInUiProps: AddDownloadCredentialsInUiProps
    ): TANewDownloadInputs? {
        val iDownloadCredentials = addDownloadCredentialsInUiProps.credentials
        return downloaderInUiRegistry
            .getDownloaderOf(iDownloadCredentials)
            ?.createNewDownloadInputs(
                initialCredentials = iDownloadCredentials,
                initialName = addDownloadCredentialsInUiProps.extraConfig.getAndFixSuggestedName().orEmpty(),
                initialFolder = folder.value,
                downloadSystem = downloadSystem,
                scope = scope,
            )
    }

    fun addItems(list: List<AddDownloadCredentialsInUiProps>) {
        val newItemsToAdd = list.filter {
            it.credentials !in this.totalList.map {
                it.credentials.value
            }
        }.mapNotNull {
            newCheckerWithInputs(it)
                ?.also { inputComponent ->
                    val perHostSettingsItem = perHostSettingsManager
                        .getSettingsForURL(it.credentials.link)
                    perHostSettingsItem?.let {
                        inputComponent
                            .applyHostSettingsToExtraConfig(perHostSettingsItem)
                    }
                }
        }
        enqueueCheck(newItemsToAdd)
        this.totalList = this.totalList.plus(newItemsToAdd)
    }

    var totalList: List<TANewDownloadInputs> by mutableStateOf(emptyList())

    private val checkList = MutableSharedFlow<TANewDownloadInputs>()
    private fun enqueueCheck(links: List<TANewDownloadInputs>) {
        scope.launch {
            for (i in links) {
                checkList.emit(i)
            }
        }
    }

    init {
        checkList.onEach {
            it.newDownloadUiChecker.refresh()
        }
            .launchIn(scope)
    }

    var selectionList by mutableStateOf<List<NewDownloadInputsUniqueIdType>>(emptyList())

    fun isSelected(itemId: NewDownloadInputsUniqueIdType): Boolean {
        return itemId in selectionList
    }

    val isTotalSelected by derivedStateOf {
        totalList.all { it.getUniqueId() in selectionList }
    }

    var lastSelectedId by mutableStateOf(null as NewDownloadInputsUniqueIdType?)

    fun setSelect(id: NewDownloadInputsUniqueIdType, selected: Boolean) {
        if (selected) {
            lastSelectedId = id
            if (!selectionList.contains(id)) {
                selectionList = selectionList.plus(id)
            }
        } else {
            selectionList = selectionList.minus(id)
        }
    }

    fun resetSelectionTo(ids: List<NewDownloadInputsUniqueIdType>, boolean: Boolean) {
        selectionList = ids.takeIf { boolean }
            .orEmpty()
    }

    fun selectAll(value: Boolean) {
        selectionList = if (value) {
            filteredList.value.map { it.id }
        } else {
            emptyList()
        }
    }

    fun toggleSelectInside() {
        val list = filteredList.value
        val listIds = list.map { it.id }
        val selection = selectionList.filter {
            it !in listIds
        }
        SelectionUtil.toggleSelectInside(
            selectionList = selection,
            fullSortedList = list,
            getId = {
                it.id
            }
        )?.let {
            selectionList = it
        }
    }

    fun inverseSelection() {
        val list = filteredList.value
        val listIds = list.map { it.id }
        val selection = selectionList.filter {
            it !in listIds
        }
        selectionList = SelectionUtil.invertSelection(
            selectionList = selection,
            all = list,
            getId = {
                it.id
            }
        )
    }

    val canClickAdd by derivedStateOf {
        selectionList.isNotEmpty()
    }
    val queueList = queueManager.queues

    private fun getFolderForItem(
        categorySelectionMode: CategorySelectionMode?,
        allInSameLocation: Boolean,
        url: String,
        fleName: String,
        defaultFolder: String,
    ): String {
        if (allInSameLocation) return defaultFolder
        return when (categorySelectionMode) {
            CategorySelectionMode.Auto -> {
                downloadSystem.categoryManager
                    .getCategoryOf(
                        CategoryItem(
                            url = url,
                            fileName = fleName,
                        )
                    )?.getDownloadPath()
                    ?: defaultFolder
            }

            is CategorySelectionMode.Fixed -> {
                downloadSystem.categoryManager
                    .getCategoryById(categorySelectionMode.categoryId)?.getDownloadPath()
                    ?: defaultFolder
            }

            null -> defaultFolder
        }
    }

    override fun onRequestAddToQueue(queueId: Long?, startQueue: Boolean) {
        requestAddDownloads(queueId, startQueue)
    }

    fun getCategorySelectionMode(): CategorySelectionMode? {
        return when {
            alsoAutoCategorize.value -> CategorySelectionMode.Auto
            else -> selectedCategory.value?.let {
                CategorySelectionMode.Fixed(it.id)
            }
        }
    }

    fun getItemsToAdd(categorySelectionMode: CategorySelectionMode?): List<NewDownloadItemProps> {
        return totalList
            .filter { it.getUniqueId() in selectionList }
            .filter {
                val checker = it.newDownloadUiChecker
                checker.canAdd.value
                        || checker.isDuplicate.value // we add numbered file strategy
            }
            .map {
                NewDownloadItemProps(
                    downloadItem = it.downloadItem.value.copy(
                        folder = Some(
                            getFolderForItem(
                                categorySelectionMode = categorySelectionMode,
                                url = it.credentials.value.link,
                                fleName = it.name.value,
                                defaultFolder = it.folder.value,
                                allInSameLocation = allInSameLocation.value
                            )
                        )
                    ),
                    extraConfig = it.downloadJobConfig.value,
                    onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                    context = EmptyContext,
                )
            }
    }

    private fun saveLocationIfNecessary(folder: String) {
        if (allInSameLocation.value) {
            if (rememberFolderAsDefault.value && isFolderChangedResult.value.isChanged) {
                persistFolder(folder, selectedCategory.value)
            } else {
                addToLastUsedLocations(folder)
            }
        }
    }

    fun requestDownloadAll() {
        val categorySelectionMode = getCategorySelectionMode()
        val itemsToAdd = getItemsToAdd(categorySelectionMode)
        consumeDialog {
            onRequestDownloadMultipleItem(
                items = itemsToAdd,
                categorySelectionMode = categorySelectionMode
            ).invokeOnCompletion {
                saveLocationIfNecessary(folder.value)
            }
            requestClose()
        }
    }

    private fun requestAddDownloads(
        queueId: Long?, startQueue: Boolean,
    ) {
        val categorySelectionMode = getCategorySelectionMode()
        val itemsToAdd = getItemsToAdd(categorySelectionMode)
        consumeDialog {
            onRequestAddMultipleItem(
                items = itemsToAdd,
                queueId = queueId,
                categorySelectionMode = categorySelectionMode
            ).invokeOnCompletion {
                saveLocationIfNecessary(folder.value)
                if (startQueue && queueId != null) {
                    scope.launch {
                        downloadSystem.startQueue(queueId)
                    }
                }
            }
            requestClose()
        }
    }

    fun getIdOf(item: TANewDownloadInputs): Int {
        return item.getUniqueId()
    }

    fun openConfigurableList(
        itemID: NewDownloadInputsUniqueIdType?
    ) {
        currentDownloadConfigurableList.value = itemID?.let { id ->
            totalList.find { getIdOf(it) == id }
        }?.configurableList
    }

    val currentDownloadConfigurableList: MutableStateFlow<List<Configurable<*>>?> = MutableStateFlow(null)

    fun requestClose() {
        onRequestClose()
    }

    private val sharedHistorySnapshot by lazy {
        kotlinx.coroutines.flow.flow {
            emit(try {
                downloadSystem.downloadSyncService.historyRecords()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() })
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    val listStateFlow: Flow<List<NewMultiDownloadState>> = snapshotFlow { totalList }
        .flatMapLatest { downloadInputs ->
            if (downloadInputs.isEmpty()) flowOf(emptyList())
            else combine(
                downloadInputs.map { it.asNewDownloadState() },
            ) {
                it.toList()
            }
        }

    val filteredList = combine(
        listStateFlow,
        filterText,
    ) { list, filterText ->
        val filterText = filterText.trim()
        list.ifThen(filterText.isNotBlank()) {
            filter {
                wildcardMatch(filterText, it.name)
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val selectedTotalSize = combine(
        snapshotFlow { selectionList },
        filteredList,
    ) { selection, list ->
        list.filter { it.id in selection }
            .mapNotNull { it.size }
            .groupBy { it::class }
            .values
            .map {
                it.fold(it.first()) { acc, item ->
                    acc.plus(item)
                }
            }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val isAllFilteredSelected = combine(
        snapshotFlow { selectionList },
        filteredList,
    ) { selection, list ->
        val ids = list.map { it.id }
        ids.all { it in selection }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private fun NewDownloadInputs<*, *, *, *, *>.asNewDownloadState(): Flow<NewMultiDownloadState> {
        val id = this@asNewDownloadState.getUniqueId()
        return combine(
            name,
            credentials,
            newDownloadUiChecker.downloadSize,
            lengthStringFlow,
            newDownloadUiChecker.lastErrorReason,
        ) { name, credentials, downloadSize, lengthString, lastErrorReason ->
            NewMultiDownloadState(
                id = id,
                name = name,
                size = downloadSize,
                sizeString = lengthString,
                link = credentials.link,
                lastErrorReason = lastErrorReason,
            )
        }.combine(sharedHistorySnapshot) { item, history ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                item.copy(inHistory = ir.amirab.downloader.history.DuplicateMatcher.find(item.name, item.link,
                    (item.size as? DownloadSize.Bytes)?.bytes ?: -1, history).isNotEmpty())
            }
        }
    }

}

/**
 * this is used to represent multiple download list table
 */
@Immutable
data class NewMultiDownloadState(
    val id: NewDownloadInputsUniqueIdType,
    val name: String,
    val size: DownloadSize?,
    val sizeString: StringSource,
    val link: String,
    val lastErrorReason: DownloadErrorReason?,
    val inHistory: Boolean = false,
) {
    val displayName: String get() = (if (inHistory) "Possible history match · " else "") + name.ifEmpty { "..." }
}
