package app.mydesk.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class BackgroundReceiveService: Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var watcher: Job?=null
    private var deadlines:Job?=null
    private var callback:ConnectivityManager.NetworkCallback?=null
    private fun observeNetwork() {
        if(callback!=null) return
        val listener=object:ConnectivityManager.NetworkCallback() {
            private var last:Network?=null
            private var lost=false
            override fun onLost(network: Network) {
                if(network==last) lost=true
            }
            override fun onAvailable(network: Network) {
                if(lost || (last!=null && last!=network)) graph.networkRestored()
                last=network
                lost=false
            }
        }
        try {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(listener)
            callback=listener
        } catch (_:RuntimeException) {ReminderDiagnostics.event("network_watch_unavailable")}
    }
    override fun onCreate() {
        super.onCreate()
        try {
            if(Build.VERSION.SDK_INT>=34) startForeground(NOTIFICATION,notification(this,false),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION,notification(this,false))
        } catch(_: RuntimeException) {
            graph.backgroundReceiving.failed("后台接收未能启动，请检查系统通知和后台运行设置")
            stopSelf();return
        }
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action==STOP) {graph.backgroundReceiving.enable(false);stopSelf();return START_NOT_STICKY}
        scope.launch {
            graph.ready.await()
            if(!graph.backgroundReceiving.state.value.active && !graph.backgroundReceiving.attached()) {stopSelf();return@launch}
            observeNetwork()
            if(deadlines?.isActive!=true) deadlines=scope.launch(Dispatchers.IO) {
                while(isActive && graph.state.value.authenticated) {
                    try { graph.scheduler.followDeadlines() }
                    catch(cancel:CancellationException) { throw cancel }
                    catch(_:Exception) { ReminderDiagnostics.event("deadline_retry"); delay(5000) }
                }
            }
            if(watcher?.isActive!=true) watcher=scope.launch {
                graph.state.map {it.authenticated to it.realtimeStatus}.distinctUntilChanged().collect {(authenticated,status)->
                    if(!authenticated || !graph.backgroundReceiving.state.value.enabled || !getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                        stopSelf()
                    } else getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(this@BackgroundReceiveService,status==RealtimeStatus.CONNECTED,status.label))
                }
            }
        }
        return START_STICKY
    }
    override fun onDestroy() {
        callback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        scope.cancel()
        graph.backgroundReceiving.detached()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder?=null
    override fun onTimeout(startId: Int,fgsType: Int) {stopSelf()}
    companion object {
        const val STOP="app.mydesk.android.STOP_BACKGROUND_RECEIVING"
        private const val NOTIFICATION=240031
        internal fun notification(context: Context,connected: Boolean,statusText: String=if(connected) "已连接，正在接收最近通知" else "正在连接"): Notification {
            DeskNotificationChannels.create(context)
            val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open=PendingIntent.getActivity(context,NOTIFICATION,Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),flags)
            val stop=PendingIntent.getService(context,NOTIFICATION,Intent(context,BackgroundReceiveService::class.java).setAction(STOP),flags)
            return Notification.Builder(context,DeskNotificationChannels.RECEIVER)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("MyDesk 后台实时接收")
                .setContentText(statusText)
                .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open)
                .addAction(Notification.Action.Builder(null,"停止接收",stop).build()).build()
        }
    }
}
