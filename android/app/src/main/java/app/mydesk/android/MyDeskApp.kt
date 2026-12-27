package app.mydesk.android

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.*
import java.io.IOException
import java.util.concurrent.TimeUnit

class MyDeskApp: Application() {
    private val graphRef=lazy { AppGraph(this) }
    val graph by graphRef
    private var nightMask=0

    override fun onCreate() {
        super.onCreate()
        nightMask=resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val night=newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if(night==nightMask) return
        nightMask=night
        if(!graphRef.isInitialized()) return
        val state=graph.state.value
        if(state.ready && state.style!=DeskStyle.PAPER && state.theme=="system") graph.scope.launch {
            DeskWidget.refresh(graph)
            CardWidgets.render(graph)
            DeltaWidget.render(graph)
            ReminderWidgets.refresh(graph)
        }
    }
}
val Context.graph: AppGraph get()=(applicationContext as MyDeskApp).graph

data class HomeState(val snapshot: JsonObject?=null,val reminders: List<Reminder> = emptyList(),val queued: Int=0,
    val server: String="",val theme: String="system",val authenticated: Boolean=false,val connected: Boolean=false,
    val ready: Boolean=false,val message: String="",val pushStatus: JsonObject?=null,val deviceName: String="",val syncing: Boolean=false,val realtimeConnected: Boolean=false,
    val realtimeStatus: RealtimeStatus=RealtimeStatus.CONNECTING,val notice: String="",
    val seenMessages: Set<String> = emptySet(),
    val operations: Set<String> = emptySet(),val previewVerse:JsonObject?=null,
    val style: DeskStyle = DeskStyle.PAPER) {
    val busy: Boolean get() = operations.any { !it.startsWith("ack:") && !it.startsWith("background:") }
    fun acknowledging(token: String) = "ack:$token" in operations
    fun editingReminder(id: String) = "reminder:$id" in operations
}

