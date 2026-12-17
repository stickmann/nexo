package app.nexo.vpn.data

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Фоновое обновление подписок: раз в час проверяет, каким подпискам пора обновиться
 * по интервалу провайдера (profile-update-interval, по умолчанию 12 ч), и обновляет их,
 * даже если приложение не открывали.
 */
class SubscriptionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val state = Store.state.value
        if (!state.settings.autoUpdateSubs) return Result.success()
        for (sub in SubscriptionUpdater.due(state.subscriptions)) {
            try {
                SubscriptionUpdater.update(applicationContext, sub)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Следующая попытка — при очередном запуске через час, без частых повторов
                Log.w(TAG, "background update of ${sub.name} failed: ${e.message}")
            }
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "NexoSubs"
        private const val WORK_NAME = "subscription-update"

        /** Включает или выключает фоновое обновление по настройке «Автообновление». */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            if (!Store.state.value.settings.autoUpdateSubs) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<SubscriptionWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
