package app.mydesk.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch

class AlarmReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        ReminderDiagnostics.event("received","foreground=${intent.flags and Intent.FLAG_RECEIVER_FOREGROUND != 0}")
        val pending=goAsync()
        context.graph.scope.launch {
            try {
                val graph=context.graph
                ReminderDiagnostics.event("await_ready")
                graph.ready.await()
                ReminderDiagnostics.event("ready","authenticated=${graph.state.value.authenticated}")
                if (graph.state.value.authenticated) {
                    val displayed=graph.scheduler.reconcile()
                    ReminderWidgets.refresh(graph)
                    ReminderDiagnostics.event("delivery_done","display_requests=$displayed")
                } else graph.scheduler.cancelAll()
            } catch(error: Exception) {
                ReminderDiagnostics.event("failed","error_type=${error.javaClass.simpleName}")
                context.graph.requestSync()
            } finally {pending.finish();ReminderDiagnostics.event("finished")}
        }
    }
}

class NotificationActionReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val pending=goAsync()
        context.graph.scope.launch {
            try {
                val graph=context.graph
                graph.ready.await()
                if (!graph.state.value.authenticated) return@launch
                val action=NotificationInput.action(intent) ?: return@launch
                runCatching { graph.repo.act(action.id,action.revision,action.action,action.minutes) }
                graph.requestSync()
                ReminderWidgets.refresh(graph)
            } finally { pending.finish() }
        }
    }
}

class RescheduleReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val pending=goAsync()
        context.graph.scope.launch {
            try {
                val graph=context.graph
                graph.ready.await()
                if (graph.state.value.authenticated) {
                    if(intent.action==Intent.ACTION_BOOT_COMPLETED || intent.action==Intent.ACTION_MY_PACKAGE_REPLACED) {
                        graph.backgroundReceiving.startIfEnabled()
                        DeskWidget.refresh(graph)
                    }
                    graph.scheduler.reconcile()
                    graph.requestSync()
                    ReminderWidgets.refresh(graph)
                }
                else graph.scheduler.cancelAll()
            } finally { pending.finish() }
        }
    }
}
