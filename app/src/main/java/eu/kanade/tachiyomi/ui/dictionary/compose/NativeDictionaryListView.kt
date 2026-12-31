package eu.kanade.tachiyomi.ui.dictionary.compose

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import chimahon.anki.AnkiProfile
import chimahon.diagnostics.LookupProfiler
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Persistent native [RecyclerView] card list modeled after [chimahon.novel.ui.reader.NativeContinuousView]'s
 * single-surface philosophy: mounted ONCE per popup/tab, recycling [NativeGlossaryView] holders in place
 * across consecutive lookups so `document.view.create` is 0 on subsequent taps and Compose `LazyColumn`
 * / `LazyListState` teardown overhead is eliminated.
 */
internal class NativeDictionaryListView(context: Context) : RecyclerView(context) {

    internal data class Callbacks(
        val onAnkiLookup: ((Int, Int?, String?, String?, Boolean) -> Unit)? = null,
        val onRecursiveLookup: ((String, String?, Int?, Float?, Float?, String?) -> Unit)? = null,
        val onTextSelectionActiveChange: ((Boolean) -> Unit)? = null,
        val onSelectionControllerChanged: ((NativeSelectionController?) -> Unit)? = null,
        val onUserScroll: (() -> Unit)? = null,
    )

    private val viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var userScrollEnabled: Boolean = true
    private var activeFrameKey: String? = null
    private var activePlanId: Long = -1L
    private var activeCards: List<NativeTermCard> = emptyList()
    private var activeProfile: AnkiProfile = AnkiProfile.EMPTY
    private var activeMedia: Map<String, String> = emptyMap()
    private var activeExistingExpressions: Set<String> = emptySet()
    private var activePendingAnkiExpressions: Set<String> = emptySet()
    private var activeCardStates: MutableMap<Int, NativeCardUiState>? = null
    private var activeAudioEnabled: Boolean = true
    private var activeAutoplay: Boolean = false
    private var activeAccentArgb: Int = 0xFF000000.toInt()
    private var activeOnBgArgb: Int = 0xFF000000.toInt()
    private var activeRecursiveSelection: NativeRecursiveSelection? = null
    private var callbacks: Callbacks = Callbacks()
    private val activeSelectionCardIndices = HashSet<Int>()
    private val scrollPositions = HashMap<String, Pair<Int, Int>>()
    private var autoplayedFrameKey: String? = null

    private val linearLayoutManager = object : LinearLayoutManager(context, VERTICAL, false) {
        override fun canScrollVertically(): Boolean = userScrollEnabled && super.canScrollVertically()
    }

    private val cardAdapter = CardAdapter()

