package androidx.fragment.app

import android.os.Handler
import android.view.ViewGroup
import androidx.fragment.R
import androidx.lifecycle.Lifecycle

/**
 * Desktop fragment host. The stock FragmentManager drives fragments through the
 * Android activity lifecycle and saved state, which do not exist here, so `add`
 * transactions bring the fragment straight to RESUMED inside the container that
 * the AndroidView leaf registered. Other transaction operations are not used by
 * the shared screens and are ignored.
 */
class DesktopFragmentManager(private val activity: FragmentActivity) : FragmentManager() {

    private val host = object : FragmentHostCallback<FragmentActivity>(activity, Handler(), 0) {
        override fun onGetHost() = this@DesktopFragmentManager.activity
    }
    private val containers = mutableMapOf<Int, ViewGroup>()
    private val fragments = mutableListOf<Fragment>()

    init {
        attachController(host, host, null)
    }

    override fun beginTransaction(): FragmentTransaction = Transaction()

    /** Shows the container's fragments again when its screen re-enters composition. */
    fun attachContainer(container: FragmentContainerView) {
        containers[container.id] = container
        fragments.filter { it.mContainerId == container.id }.forEach { container.addView(it.mView) }
    }

    fun detachContainer(container: FragmentContainerView) {
        containers.remove(container.id, container)
        container.removeAllViews()
    }

    private fun start(fragment: Fragment) {
        val container = requireNotNull(containers[fragment.mContainerId]) { "No container for $fragment" }
        fragment.mFragmentManager = this
        fragment.mHost = host
        fragment.mAdded = true
        fragment.mChildFragmentManager.attachController(host, fragment.createFragmentContainer(), fragment)
        fragment.onAttach(activity)
        fragment.performCreate(null)
        fragment.mView = fragment.onCreateView(activity.layoutInflater, container, null)?.also {
            it.setTag(R.id.fragment_container_view_tag, fragment)
            container.addView(it)
            fragment.onViewCreated(it, null)
        }
        fragment.onStart()
        fragment.onResume()
        fragment.mLifecycleRegistry.currentState = Lifecycle.State.RESUMED
        if (fragment.mView != null) fragments += fragment
    }

    private inner class Transaction : FragmentTransaction() {
        override fun commit(): Int {
            mOps.filter { it.mCmd == OP_ADD }.forEach { start(it.mFragment) }
            return -1
        }

        override fun commitAllowingStateLoss(): Int = commit()

        override fun commitNow() {
            commit()
        }

        override fun commitNowAllowingStateLoss() {
            commit()
        }
    }
}
