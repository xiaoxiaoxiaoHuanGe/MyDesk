package app.mydesk.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal val pictureId=Regex("[a-f0-9]{32}")

internal class LoadedPicture(val png:ByteArray,val preview:Bitmap) {
    val bytes get()=png.size+preview.allocationByteCount
}

// Owned by AssistantModel. Only access the maps on the main thread.
// A row leaving the LazyColumn cancels its wait, not the shared download.
internal class PictureStore(
    private val scope:CoroutineScope,
    maxBytes:Int=minOf(48L*1024*1024,Runtime.getRuntime().maxMemory()/5).toInt(),
    private val fetch:suspend (String)->String
) {
    private val cache=object:LruCache<String,LoadedPicture>(maxBytes) {
        override fun sizeOf(key:String,value:LoadedPicture)=value.bytes
    }
    private val pending=mutableMapOf<String,Deferred<LoadedPicture>>()
    private val slots=Semaphore(2)

    fun cached(id:String)=cache.get(id)

    suspend fun load(id:String):LoadedPicture {
        cached(id)?.let { return it }
        pending[id]?.let { return it.await() }
        val task=scope.async(start=CoroutineStart.LAZY) {
            try {
                val image=slots.withPermit {
                    val encoded=fetch(id)
                    withContext(Dispatchers.Default) { decode(encoded) }
                }
                ensureActive()
                cache.put(id,image)
                image
            } finally {
                if(pending[id]===coroutineContext.job) pending.remove(id)
            }
        }
        pending[id]=task
        task.start()
        return task.await()
    }

    fun clear() {
        val tasks=pending.values.toList()
        pending.clear()
        tasks.forEach { it.cancel() }
        cache.evictAll()
    }

    private fun decode(encoded:String):LoadedPicture {
        require(encoded.length in 1..21_333_336)
        val bytes=Base64.getDecoder().decode(encoded)
        require(bytes.size<=16_000_000)
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
        require(opts.outMimeType=="image/png" && opts.outWidth>0 && opts.outHeight>0)
        // Bound the preview allocation even for landscape/portrait HD.
        // Export and sharing always use the untouched PNG.
        opts.inJustDecodeBounds=false
        opts.inSampleSize=1
        while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize>1600) opts.inSampleSize*=2
        return LoadedPicture(bytes,requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)))
    }
}