    init {
        layoutManager = linearLayoutManager
        adapter = cardAdapter
        itemAnimator = null
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        setItemViewCacheSize(2)
        addOnScrollListener(object : OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == SCROLL_STATE_DRAGGING) {
                    callbacks.onUserScroll?.invoke()
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateAllVisibleChildBounds()
            }
        })
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        updateAllVisibleChildBounds()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAllRowJobs()
    }

    fun release() {
        cancelAllRowJobs()
        viewScope.cancel()
    }

    private fun cancelAllRowJobs() {
        for (i in 0 until childCount) {
            (getChildAt(i) as? NativeCardRowView)?.cancelPendingWork()
        }
    }

    fun setUserScrollEnabled(enabled: Boolean) {
        userScrollEnabled = enabled
    }

    fun setContentPaddingPx(left: Int, top: Int, right: Int, bottom: Int) {
        if (paddingLeft != left || paddingTop != top || paddingRight != right || paddingBottom != bottom) {
            setPadding(left, top, right, bottom)
        }
    }

    fun resetScrollToTop() {
        if (activeCards.isNotEmpty()) {
            linearLayoutManager.scrollToPositionWithOffset(0, 0)
        }
    }

    fun bindPlan(
        frameKey: String,
        plan: RenderPlan,
        profile: AnkiProfile,
        media: Map<String, String>,
        existingExpressions: Set<String>,
        pendingAnkiExpressions: Set<String>,
        cardStates: MutableMap<Int, NativeCardUiState>?,
        audioEnabled: Boolean,
        autoplay: Boolean,
        accent: Color,
        onBg: Color,
        recursiveSelection: NativeRecursiveSelection?,
        callbacks: Callbacks,
    ) {
        val prevFrameKey = activeFrameKey
        val prevPlanId = activePlanId
        val prevCards = activeCards

        this.activeProfile = profile
        this.activeMedia = media
        this.activeExistingExpressions = existingExpressions
        this.activePendingAnkiExpressions = pendingAnkiExpressions
        this.activeCardStates = cardStates
        this.activeAudioEnabled = audioEnabled
        this.activeAutoplay = autoplay
        this.activeAccentArgb = accent.toArgb()
        this.activeOnBgArgb = onBg.toArgb()
        this.activeRecursiveSelection = recursiveSelection
        this.callbacks = callbacks

        val newCards = plan.nativeCards
        val newPlanId = plan.profilingPlanId

        // Case 1: Exact same frame + plan + card list — only patch dynamic state (media / Anki).
        if (prevFrameKey == frameKey && prevPlanId == newPlanId && prevCards.size == newCards.size &&
            (prevCards.isEmpty() || prevCards[0] === newCards[0])
        ) {
            updateVisibleDynamicState()
            return
        }

        // Case 2: Same lookup frame expanding from partial (Card 0) -> full (Cards 0..N).
        // Keep Card 0's ViewHolder 100% untouched (zero rebind, zero redraw!).
        if (prevFrameKey == frameKey && prevPlanId == newPlanId &&
            prevCards.isNotEmpty() && newCards.size > prevCards.size && prevCards[0] === newCards[0]
        ) {
            val oldSize = prevCards.size
            activeCards = newCards
            cardAdapter.notifyItemRangeInserted(oldSize, newCards.size - oldSize)
            return
        }

        // Case 3: New lookup frame (or width/profile rebuild of current frame).
        if (prevFrameKey != null && prevFrameKey != frameKey) {
            saveScrollPosition(prevFrameKey)
            clearSelectionState()
        }

        val oldSize = activeCards.size
        activeFrameKey = frameKey
        activePlanId = newPlanId
        activeCards = newCards

        // Fast-path synchronous in-place rebind of attached Card 0 ViewHolder (0 view creates!).
        val holder0 = if (newCards.isNotEmpty()) findViewHolderForAdapterPosition(0) as? CardViewHolder else null
        if (holder0 != null && oldSize > 0) {
            holder0.row.bind(newCards[0], isAutoplayAllowed = shouldAutoplayCard0(frameKey))
            when {
                newCards.size > oldSize -> cardAdapter.notifyItemRangeInserted(oldSize, newCards.size - oldSize)
                newCards.size < oldSize -> cardAdapter.notifyItemRangeRemoved(newCards.size, oldSize - newCards.size)
            }
            if (oldSize > 1 && newCards.size > 1) {
                cardAdapter.notifyItemRangeChanged(1, minOf(oldSize, newCards.size) - 1)
            }
        } else {
            cardAdapter.notifyDataSetChanged()
        }

        if (prevFrameKey != frameKey) {
            val saved = scrollPositions[frameKey]
            if (saved != null) {
                linearLayoutManager.scrollToPositionWithOffset(saved.first, saved.second)
            } else {
                linearLayoutManager.scrollToPositionWithOffset(0, 0)
            }
        }
        updateAllVisibleChildBounds()
    }

    /**
     * Zero-hop bind path invoked directly from the lookup worker on `Dispatchers.Main.immediate`.
     * Preserves already-arrived media/Anki state when expanding partial -> full for the same frame,
     * and resets dynamic state cleanly when switching to a new frame.
     */
    fun bindPlanDirect(
        frameKey: String,
        plan: RenderPlan,
        profile: AnkiProfile,
        cardStates: MutableMap<Int, NativeCardUiState>?,
        audioEnabled: Boolean,
        autoplay: Boolean,
        accent: Color,
        onBg: Color,
        recursiveSelection: NativeRecursiveSelection?,
        callbacks: Callbacks,
    ) {
        val sameFrame = activeFrameKey == frameKey
        bindPlan(
            frameKey = frameKey,
            plan = plan,
            profile = profile,
            media = if (sameFrame) activeMedia else emptyMap(),
            existingExpressions = if (sameFrame) activeExistingExpressions else emptySet(),
            pendingAnkiExpressions = if (sameFrame) activePendingAnkiExpressions else emptySet(),
            cardStates = cardStates,
            audioEnabled = audioEnabled,
            autoplay = autoplay,
            accent = accent,
            onBg = onBg,
            recursiveSelection = recursiveSelection,
            callbacks = callbacks,
        )
    }

    fun updateDynamicState(
        media: Map<String, String>,
        existingExpressions: Set<String>,
        pendingAnkiExpressions: Set<String>,
    ) {
        val mediaChanged = activeMedia !== media
        val ankiChanged = activeExistingExpressions != existingExpressions ||
            activePendingAnkiExpressions != pendingAnkiExpressions
        if (!mediaChanged && !ankiChanged) return
        activeMedia = media
        activeExistingExpressions = existingExpressions
        activePendingAnkiExpressions = pendingAnkiExpressions
        updateVisibleDynamicState()
    }

    fun scrollByPage(direction: Int, stepPercent: Int, instant: Boolean) {
        val viewportH = height
        if (viewportH <= 0) return
        val pct = stepPercent.coerceIn(50, 100)
        val overlap = (viewportH * (1f - pct / 100f)).roundToInt()
        val step = viewportH - overlap
        if (step <= 0) return
        val dy = step * direction
        if (instant) {
            scrollBy(0, dy)
        } else {
            smoothScrollBy(0, dy)
        }
    }

    fun navigateEntry(delta: Int, instant: Boolean) {
        val count = activeCards.size
        if (count <= 0) return
        var current = linearLayoutManager.findFirstVisibleItemPosition().coerceAtLeast(0)
        var closest = Int.MAX_VALUE
        for (i in 0 until childCount) {
            val child = getChildAt(i) ?: continue
            val pos = getChildAdapterPosition(child)
            if (pos == NO_POSITION) continue
            val dist = abs(child.top - paddingTop)
            if (dist < closest) {
                closest = dist
                current = pos
            }
        }
        val target = (current + delta).coerceIn(0, count - 1)
        if (instant) {
            linearLayoutManager.scrollToPositionWithOffset(target, 0)
        } else {
            smoothScrollToPosition(target)
        }
    }

    private fun shouldAutoplayCard0(frameKey: String): Boolean {
        if (!activeAutoplay || !activeAudioEnabled) return false
        if (autoplayedFrameKey == frameKey) return false
        autoplayedFrameKey = frameKey
        return true
    }

    private fun saveScrollPosition(frameKey: String) {
        val first = linearLayoutManager.findFirstVisibleItemPosition()
        if (first >= 0) {
            val top = linearLayoutManager.findViewByPosition(first)?.top?.minus(paddingTop) ?: 0
            scrollPositions[frameKey] = first to top
        }
    }

    private fun clearSelectionState() {
        if (activeSelectionCardIndices.isNotEmpty()) {
            activeSelectionCardIndices.clear()
            callbacks.onTextSelectionActiveChange?.invoke(false)
        }
        callbacks.onSelectionControllerChanged?.invoke(null)
    }

    private fun updateVisibleDynamicState() {
        for (i in 0 until childCount) {
            val row = getChildAt(i) as? NativeCardRowView ?: continue
            row.updateDynamicState(activeMedia, activeExistingExpressions, activePendingAnkiExpressions)
        }
    }

    private fun updateAllVisibleChildBounds() {
        val viewTop = paddingTop
        val viewBottom = (height - paddingBottom).coerceAtLeast(viewTop)
        for (i in 0 until childCount) {
            val row = getChildAt(i) as? NativeCardRowView ?: continue
            val visTop = (viewTop - row.top).coerceAtLeast(0)
            val visBottom = (viewBottom - row.top).coerceAtMost(row.height)
            row.updateVisibleBounds(0, visTop, row.width, visBottom)
        }
    }

    private inner class CardViewHolder(val row: NativeCardRowView) : ViewHolder(row)

    private inner class CardAdapter : Adapter<CardViewHolder>() {
        override fun getItemCount(): Int = activeCards.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardViewHolder {
            val row = NativeCardRowView(parent.context)
            row.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            return CardViewHolder(row)
        }

        override fun onBindViewHolder(holder: CardViewHolder, position: Int) {
            val card = activeCards.getOrNull(position) ?: return
            val allowAutoplay = position == 0 && activeFrameKey?.let(::shouldAutoplayCard0) == true
            holder.row.bind(card, isAutoplayAllowed = allowAutoplay)
        }

        override fun onViewRecycled(holder: CardViewHolder) {
            holder.row.cancelPendingWork()
        }
    }

    /**
     * Recycled row owning one persistent [NativeGlossaryView], pooled inline [ImageView]s, and
     * native top-right Anki/Audio action icons.
     */
    private inner class NativeCardRowView(context: Context) : FrameLayout(context) {
        private val glossaryView = NativeGlossaryView(context)
        private val imageViews = ArrayList<ImageView>()
        private val imageDisposables = ArrayList<Disposable?>()
        private val imageUris = ArrayList<String?>()
        private val actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        private val ankiAddBtn = PopupVectorIconView(context, PopupVectorIconView.Kind.ADD)
        private val ankiOpenBtn = PopupVectorIconView(context, PopupVectorIconView.Kind.OPEN)
        private val audioBtn = PopupVectorIconView(context, PopupVectorIconView.Kind.AUDIO)

        private var boundModel: NativeTermCard? = null
        private var currentDoc: NativeGlossaryDocument? = null
        private var readyDocs: Map<List<StructuredNode>, NativeGlossaryDocument> = emptyMap()
        private var openGroups: Set<Int> = emptySet()
        private var processDetails: Boolean = false
        private var selectedDict: String? = null
        private var selectedText: String? = null
        private var detailsState: Map<Int, Set<Int>> = emptyMap()
        private val detailsCache = ConcurrentHashMap<Pair<Int, Set<Int>>, NativeGlossaryDocument>()
        private var rebuildJob: Job? = null
        private var audioJob: Job? = null
        private var audioPlaying = false
        private var audioError = false

        init {
            addView(glossaryView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            actionBar.addView(ankiAddBtn)
            actionBar.addView(ankiOpenBtn)
            actionBar.addView(audioBtn)
            addView(actionBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        }

        fun cancelPendingWork() {
            rebuildJob?.cancel()
            rebuildJob = null
            audioJob?.cancel()
            audioJob = null
            audioPlaying = false
            audioError = false
            for (i in imageDisposables.indices) {
                imageDisposables[i]?.dispose()
                imageDisposables[i] = null
            }
        }

        fun updateVisibleBounds(left: Int, top: Int, right: Int, bottom: Int) {
            glossaryView.updateVisibleBounds(left, top, right, bottom)
        }

        fun bind(model: NativeTermCard, isAutoplayAllowed: Boolean) {
            val isSameModel = boundModel === model
            if (!isSameModel) {
                cancelPendingWork()
                detailsCache.clear()
                boundModel = model
                val persisted = activeCardStates?.get(model.index)
                openGroups = persisted?.open ?: model.initiallyOpen
                processDetails = persisted?.processDetails ?: model.initialDetails
                selectedDict = persisted?.selected
                selectedText = null
                detailsState = persisted?.detailsState ?: emptyMap()
                readyDocs = model.documents

                if (persisted == null) {
                    applyDocument(model, model.initial)
                } else {
                    // Show initial immediately while restoring persisted expanded groups off-main.
                    applyDocument(model, model.initial)
                    scheduleReassemble(model)
                }

                if (isAutoplayAllowed && activeAudioEnabled && !model.chromeStyle.audioBtnHidden) {
                    val expr = model.card.expression
                    val reading = model.card.reading
                    audioJob = viewScope.launch {
                        val url = WordAudioPlayer.findAudio(expr, reading)
                        if (url != null) WordAudioPlayer.playUrl(url)
                    }
                }
            } else {
                currentDoc?.let { bindImages(it, model.card.expression, activeMedia) }
            }
            configureActionBar(model)
            updateActionStates(model, activeExistingExpressions, activePendingAnkiExpressions)
        }

        fun updateDynamicState(
            media: Map<String, String>,
            existingExpressions: Set<String>,
            pendingAnkiExpressions: Set<String>,
        ) {
            val model = boundModel ?: return
            currentDoc?.let { doc ->
                if (doc.images.isNotEmpty()) {
                    bindImages(doc, model.card.expression, media)
                }
            }
            updateActionStates(model, existingExpressions, pendingAnkiExpressions)
        }

        private fun applyDocument(model: NativeTermCard, doc: NativeGlossaryDocument) {
            currentDoc = doc
            val lp = glossaryView.layoutParams
            if (lp.width != doc.width || lp.height != doc.height) {
                lp.width = doc.width
                lp.height = doc.height
                glossaryView.layoutParams = lp
            }
            glossaryView.bind(
                value = doc,
                name = model.card.expression,
                onLookup = { text ->
                    callbacks.onRecursiveLookup?.invoke(text, null, null, null, null, "term")
                },
                onToggle = { node -> handleAction(model, node) },
                onLongAction = { node -> handleLongAction(model, node) },
                onKanjiLookup = { text ->
                    callbacks.onRecursiveLookup?.invoke(text, null, null, null, null, "kanji")
                },
                onRecursiveLookup = { hit ->
                    hit.lookup?.let { text ->
                        callbacks.onRecursiveLookup?.invoke(
                            text,
                            hit.sentence,
                            hit.sentenceOffset,
                            hit.tapX,
                            hit.tapY,
                            if (hit.kanji) "kanji" else "term",
                        )
                    }
                },
                selection = activeRecursiveSelection,
                onDetails = { details -> handleDetails(model, details) },
                onTextSelectionChanged = { text ->
                    selectedText = text
                    val active = !text.isNullOrEmpty()
                    if (active) activeSelectionCardIndices.add(model.index)
                    else activeSelectionCardIndices.remove(model.index)
                    callbacks.onTextSelectionActiveChange?.invoke(activeSelectionCardIndices.isNotEmpty())
                },
                onSelectionControllerChanged = callbacks.onSelectionControllerChanged,
            )
            bindImages(doc, model.card.expression, activeMedia)
        }

        private fun bindImages(doc: NativeGlossaryDocument, dictionary: String, media: Map<String, String>) {
            val needed = doc.images.size
            // Ensure pool has enough ImageViews.
            while (imageViews.size < needed) {
                val iv = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_XY
                }
                imageViews.add(iv)
                imageDisposables.add(null)
                imageUris.add(null)
                // Insert above glossaryView, below actionBar.
                val insertIndex = (childCount - 1).coerceAtLeast(1)
                addView(iv, insertIndex, LayoutParams(0, 0, Gravity.TOP or Gravity.START))
            }
            // Hide surplus pooled ImageViews.
            for (i in needed until imageViews.size) {
                val iv = imageViews[i]
                if (iv.visibility != View.GONE) {
                    iv.visibility = View.GONE
                    imageDisposables[i]?.dispose()
                    imageDisposables[i] = null
                    imageUris[i] = null
                    iv.setImageDrawable(null)
                }
            }
            // Position and load needed ImageViews.
            for (i in 0 until needed) {
                val img = doc.images[i]
                val iv = imageViews[i]
                val lp = iv.layoutParams as LayoutParams
                if (lp.width != img.width || lp.height != img.height || lp.leftMargin != img.x || lp.topMargin != img.y) {
                    lp.width = img.width
                    lp.height = img.height
                    lp.leftMargin = img.x
                    lp.topMargin = img.y
                    iv.layoutParams = lp
                }
                if (iv.visibility != View.VISIBLE) iv.visibility = View.VISIBLE

                val props = img.source.attributes.properties
                if (props["appearance"] == "monochrome") {
                    val tint = parseNativeCssColor(props["dc-current-color"]) ?: doc.style.color.toArgb()
                    iv.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
                } else {
                    iv.colorFilter = null
                }

                val uri = resolveMediaUri2(props["cardDictionary"] ?: dictionary, props["path"].orEmpty(), media)
                if (imageUris[i] != uri) {
                    imageDisposables[i]?.dispose()
                    imageUris[i] = uri
                    if (uri.isNullOrEmpty()) {
                        iv.setImageDrawable(null)
                        imageDisposables[i] = null
                    } else {
                        val req = ImageRequest.Builder(context)
                            .data(uri)
                            .size(img.width.coerceAtLeast(1), img.height.coerceAtLeast(1))
                            .target(
                                onSuccess = { result ->
                                    iv.setImageDrawable(result.asDrawable(context.resources))
                                },
                            )
                            .build()
                        imageDisposables[i] = context.imageLoader.enqueue(req)
                    }
                }
            }
        }

        private fun configureActionBar(model: NativeTermCard) {
            val chromeStyle = model.chromeStyle
            val headHeightPx = model.documents[model.pieces.first().nodes]?.height ?: 0
            if (chromeStyle.iconGroupHidden || headHeightPx <= 0) {
                actionBar.visibility = View.GONE
                return
            }
            actionBar.visibility = View.VISIBLE
            val density = resources.displayMetrics.density
            val btnSizePx = ((chromeStyle.actionBtnSizeDp ?: 28f) * density).roundToInt().coerceAtLeast(1)
            val iconSizePx = ((chromeStyle.actionIconSizeDp ?: 20f) * density).roundToInt().coerceAtLeast(1)
            val gapPx = ((chromeStyle.iconGroupGapDp ?: 2f) * density).roundToInt().coerceAtLeast(0)
            val topOffsetDp = if (model.index == 0) {
                chromeStyle.entryPadTopDp ?: 10f
            } else {
                (chromeStyle.entrySepMarginTopDp ?: 2f) + (chromeStyle.entrySepWidthDp ?: 2f) + (chromeStyle.entrySepPadTopDp ?: 10f)
            }
            val topMarginPx = (topOffsetDp * density).roundToInt() + ((headHeightPx - btnSizePx) / 2).coerceAtLeast(0)
            val barLp = actionBar.layoutParams as LayoutParams
            if (barLp.topMargin != topMarginPx) {
                barLp.topMargin = topMarginPx
                actionBar.layoutParams = barLp
            }

            fun setupBtn(btn: PopupVectorIconView, endGap: Int) {
                val lp = (btn.layoutParams as? LinearLayout.LayoutParams)
                    ?: LinearLayout.LayoutParams(btnSizePx, btnSizePx)
                if (lp.width != btnSizePx || lp.height != btnSizePx || lp.marginEnd != endGap) {
                    lp.width = btnSizePx
                    lp.height = btnSizePx
                    lp.marginEnd = endGap
                    btn.layoutParams = lp
                }
                btn.iconSizePx = iconSizePx.toFloat()
            }

            setupBtn(ankiAddBtn, gapPx)
            setupBtn(ankiOpenBtn, gapPx)
            setupBtn(audioBtn, 0)

            ankiAddBtn.setOnClickListener {
                val m = boundModel ?: return@setOnClickListener
                if (m.card.expression in activePendingAnkiExpressions) return@setOnClickListener
                callbacks.onAnkiLookup?.invoke(m.card.resultIndex, null, selectedDict, selectedText, false)
            }
            ankiOpenBtn.setOnClickListener {
                val m = boundModel ?: return@setOnClickListener
                callbacks.onAnkiLookup?.invoke(m.card.resultIndex, null, selectedDict, selectedText, true)
            }
            audioBtn.setOnClickListener {
                val m = boundModel ?: return@setOnClickListener
                playWordAudio(m, sourceId = null)
            }
            audioBtn.setOnLongClickListener {
                val m = boundModel ?: return@setOnLongClickListener false
                showAudioSourceMenu(it, m)
                true
            }
        }

        private fun updateActionStates(
            model: NativeTermCard,
            existingExpressions: Set<String>,
            pendingAnkiExpressions: Set<String>,
        ) {
            val chromeStyle = model.chromeStyle
            val expr = model.card.expression
            val alreadyAdded = expr in existingExpressions
            val pending = expr in pendingAnkiExpressions
            val baseColor = chromeStyle.actionBtnColor?.toArgb() ?: activeOnBgArgb
            val restingColor = if (chromeStyle.actionBtnColor != null) {
                baseColor
            } else if (model.layout.eInk) {
                activeOnBgArgb
            } else {
                (activeOnBgArgb and 0x00FFFFFF) or 0x99000000.toInt()
            }

            val hasAnki = activeProfile.ankiEnabled && callbacks.onAnkiLookup != null
            val showAdd = hasAnki && !chromeStyle.ankiAddHidden && (!alreadyAdded || activeProfile.ankiDupAction != "prevent")
            ankiAddBtn.visibility = if (showAdd) View.VISIBLE else View.GONE
            if (showAdd) {
                ankiAddBtn.kind = if (alreadyAdded) PopupVectorIconView.Kind.CHECK else PopupVectorIconView.Kind.ADD
                ankiAddBtn.tintColor = if (alreadyAdded && !model.layout.eInk) 0xFF4CAF50.toInt() else restingColor
                ankiAddBtn.alpha = if (pending) 0.45f else 1f
                ankiAddBtn.isEnabled = !pending
            }

            val showOpen = hasAnki && alreadyAdded && !chromeStyle.ankiOpenHidden
            ankiOpenBtn.visibility = if (showOpen) View.VISIBLE else View.GONE
            if (showOpen) {
                ankiOpenBtn.tintColor = restingColor
            }

            val showAudio = activeAudioEnabled && !chromeStyle.audioBtnHidden
            audioBtn.visibility = if (showAudio) View.VISIBLE else View.GONE
            if (showAudio) {
                audioBtn.tintColor = when {
                    audioError && !model.layout.eInk -> 0xFFE57373.toInt()
                    audioPlaying -> activeAccentArgb
                    else -> restingColor
                }
            }
        }

        private fun playWordAudio(model: NativeTermCard, sourceId: String?) {
            audioJob?.cancel()
            val expr = model.card.expression
            val reading = model.card.reading
            audioJob = viewScope.launch {
                audioPlaying = true
                audioError = false
                updateActionStates(model, activeExistingExpressions, activePendingAnkiExpressions)
                try {
                    val url = WordAudioPlayer.findAudio(expr, reading, sourceId)
                    audioError = url == null || !WordAudioPlayer.playUrlAndAwait(url)
                } finally {
                    audioPlaying = false
                    if (boundModel === model) {
                        updateActionStates(model, activeExistingExpressions, activePendingAnkiExpressions)
                        if (audioError) {
                            delay(1000L)
                            audioError = false
                            if (boundModel === model) {
                                updateActionStates(model, activeExistingExpressions, activePendingAnkiExpressions)
                            }
                        }
                    }
                }
            }
        }

        private fun showAudioSourceMenu(anchor: View, model: NativeTermCard) {
            val sources = WordAudioPlayer.availableSources()
            val menu = PopupMenu(context, anchor)
            if (sources.isEmpty()) {
                menu.menu.add("No audio sources enabled").isEnabled = false
            } else {
                sources.forEachIndexed { idx, source ->
                    menu.menu.add(0, idx, idx, source.name)
                }
                menu.setOnMenuItemClickListener { item ->
                    sources.getOrNull(item.itemId)?.let { playWordAudio(model, it.id) }
                    true
                }
            }
            menu.show()
        }

        private fun persistState(model: NativeTermCard) {
            val store = activeCardStates ?: return
            if (openGroups == model.initiallyOpen && processDetails == model.initialDetails && selectedDict == null && detailsState.isEmpty()) {
                store.remove(model.index)
            } else {
                store[model.index] = NativeCardUiState(openGroups, processDetails, selectedDict, detailsState)
            }
        }

        private fun initialOpenDetails(model: NativeTermCard, pieceIndex: Int): Set<Int> {
            val piece = model.pieces.getOrNull(pieceIndex) ?: return emptySet()
            val source = readyDocs[piece.nodes] ?: model.documents[piece.nodes] ?: return emptySet()
            return source.details.filter { it.open }.mapTo(HashSet()) { it.index }
        }

        private fun handleAction(model: NativeTermCard, node: StructuredNode.Element) {
            val action = node.attributes.properties["cardAction"].orEmpty()
            if (action == "process") {
                processDetails = !processDetails
                persistState(model)
                scheduleReassemble(model)
            } else if (action.startsWith("group:")) {
                val group = action.substringAfter(':').toIntOrNull() ?: return
                openGroups = if (group in openGroups) openGroups - group else openGroups + group
                persistState(model)
                scheduleReassemble(model)
            }
        }

        private fun handleLongAction(model: NativeTermCard, node: StructuredNode.Element) {
            val group = node.attributes.properties["cardAction"]?.removePrefix("group:")?.toIntOrNull() ?: return
            val name = model.card.dictGroups.getOrNull(group)?.dictName ?: return
            selectedDict = if (selectedDict == name) null else name
            persistState(model)
            scheduleReassemble(model)
        }

        private fun handleDetails(model: NativeTermCard, details: NativeGlossaryDetails) {
            val pieceIndex = details.pieceIndex
            if (pieceIndex < 0) return
            val baseline = initialOpenDetails(model, pieceIndex)
            val current = detailsState[pieceIndex] ?: baseline
            val nextSet = if (details.index in current) current - details.index else current + details.index
            detailsState = if (nextSet == baseline) detailsState - pieceIndex else detailsState + (pieceIndex to nextSet)
            persistState(model)
            scheduleReassemble(model)
        }

        private fun scheduleReassemble(model: NativeTermCard) {
            val snapshot = readyDocs
            val wantedOpen = openGroups
            val wantedProcess = processDetails
            val wantedSelection = selectedDict
            val wantedDetails = detailsState
            rebuildJob?.cancel()
            rebuildJob = viewScope.launch {
                try {
                    val (updatedReady, updatedDoc) = withContext(glossaryPreparationDispatcher) {
                        val caller = currentCoroutineContext()
                        val preparedDocuments = IdentityHashMap<List<StructuredNode>, NativeGlossaryDocument>().apply {
                            putAll(snapshot)
                        }
                        val missing = ArrayList<NativeCardPiece>()
                        for (part in model.pieces) {
                            if (!part.visible(wantedOpen, wantedProcess) || preparedDocuments.containsKey(part.nodes)) {
                                continue
                            }
                            val prebuilt = part.prebuilt
                            if (prebuilt != null) {
                                preparedDocuments[part.nodes] = prebuilt
                            } else {
                                missing.add(part)
                            }
                        }
                        if (missing.isNotEmpty()) {
                            NativeCoreCompiler(
                                model.layout.density, model.layout.direction, model.layout.resolver,
                                model.layout.secondary, model.layout.border, fontFiles = model.layout.fontFiles,
                                language = model.layout.language, compactGlossary = model.layout.compactGlossary,
                                defaultFontFamily = model.layout.defaultFontFamily, eInkMode = model.layout.eInk,
                            ).use { core ->
                                val prepared = core.prepareBatch(
                                    missing.map {
                                        NativeDrawingInput(
                                            nativeCoreRaw(it.nodes), it.css.nativeSourceCss,
                                            it.width, it.nodes, it.css, it.definitionIndex, it.dictionary,
                                        )
                                    },
                                    model.layout.style,
                                    dark = model.appearance.isDark,
                                    checkCancellation = { caller.ensureActive() },
                                )
                                missing.forEachIndexed { i, part -> preparedDocuments[part.nodes] = prepared[i] }
                            }
                        }
                        val detailsDocuments = HashMap<Int, NativeGlossaryDocument>()
                        for ((pieceIndex, openSet) in wantedDetails) {
                            val piece = model.pieces.getOrNull(pieceIndex) ?: continue
                            val key = pieceIndex to openSet
                            detailsCache[key]?.let { detailsDocuments[pieceIndex] = it; continue }
                            NativeCoreCompiler(
                                model.layout.density, model.layout.direction, model.layout.resolver,
                                model.layout.secondary, model.layout.border, fontFiles = model.layout.fontFiles,
                                language = model.layout.language, compactGlossary = model.layout.compactGlossary,
                                openDetails = openSet.sorted().toIntArray(),
                                defaultFontFamily = model.layout.defaultFontFamily, eInkMode = model.layout.eInk,
                            ).use { core ->
                                val prepared = core.prepareBatch(
                                    listOf(
                                        NativeDrawingInput(
                                            nativeCoreRaw(piece.nodes), piece.css.nativeSourceCss,
                                            piece.width, piece.nodes, piece.css, piece.definitionIndex, piece.dictionary,
                                        ),
                                    ),
                                    model.layout.style,
                                    dark = model.appearance.isDark,
                                    checkCancellation = { caller.ensureActive() },
                                ).single()
                                detailsCache[key] = prepared
                                detailsDocuments[pieceIndex] = prepared
                            }
                        }
                        preparedDocuments to model.assemble(
                            preparedDocuments, wantedOpen, wantedProcess, wantedSelection, detailsDocuments,
                        )
                    }
                    if (boundModel !== model) return@launch
                    readyDocs = updatedReady
                    applyDocument(model, updatedDoc)
                    updateAllVisibleChildBounds()
                } catch (e: CancellationException) {
                    throw e
                }
            }
        }
    }
}

