package app.mydesk.android

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.widget.FrameLayout
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class)
class ReminderEditTest {
    private val context get()=RuntimeEnvironment.getApplication()
    private fun snapshot(row:Reminder,v:Int)=buildJsonObject {
        put("reminder_version",v)
        put("reminders",JsonArray(listOf(deskJson.encodeToJsonElement(Reminder.serializer(),row))))
    }.toString()

    @Test fun registeredWidgetTracksStreamAndOfflineChangesWithoutManualRefresh()=runBlocking {
        val prefsScope=kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()+kotlinx.coroutines.Dispatchers.IO)
        val preferences=androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope=prefsScope) {
            context.cacheDir.resolve("widget-${java.util.UUID.randomUUID()}.preferences_pb")
        }
        val graph=AppGraph(context,AppPrefs(context,preferences))
        try {
            withTimeout(10000){graph.ready.await()}
            val mgr=android.appwidget.AppWidgetManager.getInstance(context)
            val host=shadowOf(mgr)
            val widget=450
            host.addBoundWidget(widget,android.appwidget.AppWidgetProviderInfo().apply {
                provider=android.content.ComponentName(context,ReminderWide::class.java)
                initialLayout=R.layout.reminder_widget
            })
            @Suppress("UNCHECKED_CAST")
            val state=graph.javaClass.getDeclaredField("mutable").apply {isAccessible=true}.get(graph) as MutableStateFlow<HomeState>
            state.update {it.copy(authenticated=true)}
            suspend fun expect(id:Int,text:String) {
                withTimeout(6000) {
                    while(host.getViewFor(widget)?.findViewById<TextView>(id)?.text?.toString()!=text)delay(40)
                }
            }
            val current=Reminder("stream","原始",Instant.now().plusSeconds(1500).toString(),"pending","one")
            graph.repo.snapshot(snapshot(current,1))
            expect(R.id.rw_text,"原始")
            val other=current.copy(title="异地修改",revision="two",remindAt=Instant.now().plusSeconds(3000).toString())
            graph.repo.snapshot(snapshot(other,2))
            expect(R.id.rw_text,"异地修改")
            graph.repo.act("stream","two","edit",patch=reminderEdit(other,"本地改时",Instant.now().plusSeconds(7200),null,false,0))
            expect(R.id.rw_text,"本地改时")
            graph.repo.act("stream",graph.store.visible().single().revision,"complete")
            expect(R.id.rw_day,"暂无安排")
        } finally {graph.scope.cancel();graph.store.close();prefsScope.cancel()}
    }

    @Test fun oldAlarmLateSnapshotAndOldNotificationCannotBringBackOriginalTime()=runBlocking {
        val store=NativeStore(context,memory=true)
        try {
            val alarms=context.getSystemService(AlarmManager::class.java)
            val notices=context.getSystemService(NotificationManager::class.java)
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            shadowOf(notices).setNotificationsEnabled(true)
            val scheduler=ReminderScheduler(context,store)
            val repo=DeskRepository(context,store,{null},{"test"},scheduler)
            val old=Reminder("test","测试",Instant.now().plusSeconds(180).toString(),"pending","v1",nagMinutes=5)
            val future=Instant.now().plusSeconds(3600)
            repo.snapshot(snapshot(old,1))
            val before=shadowOf(alarms).scheduledAlarms.single()
            repo.act(old.id,old.revision,"edit",patch=reminderEdit(old,old.title,future,null,false,5))
            assertNotSame(before,shadowOf(alarms).scheduledAlarms.single())
            assertEquals(future.toEpochMilli(),alarms.nextAlarmClock.triggerTime)
            assertFalse(scheduler.deliver(old.id,old.revision))
            assertTrue(runCatching {repo.act(old.id,old.revision,"complete")}.isFailure)
            val edited=store.visible().single().copy(revision="v2")
            scheduler.commit {store.receipt(store.pending().single().operationId,edited,2)}
            repo.snapshot(snapshot(old.copy(remindAt=Instant.now().minusSeconds(60).toString()),1))
            assertEquals(0,scheduler.reconcile())
            assertEquals("v2",store.visible().single().revision)
            assertTrue(shadowOf(notices).allNotifications.isEmpty())
            assertEquals(future.toEpochMilli(),alarms.nextAlarmClock.triggerTime)
            val another=edited.copy(revision="v3",remindAt=future.plusSeconds(300).toString())
            repo.snapshot(snapshot(another,3))
            assertEquals(future.plusSeconds(300).toEpochMilli(),alarms.nextAlarmClock.triggerTime)
            assertFalse(scheduler.deliver(old.id,"v2"))
        } finally {store.close()}
    }

    @Test fun reschedulingOverdueWithdrawsNotificationAndNag()=runBlocking {
        val store=NativeStore(context,memory=true)
        try {
            val notices=context.getSystemService(NotificationManager::class.java)
            shadowOf(notices).setNotificationsEnabled(true)
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            val scheduler=ReminderScheduler(context,store)
            val repo=DeskRepository(context,store,{null},{"test"},scheduler)
            val old=Reminder("due","测试",Instant.now().minusSeconds(70).toString(),"pending","v1",nagMinutes=5)
            repo.snapshot(snapshot(old,1))
            assertEquals(1,shadowOf(notices).allNotifications.size)
            val later=Instant.now().plusSeconds(600)
            repo.act(old.id,old.revision,"edit",patch=reminderEdit(old,"改时间",later,null,false,5))
            assertTrue(shadowOf(notices).allNotifications.isEmpty())
            assertFalse(scheduler.deliver(old.id,"v1"))
            assertEquals(0,scheduler.reconcile())
            assertEquals(later.toEpochMilli(),context.getSystemService(AlarmManager::class.java).nextAlarmClock.triggerTime)
        } finally {store.close()}
    }

    @Test fun widgetRefreshShowsEditedTimeAndHidesCompleted()=runBlocking {
        val store=NativeStore(context,memory=true)
        try {
            val now=Instant.now()
            val one=Reminder("one","拿快递",now.plusSeconds(600).toString(),"pending","first")
            val later=now.plusSeconds(4200).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
            store.accept(snapshot(one,1))
            val repo=DeskRepository(context,store,{null},{"test"},ReminderScheduler(context,store))
            suspend fun draw(kind:Class<*>)=ReminderWidgets.views(context,kind,HomeState(
                ready=true,authenticated=true,reminders=store.visible()),now).apply(context,FrameLayout(context))
            for(kind in ReminderWidgets.kinds)assertEquals("拿快递",draw(kind).findViewById<TextView>(R.id.rw_text).text)
            repo.act("one","first","edit",patch=reminderEdit(one,"取包裹",later,null,false,0))
            val view=draw(ReminderWide::class.java)
            assertEquals("取包裹",view.findViewById<TextView>(R.id.rw_text).text)
            assertTrue(view.findViewById<TextView>(R.id.rw_time).text.endsWith(reminderTime(later.toString(),"Asia/Shanghai").takeLast(5)))
            repo.act("one",store.visible().single().revision,"complete")
            assertEquals("暂无安排",draw(ReminderLarge::class.java).findViewById<TextView>(R.id.rw_day).text)
        } finally {store.close()}
    }
}
