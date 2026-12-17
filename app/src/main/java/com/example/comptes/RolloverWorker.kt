package com.example.comptes

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

class RolloverWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        Store.rollover(applicationContext)
        return Result.success()
    }
}