private fun parseNativeCssColor(value: String?): Int? {
    if (value == null || value.length != 9 || value[0] != '#') return null
    val hex = value.substring(1).toLongOrNull(16) ?: return null
    val r = ((hex shr 24) and 0xFF).toInt()
    val g = ((hex shr 16) and 0xFF).toInt()
    val b = ((hex shr 8) and 0xFF).toInt()
    val a = (hex and 0xFF).toInt()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * Lightweight native Canvas icon button matching Material Outlined Add / Check / MenuBook / VolumeUp
 * with zero Compose or XML drawable inflation overhead.
 */
private class PopupVectorIconView(
    context: Context,
    initialKind: Kind,
) : View(context) {
    enum class Kind { ADD, CHECK, OPEN, AUDIO }

    var kind: Kind = initialKind
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var tintColor: Int = 0xFF000000.toInt()
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var iconSizePx: Float = 20f * context.resources.displayMetrics.density
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val arcRect = RectF()

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = iconSizePx.coerceAtMost(minOf(width, height).toFloat())
        if (size <= 0f) return
        val s = size / 24f
        val ox = (width - size) * 0.5f
        val oy = (height - size) * 0.5f

        strokePaint.color = tintColor
        strokePaint.strokeWidth = 2f * s
        fillPaint.color = tintColor

        canvas.save()
        canvas.translate(ox, oy)
        when (kind) {
            Kind.ADD -> {
                canvas.drawLine(12f * s, 5f * s, 12f * s, 19f * s, strokePaint)
                canvas.drawLine(5f * s, 12f * s, 19f * s, 12f * s, strokePaint)
            }
            Kind.CHECK -> {
                path.reset()
                path.moveTo(4.5f * s, 12.5f * s)
                path.lineTo(9.5f * s, 17.5f * s)
                path.lineTo(19.5f * s, 7f * s)
                canvas.drawPath(path, strokePaint)
            }
            Kind.OPEN -> {
                // Outlined open book (MenuBook)
                path.reset()
                path.moveTo(3f * s, 6f * s)
                path.quadTo(7.5f * s, 5f * s, 12f * s, 7.5f * s)
                path.quadTo(16.5f * s, 5f * s, 21f * s, 6f * s)
                path.lineTo(21f * s, 18.5f * s)
                path.quadTo(16.5f * s, 17.5f * s, 12f * s, 19.5f * s)
                path.quadTo(7.5f * s, 17.5f * s, 3f * s, 18.5f * s)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(12f * s, 7.5f * s, 12f * s, 19.5f * s, strokePaint)
            }
            Kind.AUDIO -> {
                // Outlined speaker + 2 sound waves (VolumeUp)
                path.reset()
                path.moveTo(3f * s, 9.5f * s)
                path.lineTo(7f * s, 9.5f * s)
                path.lineTo(12f * s, 5f * s)
                path.lineTo(12f * s, 19f * s)
                path.lineTo(7f * s, 14.5f * s)
                path.lineTo(3f * s, 14.5f * s)
                path.close()
                canvas.drawPath(path, strokePaint)
                arcRect.set(11.5f * s, 8.2f * s, 17.5f * s, 15.8f * s)
                canvas.drawArc(arcRect, -48f, 96f, false, strokePaint)
                arcRect.set(11.5f * s, 5f * s, 21f * s, 19f * s)
                canvas.drawArc(arcRect, -50f, 100f, false, strokePaint)
            }
        }
        canvas.restore()
    }
}
