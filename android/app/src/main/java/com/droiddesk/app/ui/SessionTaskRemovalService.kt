package com.droiddesk.app.ui

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * 监听应用任务从最近任务列表中移除。
 *
 * Android 的 onTaskRemoved() 属于 Service，不属于 Activity。
 * 收到回调后通知仍存活的会话页面执行正常断开和输入状态清理。
 */
class SessionTaskRemovalService : Service() {

    companion object {
        const val ACTION_TASK_REMOVED =
            "com.droiddesk.app.action.SESSION_TASK_REMOVED"
        private const val TAG = "RdpTaskRemoval"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "task removed from Recents")
        sendBroadcast(
            Intent(ACTION_TASK_REMOVED).setPackage(packageName)
        )
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }
}
