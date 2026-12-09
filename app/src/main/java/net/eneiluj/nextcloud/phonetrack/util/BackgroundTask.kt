package net.eneiluj.nextcloud.phonetrack.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The shape of Android's deprecated AsyncTask, run with coroutines: onPreExecute and
 * onPostExecute on the main thread, doInBackground on a background thread.
 *
 * [execute] runs tasks one at a time, in order, as AsyncTask.execute did; [executeInParallel]
 * runs them side by side, as AsyncTask.executeOnExecutor(THREAD_POOL_EXECUTOR) did.
 */
abstract class BackgroundTask<P, R> {

    protected open fun onPreExecute() {}

    protected abstract fun doInBackground(vararg params: P): R

    protected open fun onPostExecute(result: R) {}

    fun execute(vararg params: P): Job = start(serial, params)

    fun executeInParallel(vararg params: P): Job = start(Dispatchers.IO, params)

    private fun start(dispatcher: CoroutineDispatcher, params: Array<out P>): Job = scope.launch {
        onPreExecute()
        val result = withContext(dispatcher) { doInBackground(*params) }
        onPostExecute(result)
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val serial = Dispatchers.IO.limitedParallelism(1)
    }
}
