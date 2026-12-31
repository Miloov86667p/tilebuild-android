package com.obekt.tracker

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Фоновое обновление виджета раз в 15 минут (надёжнее будильника: переживает сон и перезагрузку). */
class WidgetWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        return try {
            if (TeamWidget.ids(applicationContext).isNotEmpty()) TeamWidget.update(applicationContext)
            Result.success()
        } catch (e: Throwable) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(ctx: Context) {
            try {
                val req = PeriodicWorkRequestBuilder<WidgetWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(ctx.applicationContext)
                    .enqueueUniquePeriodicWork("tb_widget", ExistingPeriodicWorkPolicy.KEEP, req)
            } catch (e: Throwable) {}
        }

        fun cancel(ctx: Context) {
            try { WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork("tb_widget") } catch (e: Throwable) {}
        }
    }
}