class AppGraph(val context: Context,val prefs: AppPrefs=AppPrefs(context)) {
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val store=NativeStore(context)
    val scheduler=ReminderScheduler(context,store)
    private val mutable=MutableStateFlow(HomeState())
    val state=mutable.asStateFlow()
    private var phone=PhonePrefs()
    private var client: MyDeskApi?=null
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).pingInterval(20,TimeUnit.SECONDS).connectTimeout(10,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).build()
    val repo=DeskRepository(context,store,{client?.takeIf { it.vault.cookie.isNotEmpty() }},{phone.device},scheduler,{phone.deviceName})
    val push=NativePush(context,{client?.takeIf { it.vault.cookie.isNotEmpty() }},{phone.device},store,scheduler,repo.inboxNotifications)
    internal val updates=AppUpdateController(context,scope,{client?.takeIf {state.value.authenticated}},{invalidateSession(it)})
    private val readStore=context.getSharedPreferences("workbench_seen",Context.MODE_PRIVATE)
    val ready=CompletableDeferred<Unit>()
    @Volatile private var activityVisible=false
    private val verses=java.util.concurrent.LinkedBlockingQueue<JsonObject>(4)
    private val warming=java.util.concurrent.atomic.AtomicBoolean()
    private fun warmVerses() {
        val api=assistantSession() ?: return
        if(!activityVisible || !warming.compareAndSet(false,true)) return
        scope.launch {
            try {
                repeat(5) {
                    if(!activityVisible || verses.remainingCapacity()==0 || assistantSession()!==api) return@launch
                    val verse=api.request("/api/command","POST",buildJsonObject {put("action","quote/preview")}).jsonObject
                    if(assistantSession()!==api || verse.text("ticket","").isBlank()) return@launch
                    if(verse.text("text")!=state.value.snapshot?.obj("daily_quote")?.text("text") &&
                        verses.none { it.text("text")==verse.text("text") }) verses.offer(verse)
                    delay(950)
                }
            } catch(c:CancellationException) { throw c }
            catch(_:Exception) { /* Old servers still support quote/next. */ }
            finally { warming.set(false) }
        }
    }
    internal fun nextVerse() {
        val api=assistantSession() ?: return
        perform("quote/next") {
            val preview=verses.poll()?.takeIf {it.text("text")!=state.value.snapshot?.obj("daily_quote")?.text("text")}
            if(preview!=null) mutable.update {it.copy(previewVerse=preview)}
            try {
                val result=authorized {api.request("/api/command","POST",buildJsonObject {
                    put("action","quote/next")
                    if(preview!=null) put("payload",buildJsonObject { put("ticket",preview.text("ticket")) })
                }).jsonObject}
                if(assistantSession()===api) {
                    mutable.update { state -> state.copy(snapshot=state.snapshot?.let {JsonObject(it+("daily_quote" to result))}) }
                    if(!state.value.realtimeConnected) requestSync()
                }
            } finally {
                mutable.update {it.copy(previewVerse=null)}
                warmVerses()
            }
        }
    }
    private val realtime=RealtimeConnection(scope,http,{client?.takeIf {state.value.authenticated && it.vault.cookie.isNotEmpty()}},
        synchronize={sync(refreshPush=false)},accept={repo.snapshot(it)},connected={value->mutable.update {it.copy(connected=value,realtimeConnected=value)}},checkUpdates={updates.check()},
        connectionState={value->mutable.update {it.copy(realtimeStatus=value)}})
    internal val backgroundReceiving=BackgroundReceiving(context,{state.value.authenticated},realtime::background)
    private val manualSyncLock=kotlinx.coroutines.sync.Mutex()
    init {
        DeskWidget.observe(this)
        scope.launch {
            prefs.initialize()
            prefs.flow.collect { value ->
                if (ready.isCompleted && (phone.theme!=value.theme || phone.style!=value.style)
                    && phone.copy(theme=value.theme,style=value.style)==value) {
                    phone=value
                    mutable.update { it.copy(theme=value.theme,style=value.style) }
                    return@collect
                }
                val changed=value.server != phone.server
                phone=value
                if(changed) updates.reset()
                if (changed || client == null) client=value.server.takeIf { it.isNotEmpty() }?.let { MyDeskApi(it,SecureVault(context,it),http) }
                val seen=readStore.getStringSet("read",emptySet()).orEmpty().toSet()
                mutable.update { it.copy(server=value.server,theme=value.theme,style=value.style,seenMessages=seen,
                    deviceName=value.deviceName,ready=true,authenticated=client?.vault?.cookie?.isNotEmpty() == true) }
                if (!ready.isCompleted) ready.complete(Unit)
                realtime.refresh()
            }
        }
        scope.launch { store.state.collect { cache -> mutable.update { it.copy(snapshot=cache.snapshot,reminders=cache.reminders,queued=cache.queued) } } }
    }
    // Gate only repeat taps on the same action. Independent work can finish in any order.
    fun perform(key: String = java.util.UUID.randomUUID().toString(), operation: suspend () -> Unit) = scope.launch {
        val previous = mutable.getAndUpdate { current ->
            if (key in current.operations) current
            else current.copy(operations=current.operations + key, message=if (current.authenticated) current.message else "")
        }
        if (key in previous.operations) return@launch
        try {
            operation()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            val message=when (error) {
                is ApiError, is IllegalArgumentException, is IllegalStateException -> error.message ?: "操作失败"
                else -> "连接失败，请检查服务器地址和网络"
            }
            mutable.update { it.copy(message=message) }
        } finally {
            mutable.update { it.copy(operations=it.operations-key) }
        }
    }

    fun acknowledge(token: String) {
        if (token.isBlank()) return
        perform("ack:$token") {
            command("attention/acknowledge",buildJsonObject { put("token",token) })
        }
    }

    // Local appearance saving does not own the global business-operation progress state.
    fun setTheme(value: String)=saveAppearance { prefs.theme(value) }
    fun setStyle(value: DeskStyle)=saveAppearance { prefs.style(value) }
    private fun saveAppearance(save:suspend ()->Unit)=scope.launch {
        try {save()}
        catch (cancel: CancellationException) {throw cancel}
        catch (error: Exception) {mutable.update {it.copy(message="外观设置未能保存，请重试")}}
    }
    suspend fun login(server: String,username: String,password: String) {
        ready.await()
        updates.reset()
        val base=InputRules.server(server)
        if (base != phone.server) { resetReadState(); stopSessionConnection(); repo.endSession {push.clear()} }
        val api=MyDeskApi(base,SecureVault(context,base),http)
        api.login(username,password)
        phone=phone.copy(server=base); client=api
        prefs.server(base)
        repo.register(); repo.sync()
        push.bind(repo.registration); push.refresh(repo.registration)
        mutable.update { it.copy(server=base,authenticated=true,message="已登录，提醒已同步") }
        schedulePeriodic(); realtime.foreground(activityVisible)
        if(activityVisible) {backgroundReceiving.startIfEnabled();warmVerses()}
    }
    suspend fun logout() {
        ready.await(); updates.reset(); stopSessionConnection()
        mutable.update {it.copy(authenticated=false,connected=false)}
        resetReadState()
        WorkManager.getInstance(context).cancelAllWorkByTag("mydesk-sync")
        push.clear()
        repo.endSession {
            runCatching { client?.request("/api/logout","POST") }
            client?.vault?.apply { cookie=""; csrf="" }
        }
        mutable.update { it.copy(authenticated=false,connected=false,snapshot=null,reminders=emptyList(),pushStatus=null,message="已退出并清理本机提醒") }
    }
    suspend fun action(reminder: Reminder,action: String,minutes: Int=10) {
        repo.act(reminder.id,reminder.revision,action,minutes)
        requestSync()
        mutable.update { it.copy(notice="已保存") }
        runCatching { sync() }
    }
    suspend fun editReminder(item:Reminder,patch:JsonObject) {
        repo.act(item.id,item.revision,"edit",patch=patch)
        requestSync()
        mutable.update { it.copy(notice=if(it.connected)"已修改" else "已在本机修改，联网后同步") }
        scope.launch {runCatching {sync()}}
    }
    fun dismissNotice(value: String) {mutable.update {if(it.notice==value) it.copy(notice="") else it}}
    fun dismissMessage(value: String) {
        mutable.update { if (it.authenticated && it.message==value) it.copy(message="") else it }
    }
    suspend fun sync(refreshPush:Boolean=true): Boolean {
        ready.await()
        try {
            val result=repo.sync()
            val active=result && state.value.authenticated && client?.vault?.cookie?.isNotEmpty() == true
            if(active && refreshPush) push.refresh(repo.registration)
            mutable.update { it.copy(message=repo.conflictMessage ?: it.message) }
            return active
        } catch (error: ApiError) {
            if (error.status in setOf(401,403)) {
                invalidateSession(error)
            }
            throw error
        }
    }
    suspend fun syncAll() {
        if(!manualSyncLock.tryLock()) return
        mutable.update {it.copy(syncing=true)}
        try {
            ready.await()
            check(state.value.authenticated) {"请先登录"}
            val result=authorized {repo.command("sync/all")}.jsonObject
            check(sync()) {"同步未完成，请检查连接"}
            val failed=result.obj("feeds").values.any { feed ->
                val data=(feed as? JsonObject)?.obj("data") ?: return@any false
                data.text("error","").isNotBlank() || (data.rows("items")+data.rows("accounts")).any {it.text("error","").isNotBlank()}
            }
            mutable.update {it.copy(message=repo.conflictMessage ?: if(failed) "同步完成，部分接入失败，请查看工作台" else "所有已启用接入已同步")}
        } finally {
            mutable.update {it.copy(syncing=false)}
            manualSyncLock.unlock()
        }
    }
    private suspend fun invalidateSession(error: ApiError) {
        updates.reset()
        mutable.update {it.copy(authenticated=false,connected=false)}
        resetReadState()
        withContext(NonCancellable) {
            repo.endSession {push.clear();client?.vault?.apply {cookie="";csrf=""}}
            mutable.update {it.copy(snapshot=null,reminders=emptyList(),pushStatus=null,message=error.message ?: "请重新登录")}
        }
        stopSessionConnection()
    }
    private suspend fun <T> authorized(operation: suspend ()->T): T = try {operation()}
        catch(error: ApiError) {if(error.status in setOf(401,403)) invalidateSession(error);throw error}
    suspend fun command(action: String,payload: JsonObject) {
        authorized {repo.command(action,payload)}
        val feedback=when(action) {
            "attention/acknowledge"->"已知晓"
            "wxstep/plan/save"->"配置已保存"
            "wxstep/plan/start"->"自动任务已开始"
            else->null
        }
        if(feedback!=null) mutable.update {it.copy(notice=feedback)}
    }
    suspend fun checkGitHubTask(payload: JsonObject): JsonObject=authorized {repo.command("github_task/check",payload).jsonObject}
    suspend fun checkService(payload: JsonObject): JsonObject=authorized {repo.command("service/check",payload).jsonObject}
    internal fun assistantSession(): MyDeskApi? = client?.takeIf { state.value.authenticated }

    @Synchronized private fun resetReadState() {
        previewCache.evictAll()
        readStore.edit().clear().apply()
        mutable.update { it.copy(seenMessages=emptySet()) }
    }

    @Synchronized internal fun markSeen(keys: List<String>) {
        if(!state.value.authenticated || keys.isEmpty()) return
        val seen=(state.value.seenMessages + keys).toList().takeLast(2000).toSet()
        readStore.edit().putStringSet("read",seen).apply()
        mutable.update { it.copy(seenMessages=seen) }
    }

    suspend fun inboxRequest(path: String,method: String="GET",body: JsonObject?=null): JsonObject=authorized {
        ready.await();val active=client ?: error("请先登录")
        val cookie=active.vault.cookie
        check(state.value.authenticated&&cookie.isNotBlank()) {"请先登录"}
        val result=active.request(path,method,body).jsonObject
        check(client===active&&state.value.authenticated&&active.vault.cookie==cookie) {"会话已变化，请重试"}
        result
    }
    // Plain text only in this process. A session change or mailbox epoch change invalidates the key.
    private val previewCache=android.util.LruCache<String, Pair<Long,JsonObject>>(24)
    private val previewLocks=List(8){kotlinx.coroutines.sync.Mutex()}
    private fun previewKey(id:String,validity:String,accountEmail:String):String? {
        val api=assistantSession() ?: return null
        if(api.vault.cookie.isBlank())return null
        return sha256(listOf(api.base,api.vault.cookie,accountEmail,id,validity).joinToString("|").toByteArray())
    }
    private fun cached(key:String):JsonObject? {
        val pair=previewCache.get(key)?:return null
        if(android.os.SystemClock.elapsedRealtime()-pair.first in 0 until 30*60*1000L)return pair.second
        previewCache.remove(key)
        return null
    }
    internal fun cachedMail(row:JsonObject):JsonObject?=
        previewKey(row.text("id"),row.text("uidvalidity",""),row.text("account_email",""))?.let(::cached)

    suspend fun mailDetail(account: String,uid: String,validity:String="",accountEmail:String=""): JsonObject {
        require(account.matches(Regex("[A-Za-z0-9_-]{1,64}")) && uid.matches(Regex("[0-9]{1,10}"))
            && validity.matches(Regex("[0-9]{0,16}"))) {"邮件标识无效"}
        val id="$account:$uid"
        val key=previewKey(id,validity,accountEmail)?:error("请先登录")
        val lock=previewLocks[key.first().code % previewLocks.size]
        return lock.withLock {
            check(key==previewKey(id,validity,accountEmail)){"登录状态已更新"}
            cached(key)?.let {return@withLock it}
            val suffix=if(validity.isBlank())"" else "?validity=$validity"
            val result=inboxRequest("/api/mail/$account/$uid$suffix")
            check(key==previewKey(id,validity,accountEmail)){"登录状态已更新"}
            if("body" in result)previewCache.put(key,android.os.SystemClock.elapsedRealtime() to result)
            result
        }
    }
    suspend fun readInbox(payload: JsonObject) {
        repo.readInbox(payload);requestSync();runCatching {sync()}
    }
    suspend fun settings(): JsonObject=authorized {ready.await();client!!.request("/api/settings").jsonObject}
    suspend fun backup(action: String,value: JsonObject): JsonObject=authorized {
        require(action in setOf("export","preview","apply"))
        ready.await()
        client!!.request("/api/backup/$action","POST",value).jsonObject
    }
    suspend fun settings(value: JsonObject) {authorized {client!!.request("/api/settings","PUT",value);sync()}}
    suspend fun renameDevice(name: String) {
        ready.await()
        val value=InputRules.deviceName(name)
        authorized {repo.renameDevice(value)}
        prefs.deviceName(value)
    }
    suspend fun changePassword(current: String,password: String) {
        ready.await()
        (client ?: error("请先登录")).request("/api/password","POST",buildJsonObject {put("current_password",current);put("new_password",password)})
        logout()
        mutable.update {it.copy(message="密码已修改，请使用新密码重新登录")}
    }
    suspend fun notificationStatus() { ready.await(); val result=authorized {push.status()}; mutable.update { it.copy(pushStatus=result) } }
    suspend fun testNotification() {
        sync()
        val result=push.test()
        mutable.update { it.copy(message=result.text("message","原生通知已入队，请检查手机通知中心")) }
        notificationStatus()
    }
    suspend fun loadHistoryPage(taskId: String?,before: Long?,limit: Int): List<JsonObject> =
        authorized {repo.command("history",buildJsonObject {put("limit",limit);before?.let {put("before",it)};taskId?.let {put("task_id",it)}})}.jsonArray.map {it.jsonObject}
    suspend fun loadStepHistory(runId: String,before: Int?): List<JsonObject> =
        authorized {repo.command("wxstep/plan/history",buildJsonObject {put("run_id",runId);put("limit",100);before?.let {put("before",it)}})}.jsonArray.map {it.jsonObject}
    fun startForeground() {
        activityVisible=true
        realtime.foreground(true)
        scope.launch {
            ready.await()
            if(activityVisible && state.value.authenticated) {
                backgroundReceiving.startIfEnabled()
                warmVerses()
                schedulePeriodic()
            }
        }
    }
    internal fun networkRestored() = realtime.networkRestored()
    fun stopForeground() {activityVisible=false;realtime.foreground(false)}
    private fun stopSessionConnection() {
        verses.clear()
        mutable.update {it.copy(previewVerse=null)}
        backgroundReceiving.suspendReceiving()
        realtime.clear()
    }
    fun requestSync() {
        val work=OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).addTag("mydesk-sync").build()
        WorkManager.getInstance(context).enqueueUniqueWork("mydesk-sync-now",ExistingWorkPolicy.APPEND_OR_REPLACE,work)
    }
    private fun schedulePeriodic() {
        val work=PeriodicWorkRequestBuilder<SyncWorker>(15,TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).addTag("mydesk-sync").build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("mydesk-sync-periodic",ExistingPeriodicWorkPolicy.KEEP,work)
    }
}

class SyncWorker(context: Context,params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork(): Result = try {
        val graph=applicationContext.graph
        graph.ready.await()
        if (!graph.state.value.authenticated) Result.success()
        else if (graph.sync()) Result.success() else Result.retry()
    } catch (error: ApiError) { if (error.status in setOf(401,403)) Result.failure() else Result.retry() }
      catch (_: IOException) { Result.retry() }
}
