package app.mydesk.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

// Only summaries use this order. The detail sheet keeps the three original rows.
private val summaryEndpoints=listOf("google","domestic","foreign").map { id->localIpEndpoints.single {it.id==id} }

data class LocalIpState(val exits: List<IpExitResult> = localIpEndpoints.map {IpExitResult(it)},val busy: Boolean=false,val updatedAt: Instant?=null) {
    val preferredExit:IpExitResult? get()=summaryEndpoints.firstNotNullOfOrNull {endpoint->
        exits.firstOrNull {it.endpoint.id==endpoint.id && it.status==IpExitStatus.SUCCESS && it.ip.isNotBlank()}
    }
}

// The widget needs one address only. Avoid requesting lower-priority endpoints on success.
internal suspend fun fetchPreferredExit(loader:suspend (LocalIpEndpoint)->IpExitResult):IpExitResult {
    for(endpoint in summaryEndpoints) {
        val exit=try {loader(endpoint)}
        catch(cancel:CancellationException) {throw cancel}
        catch(_:Exception) {IpExitResult(endpoint,IpExitStatus.FAILED)}
        if(exit.status==IpExitStatus.SUCCESS || endpoint==summaryEndpoints.last()) return exit
    }
    error("Missing IP endpoints")
}

class LocalIpViewModel(
    private val loader: suspend (LocalIpEndpoint)->IpExitResult=LocalIpClient()::fetch,
    private val timeoutMs: Long=12_000
): ViewModel() {
    private val mutable=MutableStateFlow(LocalIpState())
    val state=mutable.asStateFlow()
    private var entered=false
    private var generation=0L
    private var query: Job?=null

    fun enter() {
        if(entered) return
        entered=true
        refresh()
    }

    fun leave() {
        entered=false
        ++generation
        query?.cancel()
        query=null
    }

    fun refresh() {
        if(!entered || state.value.busy && query?.isActive==true) return
        query?.cancel()
        val current=++generation
        mutable.value=LocalIpState(busy=true)
        query=viewModelScope.launch {
            coroutineScope {
                localIpEndpoints.forEach {endpoint->launch {
                    val result=try {withTimeout(timeoutMs) {loader(endpoint)}}
                    catch(_: TimeoutCancellationException) {IpExitResult(endpoint,IpExitStatus.TIMEOUT)}
                    catch(cancel: CancellationException) {throw cancel}
                    catch(_: Exception) {IpExitResult(endpoint,IpExitStatus.FAILED)}
                    ensureActive()
                    if(current==generation) mutable.update {value->value.copy(exits=value.exits.map {if(it.endpoint.id==endpoint.id) result else it})}
                }}
            }
            if(current==generation) mutable.update {it.copy(busy=false,updatedAt=Instant.now())}
        }
    }

    override fun onCleared() {leave();super.onCleared()}
}
