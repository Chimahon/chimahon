package eu.kanade.tachiyomi.ui.reader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import eu.kanade.tachiyomi.databinding.ReaderActivityBinding
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Desktop host leaf for the reader viewers. The Android `ReaderActivity`
 * (excluded from the desktop compilation) is an Activity shell around the
 * real [ReaderViewModel] and the real pager/webtoon viewers; this leaf
 * provides exactly the surface those compiled viewers call, delegating all
 * behaviour to the ViewModel. Page/menu/dialog state remains owned by the
 * ViewModel — this class only forwards viewer callbacks into it.
 */
class ReaderActivity : Activity() {

    companion object {
        @JvmStatic
        fun newIntent(context: Context, mangaId: Long?, chapterId: Long?, page: Int? = null): Intent {
            return Intent().apply {
                setClassName(context.packageName, ReaderActivity::class.java.name)
                putExtra("manga", mangaId ?: -1L)
                putExtra("chapter", chapterId ?: -1L)
                page?.let { putExtra("page", it) }
            }
        }
    }

    lateinit var viewModel: ReaderViewModel

    lateinit var binding: ReaderActivityBinding

    var isScrollingThroughPages: Boolean = false

    var preloadScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun toggleMenu() {
        viewModel.showMenus(!viewModel.state.value.menuVisible)
    }

    fun showMenu() {
        viewModel.showMenus(true)
    }

    fun hideMenu() {
        viewModel.showMenus(false)
    }

    fun onPageSelected(page: ReaderPage, hasExtraPage: Boolean = false) {
        val currentPageText = if (hasExtraPage) {
            val invertDoublePage = (viewModel.state.value.viewer as? PagerViewer)?.config?.invertDoublePages ?: false
            if ((resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR) xor invertDoublePage) {
                "${page.number}-${page.number + 1}"
            } else {
                "${page.number + 1}-${page.number}"
            }
        } else {
            "${page.number}"
        }
        viewModel.onPageSelected(page, currentPageText, hasExtraPage)
        isScrollingThroughPages = false
    }

    fun onPageLongTap(page: ReaderPage, extraPage: ReaderPage? = null) {
        viewModel.openPageDialog(page, extraPage)
    }

    fun requestPreloadChapter(chapter: ReaderChapter) {
        preloadScope.launch {
            runCatching { viewModel.preload(chapter) }
        }
    }

    /** Mirrors the real activity's double-page setup of a newly created pager. */
    fun setUpDoublePages(viewer: PagerViewer) {
        if (viewer.config.autoDoublePages) setDoublePageMode(viewer)
        val savedShift = viewModel.manga?.id?.let { mangaId ->
            getSharedPreferences("reader_prefs", MODE_PRIVATE).getBoolean("shift_doublepage$mangaId", false)
        } ?: false
        viewer.config.shiftDoublePage = viewModel.state.value.lastShiftDoubleState ?: savedShift
    }

    private fun setDoublePageMode(viewer: PagerViewer) {
        viewer.config.doublePages = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        viewModel.setDoublePages(viewer.config.doublePages)
    }

    fun togglePageLayout() {
        val pageLayout = viewModel.readerPreferences.pageLayout()
        if (pageLayout.get() == PagerConfig.PageLayout.AUTOMATIC) {
            (viewModel.state.value.viewer as? PagerViewer)?.config?.let { config ->
                reloadChapters(!config.doublePages, true)
            }
        } else {
            pageLayout.set(1 - pageLayout.get())
        }
    }

    /**
     * Mirrors the real ReaderActivity reload path: update the existing pager's
     * double-page config and re-apply the current chapters. It must not rebuild
     * the viewer, otherwise a preference callback during viewer construction
     * would create viewers forever.
     */
    fun reloadChapters(doublePages: Boolean, force: Boolean = false) {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        val wasDoublePages = viewer.config.doublePages
        viewer.updateShifting()
        if (!force && viewer.config.autoDoublePages) {
            setDoublePageMode(viewer)
        } else {
            viewer.config.doublePages = doublePages
            viewModel.setDoublePages(viewer.config.doublePages)
        }
        if (viewer.config.doublePages && !wasDoublePages) {
            // The current page becomes the first of a pair.
            val pageIndex = (viewModel.state.value.currentPage - 1).coerceAtLeast(0)
            val singlePages = viewModel.state.value.currentChapter?.pages?.take(pageIndex)
                ?.count { it.fullPage || it.isolatedPage } ?: 0
            viewer.config.shiftDoublePage = (pageIndex + singlePages) % 2 != 0
        }
        viewModel.state.value.viewerChapters?.let {
            viewer.setChaptersInternal(it)
        }
    }

    /** E-ink refresh hook on Android; no desktop equivalent. */
    fun onReaderScroll() {
    }

    /** Mirrors the real activity's double-page shift toggle (minus options-menu invalidation). */
    fun shiftDoublePages() {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        viewer.config.let { config ->
            config.shiftDoublePage = !config.shiftDoublePage
            viewModel.manga?.id?.let { mangaId ->
                getSharedPreferences("reader_prefs", MODE_PRIVATE)
                    .edit()
                    .putBoolean("shift_doublepage$mangaId", config.shiftDoublePage)
                    .apply()
            }
            viewModel.state.value.viewerChapters?.let {
                viewer.updateShifting()
                viewer.setChaptersInternal(it)
            }
        }
    }

    fun moveToPageIndex(index: Int) {
        val viewer = viewModel.state.value.viewer ?: return
        val page = viewModel.state.value.currentChapter?.pages?.getOrNull(index) ?: return
        viewer.moveToPage(page)
    }
}
